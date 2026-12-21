package com.puretv.twitch.core.adblock

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.jvm.Synchronized

/**
 * One media-playlist refresh's worth of ad blocking, shared by all three apps so
 * the rules live in one place. Windows' `LocalStreamProxy` calls it from its
 * /variant route; the Android and TV playlist interceptors call it from OkHttp.
 *
 * For each refresh:
 *   1. Already clean: pass it through (green pill).
 *   2. Ad present: try the backup player-type swap for a clean playlist at the
 *      same quality (green pill, no gap). Bounded by [fullWindowBudgetMs] or
 *      [partialWindowBudgetMs], because the player is waiting on this refresh
 *      and a slow token mint must not stall playback longer than the ad would
 *      have. The backups are minted on a stream's first refresh
 *      ([BackupStreamResolver.prewarm]), so usually only a media fetch is left.
 *   3. No clean backup: strip the pod (yellow pill, the player briefly waits).
 *   4. Stripping left NO segments (issue #22: an all-ad preroll window has no
 *      content to splice back to). With [holdEmptyWindows] on, the refresh is
 *      held: re-fetch and re-clean every [holdPollMs] until content appears,
 *      for at most [holdMaxMs]. The player sees a slow playlist load (a
 *      buffering spinner) instead of an unplayable empty playlist, and never an
 *      ad. While [onHold] reports a hold, the desktop stall watchdog extends its
 *      startup allowance to cover [MAX_HELD_REFRESH_MS], so it never restarts a
 *      hold in progress yet still gives up quickly on a stream that is not held.
 *
 * Ad-free results (1 and 2) end at the live edge when [lowLatency] is on: the
 * playlist refreshes every segment, and for a player on one rendition Twitch's
 * prefetch hints become ordinary segments ([TwitchPrefetch.liveEdge]). Results
 * that still had ads (3, or a failure) keep Twitch's own target duration and
 * never keep prefetch hints, since those can be ad segments. With a
 * [prefetchGate], promoted hints go through it and the player gets each one
 * only once Twitch lists it as content ([awaitPromoted]): on the refresh just
 * before a pod the hints are its first segments, and nothing says so yet.
 *
 * Every result then goes through [HlsTimelineNormalizer], because a backup
 * session numbers its segments differently from the primary one and the
 * player would otherwise see the live window jump.
 */
class MediaPlaylistCleaner(
    private val adBlockEngine: AdBlockEngine,
    private val backupStreamResolver: BackupStreamResolver,
    private val httpClient: HttpClient,
    private val nowMs: () -> Long,
    private val holdEmptyWindows: Boolean,
    /** How long a refresh waits for a backup when the window is all ad, or on a stream's first refresh. */
    private val fullWindowBudgetMs: Long = DEFAULT_FULL_WINDOW_BUDGET_MS,
    /** How long it waits when the window still has content to serve meanwhile. */
    private val partialWindowBudgetMs: Long = 700,
    private val holdPollMs: Long = DEFAULT_HOLD_POLL_MS,
    private val holdMaxMs: Long = DEFAULT_HOLD_MAX_MS,
    private val holdFetchTimeoutMs: Long = DEFAULT_HOLD_FETCH_TIMEOUT_MS,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    /** The low-latency setting, read on every refresh. */
    private val lowLatency: () -> Boolean = { false },
    /**
     * Told when a hold of an all-ad window starts (true) and ends (false), with the
     * channel being held (null when the refresh named none). The desktop stall
     * watchdog uses it to wait out a pre-roll only while one is really being held,
     * instead of always allowing for the longest hold.
     */
    private val onHold: (channelLogin: String?, holding: Boolean) -> Unit = { _, _ -> },
    /**
     * Where promoted hints are held until Twitch lists them, or null to hand
     * them to the player as they are (a player with no local route to hold
     * them on).
     */
    val prefetchGate: PrefetchGate? = null,
    /** How long a promoted hint may stay unlisted before it is given up on (and not played). */
    private val promotedWaitMs: Long = DEFAULT_PROMOTED_WAIT_MS,
    /** How often [awaitPromoted] looks at the variant itself when the player has not refreshed it. */
    private val promotedPollMs: Long = DEFAULT_PROMOTED_POLL_MS,
    /** The opt-in ad-break capture, or null. See [AdBreakCapture]. */
    private val capture: AdBreakCapture? = null,
) {
    private val timeline = HlsTimelineNormalizer()

    /**
     * What one variant URL was last served, so the next refresh can stay
     * consistent with it. Refreshes of one URL can overlap (a held refresh and
     * the player's retry, on different threads), so each field is volatile.
     */
    private class VariantState {
        /** Only a matching rendition stays selected across refreshes. */
        @Volatile var stickyBackup: String? = null
        /** The session the last refresh was served from ([PRIMARY_SESSION] or a backup session, see [BackupStreamResolver.BackupResult.session]). */
        @Volatile var lastSource: String? = null
        @Volatile var lastVerdict: AdVerdict = AdVerdict.CLEAN
    }

    // Insertion ordered, oldest first; bounded like the timeline state.
    private val variants = LinkedHashMap<String, VariantState>()

    /** [variantUrl]'s state, and whether this is its first refresh (or the first since it aged out). */
    @Synchronized
    private fun stateFor(variantUrl: String): Pair<VariantState, Boolean> {
        variants[variantUrl]?.let { return it to false }
        val state = VariantState()
        variants[variantUrl] = state
        while (variants.size > MAX_VARIANTS) variants.remove(variants.keys.first())
        return state to true
    }

    enum class Strategy { CLEAN, BACKUP, STRIP, FAILED }

    /** The quality the ad-bearing variant plays at, so a backup can match it. */
    data class VariantQuality(val resolution: String, val frameRate: Double)

    data class Result(
        val content: String,
        val strategy: Strategy,
        val backupPlayerType: String? = null,
        /** The backup session served, which a re-mint of the same player type changes. */
        val backupSession: String? = null,
        val adSegmentsRemoved: Int = 0,
        /** How long the refresh was held waiting for content (issue #22), or 0. */
        val heldMs: Long = 0,
        val sequenceNormalized: Boolean = false,
        val segmentsTrimmed: Int = 0,
        /** How much of the upstream window was ad, before any swap or strip. */
        val verdict: AdVerdict = AdVerdict.CLEAN,
        /** True when the clean backup could not match the requested resolution or frame rate. */
        val qualityFallback: Boolean = false,
    )

    /** Per-refresh inputs that do not change while a refresh is held. */
    private class Refresh(
        val channelLogin: String?,
        val quality: VariantQuality?,
        val forceAd: Boolean,
        val singleRendition: Boolean,
        val variantUrl: String,
        val state: VariantState,
    )

    /**
     * Cleans one media playlist. [variantUrl] is the URL the player asked for; it
     * keys the timeline state and is re-fetched while holding. Without both
     * [channelLogin] and [quality] there is nothing to mint a backup for, so ads
     * go straight to stripping. [forceAd] is the Windows ad-simulation test hook.
     * [isCancelled] lets a hold end early when the player gives up on the request.
     * [singleRendition] says the player plays only this rendition (no automatic
     * quality), the one case where prefetch hints are safe to promote.
     */
    suspend fun clean(
        variantUrl: String,
        raw: String,
        channelLogin: String?,
        quality: VariantQuality?,
        forceAd: Boolean = false,
        isCancelled: () -> Boolean = { false },
        singleRendition: Boolean = false,
    ): Result {
        val (state, firstEntry) = stateFor(variantUrl)
        // Mint the backups now, so the first ad finds them ready.
        if (firstEntry && !channelLogin.isNullOrBlank()) backupStreamResolver.prewarm(channelLogin, nowMs())
        val refresh = Refresh(channelLogin, quality, forceAd, singleRendition, variantUrl, state)
        observe(variantUrl, raw)
        var result = cleanOnce(raw, refresh, firstEntry)
        if (holdEmptyWindows && result.strategy == Strategy.STRIP && segmentCount(result.content) == 0) {
            result = hold(variantUrl, result, refresh, isCancelled, raw)
        }
        val source = result.backupSession ?: result.backupPlayerType ?: PRIMARY_SESSION
        state.lastSource = source
        state.lastVerdict = result.verdict
        val normalized = timeline.normalize(variantUrl, result.content, source)
        val served = result.copy(
            content = normalized.content,
            sequenceNormalized = normalized.sequenceNormalized,
            segmentsTrimmed = normalized.segmentsTrimmed,
        )
        // What the player is given, next to what Twitch sent (opt-in, local only).
        capture?.record(channelLogin, variantUrl, raw, served)
        adBlockEngine.stats.record(served)
        return served
    }

    /**
     * A clean backup playlist to serve in place of [variantUrl] when the primary
     * session refused it (a 4xx: the session expired or was reassigned), or null
     * if no backup has one. The backup becomes the served session exactly as
     * after an ad, so the timeline stays continuous; the player only has to be
     * restarted once the backups fail too.
     */
    suspend fun failover(
        variantUrl: String,
        channelLogin: String?,
        quality: VariantQuality?,
        singleRendition: Boolean = false,
    ): Result? {
        prefetchGate?.markGone(variantUrl)
        if (channelLogin.isNullOrBlank() || quality == null) return null
        val (state, _) = stateFor(variantUrl)
        val refresh = Refresh(channelLogin, quality, forceAd = false, singleRendition = singleRendition, variantUrl = variantUrl, state = state)
        val backup = state.stickyBackup?.let { resolveBackup(channelLogin, quality, fullWindowBudgetMs, only = it) }
            ?: resolveBackup(channelLogin, quality, fullWindowBudgetMs, only = null)
            ?: return null.also { state.stickyBackup = null }
        state.stickyBackup = backup.playerType.takeIf { backup.exactMatch }
        val result = backupResult(backup, refresh, AdVerdict.CLEAN)
        state.lastSource = backup.session
        state.lastVerdict = AdVerdict.CLEAN
        val normalized = timeline.normalize(variantUrl, result.content, backup.session)
        return result.copy(
            content = normalized.content,
            sequenceNormalized = normalized.sequenceNormalized,
            segmentsTrimmed = normalized.segmentsTrimmed,
        )
    }

    private suspend fun cleanOnce(raw: String, refresh: Refresh, firstEntry: Boolean): Result {
        val state = refresh.state
        val channelLogin = refresh.channelLogin
        val quality = refresh.quality
        val primaryHasAds = refresh.forceAd || AdMarkers.containsAds(raw)
        // The simulation hook has a clean window count as partly ad.
        val verdict = when {
            !primaryHasAds -> AdVerdict.CLEAN
            else -> adBlockEngine.classify(raw).takeUnless { it == AdVerdict.CLEAN } ?: AdVerdict.PARTIAL
        }

        // Keep a matching backup to avoid jumping between different live edges.
        // A lower rendition only bridges the break. Recheck the other sessions
        // on the next refresh, or go straight back to the clean primary.
        val sticky = state.stickyBackup
        if (sticky != null && !channelLogin.isNullOrBlank() && quality != null) {
            val kept = resolveBackup(channelLogin, quality, if (verdict == AdVerdict.FULL) fullWindowBudgetMs else partialWindowBudgetMs, sticky)
            // A fresh mint of the same player type can lose the rendition.
            if (kept?.exactMatch == true) return backupResult(kept, refresh, verdict)
            state.stickyBackup = null
        }

        if (!primaryHasAds) {
            adBlockEngine.reportAdBlocked(channelLogin)
            return Result(atLiveEdge(raw, refresh, PRIMARY_SESSION), Strategy.CLEAN)
        }

        if (!channelLogin.isNullOrBlank() && quality != null) {
            // An all-ad window (a pre-roll, or the stream just opened) has nothing
            // to play without a backup, so waiting longer for one is worth it. A
            // partial window still has content to serve while the backup lands.
            val budget = if (firstEntry || verdict == AdVerdict.FULL) fullWindowBudgetMs else partialWindowBudgetMs
            val backup = resolveBackup(channelLogin, quality, budget, only = null)
            if (backup != null) {
                state.stickyBackup = backup.playerType.takeIf { backup.exactMatch }
                return backupResult(backup, refresh, verdict)
            }
        }

        return try {
            val filtered = adBlockEngine.filterPlaylist(raw)
            val stripped = withoutStart(TwitchPrefetch.strip(filtered.content))
            // An empty window that is about to be held is not "skipping" anything:
            // [hold] reports the held state itself, and a poll that finds content
            // reports the skip here.
            if (!(holdEmptyWindows && segmentCount(stripped) == 0)) {
                adBlockEngine.reportFiltered(filtered, channelLogin)
            }
            Result(
                stripped,
                Strategy.STRIP,
                adSegmentsRemoved = filtered.adSegmentsRemoved,
                verdict = verdict,
            )
        } catch (t: Throwable) {
            // Never pass ads off as success: the pill goes red, and the raw
            // playlist keeps playback alive instead of dead-ending.
            adBlockEngine.reportResolutionFailure(channelLogin)
            Result(withoutStart(TwitchPrefetch.strip(raw)), Strategy.FAILED, verdict = verdict)
        }
    }

    // Cancellation has to get through here: caught as an error, a timeout once
    // ended the wait but not the resolution, which then recorded every backup
    // type as failed (see BackupStreamResolver).
    private suspend fun resolveBackup(channelLogin: String, quality: VariantQuality, budgetMs: Long, only: String?) =
        attempt {
            backupStreamResolver.resolveAdFreeMediaPlaylist(
                channelLogin = channelLogin,
                targetResolution = quality.resolution,
                targetFrameRate = quality.frameRate,
                nowMs = nowMs(),
                budgetMs = budgetMs,
                onlyPlayerType = only,
            )
        }

    private fun backupResult(backup: BackupStreamResolver.BackupResult, refresh: Refresh, verdict: AdVerdict): Result {
        adBlockEngine.reportAdBlocked(refresh.channelLogin)
        // Hints promoted from a backup are answered by the backup's own listings.
        observe(null, backup.mediaPlaylist, streamKey = "backup:${backup.session}")
        return Result(
            atLiveEdge(backup.mediaPlaylist, refresh, backup.session),
            Strategy.BACKUP,
            backupPlayerType = backup.playerType,
            backupSession = backup.session,
            qualityFallback = !backup.exactMatch,
            verdict = verdict,
        )
    }

    /**
     * An ad-free playlist, reaching as close to live as the low-latency setting
     * allows. Prefetch hints are only promoted once the same session has served
     * a clean window before: on the first refresh after a switch, or after an ad,
     * a hint can still be an ad segment whose markers have not reached the window.
     * Even then the hints can be the first segments of a pod that starts next,
     * so with a [prefetchGate] each one is routed through it.
     */
    private fun atLiveEdge(playlist: String, refresh: Refresh, source: String): String {
        if (!lowLatency()) return playlist
        val last = refresh.state.lastSource
        val settled = (last == null || last == source) && refresh.state.lastVerdict == AdVerdict.CLEAN
        return TwitchPrefetch.liveEdge(
            playlist,
            promotePrefetch = refresh.singleRendition && settled,
            route = { hint -> prefetchGate?.wrap(hint, refresh.variantUrl) ?: hint },
        )
    }

    /** Tells the [prefetchGate] what [playlist] lists, and which of it is ad. */
    private fun observe(variantUrl: String?, playlist: String, streamKey: String? = variantUrl) {
        val gate = prefetchGate ?: return
        gate.observe(variantUrl, playlist, adBlockEngine.adSegmentFlags(playlist), nowMs(), streamKey)
    }

    /**
     * Whether the promoted hint [segmentUrl] (from a playlist of [variantUrl])
     * may be played: true once a playlist lists it as content, false once one
     * lists it as an ad (or ends in one before it), and false if neither
     * happens within [promotedWaitMs] (a segment Twitch never confirmed is not
     * worth the risk). The player's own refreshes usually answer it, and the
     * answer is taken the moment one does; when none has come for
     * [promotedPollMs], the variant is fetched here (for its own hints: a
     * backup's are answered when the player's refresh reads the backup). A hint
     * whose variant has since gone (see [PrefetchGate.markGone]) is let
     * through. Without a gate every hint may be played.
     */
    suspend fun awaitPromoted(segmentUrl: String, variantUrl: String): Boolean {
        val gate = prefetchGate ?: return true
        val deadline = nowMs() + promotedWaitMs
        var fetchedAt: Long? = null
        while (true) {
            val seen = gate.changes.value
            gate.verdict(segmentUrl)?.let { return it }
            if (gate.sourceGone(segmentUrl)) return true
            val now = nowMs()
            if (now >= deadline) return false
            // The last time anything looked at the variant: the player, or this loop.
            val lastLook = listOfNotNull(gate.lastObserved(variantUrl), fetchedAt).maxOrNull()
            // Only the variant that gave the hint can list it (a backup's hint is
            // answered when the player's refresh reads the backup again).
            val ownHint = gate.sourceOf(segmentUrl) == variantUrl
            if (ownHint && (lastLook == null || now - lastLook >= promotedPollMs)) {
                fetchedAt = now
                val fresh = withTimeoutOrNull(minOf(holdFetchTimeoutMs, deadline - now)) {
                    attempt {
                        val response = httpClient.get(variantUrl)
                        if (response.status.value in 400..499) gate.markGone(variantUrl)
                        if (response.status.isSuccess()) response.bodyAsText() else null
                    }
                }
                if (fresh != null && fresh.trimStart().startsWith("#EXTM3U")) observe(variantUrl, fresh)
                continue
            }
            val untilLook = if (ownHint && lastLook != null) promotedPollMs - (now - lastLook) else deadline - now
            withTimeoutOrNull(minOf(deadline - now, untilLook).coerceAtLeast(1)) {
                gate.changes.first { it != seen }
            }
        }
    }

    /**
     * Drops `#EXT-X-START` from a window that had ads. Twitch adds it during a
     * pod to start the player at the top of the window, which is where the ad
     * begins; once the ad is cut it would only start the player further from
     * live than it needs to be.
     */
    private fun withoutStart(playlist: String): String =
        if ("#EXT-X-START" !in playlist) playlist
        else playlist.lines().filterNot { it.startsWith("#EXT-X-START") }.joinToString("\n")

    private suspend fun hold(
        variantUrl: String,
        emptyWindow: Result,
        refresh: Refresh,
        isCancelled: () -> Boolean,
        /** The all-ad window as Twitch sent it, for how long the break has left. */
        raw: String,
    ): Result {
        val startedAt = nowMs()
        var latest = emptyWindow
        onHold(refresh.channelLogin, true)
        adBlockEngine.reportAdBreakHeld(refresh.channelLogin, AdPodTiming.endsAtMs(raw, nowMs()))
        try {
            // One deadline for the whole hold. Polls start only inside holdMaxMs,
            // and the one in flight gets one fetch's worth of time to finish (a
            // pod often ends right at the limit). Checked only between polls, a
            // poll that began just inside the limit could otherwise spend a hung
            // fetch and backup waits past it, long enough for the desktop stall
            // watchdog to restart the player on a fresh session.
            withTimeoutOrNull(holdMaxMs + holdFetchTimeoutMs) {
                while (nowMs() - startedAt < holdMaxMs && !isCancelled()) {
                    when (val poll = pollHeld(variantUrl, refresh, isCancelled)) {
                        HoldPoll.Stop -> break
                        HoldPoll.Retry -> continue
                        is HoldPoll.Cleaned -> {
                            latest = poll.result
                            if (segmentCount(latest.content) > 0) break
                        }
                    }
                }
            }
        } finally {
            // Also when the request is cancelled mid-hold, or a hold that never
            // ends would keep the watchdog waiting for its longest allowance.
            onHold(refresh.channelLogin, false)
        }
        return latest.copy(heldMs = nowMs() - startedAt)
    }

    private sealed interface HoldPoll {
        object Stop : HoldPoll
        object Retry : HoldPoll
        class Cleaned(val result: Result) : HoldPoll
    }

    /** One poll of a held refresh: wait, re-fetch the variant, clean it. */
    private suspend fun pollHeld(variantUrl: String, refresh: Refresh, isCancelled: () -> Boolean): HoldPoll {
        pause(holdPollMs)
        if (isCancelled()) return HoldPoll.Stop
        var gone = false
        // Bounded like the desktop proxy's own variant fetch: left to the
        // client's timeout, one hung request could use up most of the hold.
        val fresh = withTimeoutOrNull(holdFetchTimeoutMs) {
            attempt {
                val response = httpClient.get(variantUrl)
                if (response.status.isSuccess()) response.bodyAsText() else null.also { gone = true }
            }
        }
        // The variant is gone (stream ended or the session expired): stop
        // holding and let the player's own error handling take over.
        if (gone) return HoldPoll.Stop
        if (fresh == null) return HoldPoll.Retry
        observe(variantUrl, fresh)
        val cleaned = cleanOnce(fresh, refresh, firstEntry = true)
        // Still nothing to play: the break may have grown (another ad of it listed), so say again when it ends.
        if (cleaned.strategy == Strategy.STRIP && segmentCount(cleaned.content) == 0) {
            adBlockEngine.reportAdBreakHeld(refresh.channelLogin, AdPodTiming.endsAtMs(fresh, nowMs()))
        }
        return HoldPoll.Cleaned(cleaned)
    }

    companion object {
        private const val MAX_VARIANTS = 32

        const val DEFAULT_FULL_WINDOW_BUDGET_MS = 3_000L
        const val DEFAULT_HOLD_POLL_MS = 2_000L
        const val DEFAULT_HOLD_MAX_MS = 40_000L

        /** How long one re-fetch of a held variant may take; a playlist normally loads in well under a second. */
        const val DEFAULT_HOLD_FETCH_TIMEOUT_MS = 3_000L

        /**
         * How long a promoted hint can wait to be listed. Twitch lists a segment
         * as soon as it is complete, about one segment (2 s) after it is hinted,
         * or two for the second hint; three segments allows for a slow edge.
         */
        const val DEFAULT_PROMOTED_WAIT_MS = 6_000L

        /**
         * A player on the tightened target duration reloads the variant every
         * segment, and with its own start-up buffer that answers a hint before
         * the player needs it. Only when its reload is this late is the variant
         * fetched for the hint, so normal playback adds no requests to Twitch.
         */
        const val DEFAULT_PROMOTED_POLL_MS = 2_500L

        /**
         * The longest [clean] keeps one refresh with the default limits: the
         * first pass's backup waits (the sticky backup, then any other), then
         * the whole hold, whose deadline covers every poll, fetch and backup
         * wait inside it. A player watchdog that restarts a stream for not
         * starting has to wait at least this long, or it restarts every
         * pre-roll that is being waited out.
         */
        const val MAX_HELD_REFRESH_MS =
            2 * DEFAULT_FULL_WINDOW_BUDGET_MS + DEFAULT_HOLD_MAX_MS + DEFAULT_HOLD_FETCH_TIMEOUT_MS

        /** Segment URIs in a media playlist: every non-blank line that is not a tag. */
        fun segmentCount(playlist: String): Int =
            playlist.lineSequence().count { line ->
                val trimmed = line.trim()
                trimmed.isNotEmpty() && !trimmed.startsWith("#")
            }
    }
}
