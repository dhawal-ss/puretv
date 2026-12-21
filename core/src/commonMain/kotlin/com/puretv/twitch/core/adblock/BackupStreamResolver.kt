package com.puretv.twitch.core.adblock

import com.puretv.twitch.core.model.PlaylistVariant
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.stream.HlsMasterParser
import com.puretv.twitch.core.stream.HlsMasterParser.VariantTarget
import com.puretv.twitch.core.stream.MasterPlaylistResult
import com.puretv.twitch.core.stream.PlayerTypeOrder
import com.puretv.twitch.core.stream.StreamResolver
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * SECTION 4.1 [CRITICAL — the actual ad remover] — backup player-type swap.
 *
 * Twitch targets ads by the GQL `playerType`: the web player (`site`) gets the
 * most, while other player types often get an ad-free manifest for the *same*
 * live stream at the *same* instant.
 *
 * So when the primary stream's media playlist contains a stitched ad, instead
 * of stalling through it (the [ManifestRewriter] fallback), we:
 *   1. mint a fresh playback token under a different player type,
 *   2. rebuild the usher master URL and fetch it,
 *   3. pull the SAME quality's media playlist out of that master,
 *   4. and if it's clean (no `stitched` signifier), serve it verbatim.
 * A clean match beats a lower-quality fallback, regardless of player type.
 *
 * Only if every backup player type is also showing the ad do we fall back to
 * segment stripping. Master playlists per player type are cached briefly
 * (the token is valid for minutes) so an active ad break doesn't mint a new
 * token on every ~2s playlist refresh.
 *
 * A mint runs once per `channel|playerType` at a time, in [scope], and the
 * refresh that asked for it only waits on it. The refresh is bounded (the
 * player is waiting on it) but the mint is not cut short with it: a mint that
 * takes longer than one refresh's budget still lands in the cache for the next
 * refresh, instead of being abandoned and recorded as a failure.
 */
class BackupStreamResolver(
    private val httpClient: HttpClient,
    private val streamResolver: StreamResolver,
    /**
     * Player types to try, in order of preference ([PlayerTypeOrder.BACKUPS]).
     * A startup promotion removes the winning session from the backup
     * cache so a break always gets an independent session.
     */
    private val backupPlayerTypes: List<String> = DEFAULT_BACKUP_PLAYER_TYPES,
    /**
     * How long a backup master is reused. Its playback token lives about 20
     * minutes and its media playlist URLs stay valid for over half an hour, so
     * ten minutes is safe; a master that did go stale answers 4xx and is
     * dropped at once (see [fetchMedia]). Shorter meant re-minting during
     * most ad breaks, with the player waiting on it.
     */
    private val cacheTtlMs: Long = 600_000,
    /** Per-request bound on a backup media playlist fetch, as for the primary's. */
    private val mediaTimeoutMs: Long = 3_000,
    /**
     * How long a failed mint or master fetch is remembered. Without it, an ad
     * break where a backup type keeps failing re-minted a token on every ~2s
     * playlist refresh: extra GQL calls for Twitch to notice, and extra time
     * holding up the refresh while each attempt timed out.
     */
    private val failureBackoffMs: Long = 15_000,
    /**
     * Hard cap on cached masters. Only the active channel's entries matter, so a
     * small cap is plenty; without it the map grew one entry per
     * `channel|playerType` ever visited (each holding a full master playlist) and
     * was never evicted by size — an unbounded leak over a long channel-surfing
     * session.
     */
    private val maxEntries: Int = 32,
    /** Where mints run, so they can outlive the refresh that started them. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /**
     * Player types for a rescue (see [rescue]): fresh sessions of these, opened when every
     * cached backup is in the same break. The primary type comes first: its own session is
     * the one showing the ad, but a session opened now is a new viewer to Twitch, and the
     * primary type is the one that opens clean most often. Never `site`.
     */
    private val rescuePlayerTypes: List<String> = (listOf(PlayerTypeOrder.PRIMARY) + backupPlayerTypes).distinct(),
    /** Rescues (one fresh session each) per channel are at least this far apart... */
    private val rescueCooldownMs: Long = 10_000,
    /** ...and at most [rescueMaxPerWindow] in any [rescueWindowMs]: a break nothing can fill costs Twitch a token request every 20 s on average. */
    private val rescueMaxPerWindow: Int = 30,
    private val rescueWindowMs: Long = 600_000,
) {
    private data class CachedMaster(val master: MasterPlaylistResult, val fetchedAtMs: Long)

    // Per channel: when rescues ran (for the limits) and the fresh sessions they opened.
    private val rescuesAt = HashMap<String, ArrayDeque<Long>>()
    private val rescuedLabels = HashMap<String, List<String>>()
    private val rescueTurns = HashMap<String, Int>()

    // key = "channel|playerType"
    private val masterCache = HashMap<String, CachedMaster>()
    private val failedAtMs = HashMap<String, Long>()
    private val inFlight = HashMap<String, Deferred<MasterPlaylistResult?>>()
    private val cacheLock = Mutex()

    /**
     * Returns an ad-free media playlist for [channelLogin] at the requested
     * quality, or null if no backup player type produced a clean one in time
     * (caller should then fall back to [ManifestRewriter]).
     *
     * Ask in parallel. Prefer a clean match, breaking ties by player type.
     * Once we have playable content, wait only briefly for a better answer
     * within [budgetMs]. Slow mints still warm the next refresh.
     *
     * [nowMs] is supplied by the caller (e.g. `System.currentTimeMillis()` on
     * the JVM) to keep this class in `commonMain` without a platform clock.
     */
    suspend fun resolveAdFreeMediaPlaylist(
        channelLogin: String,
        targetResolution: String,
        targetFrameRate: Double,
        nowMs: Long,
        oauthToken: String? = null,
        budgetMs: Long = Long.MAX_VALUE,
        /** Ask this one player type only (the backup already being served). */
        onlyPlayerType: String? = null,
    ): BackupResult? {
        val types = onlyPlayerType?.let { listOf(it) }
            ?: (backupPlayerTypes + cacheLock.withLock { rescuedLabels[channelLogin].orEmpty() })
        val target = VariantTarget(targetResolution, targetFrameRate)
        val answers = race(channelLogin, types, nowMs, oauthToken, budgetMs, target::exact, target::select)
        val best = answers.filterNot { it.hasAds }.minWithOrNull(compareBy(target.order) { it.variant })
        if (best == null) {
            if (onlyPlayerType == null && answers.any { it.hasAds }) rescue(channelLogin, nowMs, oauthToken)
            return null
        }
        // The media URL path changes on a fresh mint. Mark that switch on the timeline too.
        return BackupResult(
            playerType = best.type,
            mediaPlaylist = best.media,
            session = "${best.type}@${best.variant.url.substringBefore('?')}",
            exactMatch = target.exact(best.variant),
        )
    }

    /**
     * When the initial master falls short of full HD, check the sessions we warm
     * for ad breaks. Only fetch media for an actual upgrade. Keep the whole signed
     * master together, including the lower renditions for Auto and audio only.
     */
    internal suspend fun bestStartupMaster(
        channelLogin: String,
        primary: MasterPlaylistResult,
        nowMs: Long,
    ): MasterPlaylistResult {
        val top = primary.variants.maxWithOrNull(VIDEO_ORDER) ?: return primary
        val pixels = HlsMasterParser.pixelCount(top.resolution)
        if (pixels <= 0 || pixels >= 1920 * 1080) return primary
        val answers = race(channelLogin, backupPlayerTypes, nowMs, null, STARTUP_BUDGET_MS, { false }) { variants ->
            // A higher ceiling must not take away a fixed quality or audio-only choice.
            if (!primary.variants.all { old -> variants.any { it.resolution == old.resolution } }) return@race null
            variants.maxWithOrNull(VIDEO_ORDER)?.takeIf {
                HlsMasterParser.pixelCount(it.resolution) > pixels && it.frameRate + 1 >= top.frameRate
            }
        }
        val best = answers.filterNot { it.hasAds }.maxWithOrNull(compareBy(VIDEO_ORDER) { it.variant })
            ?: return primary
        // Never try to fill a break with the same session we just promoted.
        invalidate(channelLogin, best.type, best.master)
        return best.master
    }

    private class Candidate(val type: String, val master: MasterPlaylistResult, val variant: PlaylistVariant, val media: String) {
        val hasAds = AdMarkers.containsAds(media)
    }

    /** Collect in completion order but return in preference order. Only the receiver mutates answers. */
    private suspend fun race(
        channelLogin: String,
        types: List<String>,
        nowMs: Long,
        oauthToken: String?,
        budgetMs: Long,
        exact: (PlaylistVariant) -> Boolean,
        select: (List<PlaylistVariant>) -> PlaylistVariant?,
    ): List<Candidate> {
        val answers = arrayOfNulls<Candidate>(types.size)
        coroutineScope {
            val completed = Channel<Pair<Int, Candidate?>>(types.size)
            val attempts = types.mapIndexed { index, playerType ->
                launch {
                    var answer: Candidate? = null
                    try {
                        val master = cachedOrFetchMaster(channelLogin, playerType, oauthToken, nowMs) ?: return@launch
                        val variant = select(master.variants) ?: return@launch
                        val media = fetchMedia(channelLogin, playerType, master, variant.url) ?: return@launch
                        answer = Candidate(playerType, master, variant, media)
                    } finally {
                        completed.trySend(index to answer)
                    }
                }
            }
            val pending = types.indices.toMutableSet()
            var bestExact = types.size
            var clean = false
            suspend fun receive() {
                val (index, candidate) = completed.receive()
                pending.remove(index)
                answers[index] = candidate
                if (candidate != null && !candidate.hasAds) {
                    clean = true
                    if (exact(candidate.variant)) bestExact = minOf(bestExact, index)
                }
            }
            try {
                withTimeoutOrNull(budgetMs) {
                    while (pending.isNotEmpty() && !clean) receive()
                    withTimeoutOrNull(QUALITY_GRACE_MS) {
                        while (pending.any { it < bestExact }) receive()
                    }
                }
            } finally {
                attempts.forEach { it.cancel() }
            }
        }
        return answers.filterNotNull()
    }

    /**
     * Every backup session showed an ad: the break reaches every session this app holds
     * (a commercial the streamer runs reaches every viewer). A session opened now is a new
     * viewer, and new sessions of these player types usually open clean, so a rescue mints a
     * fresh session in the background. The refresh that asked does not wait: it strips or
     * holds as before, and the next refresh, about two seconds later, finds the fresh session
     * ready ([rescuedLabels] are tried after the usual backups). A fresh session that carries
     * an ad of its own is passed over like any other, and the next rescue tries the next type.
     *
     * One player type per rescue, in turn from [rescuePlayerTypes] (the primary type first),
     * at most one rescue per [rescueCooldownMs] and [rescueMaxPerWindow] per [rescueWindowMs].
     * Live soaks showed both sides of this: a break where a fresh session was clean while the
     * cached ones were not (filled in seconds), and a break that reached even fresh sessions
     * for a while, which only a retry some seconds later got out of.
     */
    private suspend fun rescue(channelLogin: String, nowMs: Long, oauthToken: String?) {
        val labels = rescuePlayerTypes.distinct().filter { it != SITE }.map { it + FRESH }
        if (channelLogin.isBlank() || labels.isEmpty()) return
        val label = cacheLock.withLock {
            val times = rescuesAt.getOrPut(channelLogin) { ArrayDeque() }
            while (times.isNotEmpty() && nowMs - times.first() >= rescueWindowMs) times.removeFirst()
            val ok = (times.isEmpty() || nowMs - times.last() >= rescueCooldownMs) && times.size < rescueMaxPerWindow
            if (!ok) return@withLock null
            // A new break starts again from the primary type; the turn only carries on within one.
            if (times.isEmpty() || nowMs - times.last() >= RESCUE_NEW_BREAK_MS) rescueTurns.remove(channelLogin)
            times.addLast(nowMs)
            val turn = (rescueTurns[channelLogin] ?: 0)
            rescueTurns[channelLogin] = turn + 1
            val next = labels[turn % labels.size]
            // Only labels minted so far are tried, so an unminted one never mints on a refresh.
            rescuedLabels[channelLogin] = (rescuedLabels[channelLogin].orEmpty() + next).distinct()
            // A session this label opened before is in the break too by now: replace it.
            masterCache.remove("$channelLogin|$next")
            failedAtMs.remove("$channelLogin|$next")
            // Same bound as the master cache.
            while (rescuesAt.size > maxEntries) rescuesAt.remove(rescuesAt.keys.first())
            while (rescuedLabels.size > maxEntries) rescuedLabels.remove(rescuedLabels.keys.first())
            while (rescueTurns.size > maxEntries) rescueTurns.remove(rescueTurns.keys.first())
            next
        } ?: return
        scope.launch { cachedOrFetchMaster(channelLogin, label, oauthToken, nowMs) }
    }

    /**
     * Starts minting every backup type's master for [channelLogin], so the
     * first ad finds them ready instead of paying a token mint and a usher
     * round trip while the player waits. Types already cached, in flight or in
     * backoff are left alone, so calling it again is cheap.
     */
    fun prewarm(channelLogin: String, nowMs: Long, oauthToken: String? = null) {
        if (channelLogin.isBlank()) return
        for (playerType in backupPlayerTypes) {
            scope.launch { cachedOrFetchMaster(channelLogin, playerType, oauthToken, nowMs) }
        }
    }

    private suspend fun fetchMedia(
        channelLogin: String,
        playerType: String,
        master: MasterPlaylistResult,
        variantUrl: String,
    ): String? {
        // Bounded on its own, like the primary's refresh: a hung edge must not
        // hold the player's refresh for the client's 15 s.
        val response = attempt { withTimeoutOrNull(mediaTimeoutMs) { httpClient.get(variantUrl) } } ?: return null
        val media = attempt { withTimeoutOrNull(mediaTimeoutMs) { response.bodyAsText() } } ?: return null
        // An error answer (a 403 from an expired session, a 404 after a restart) has
        // no ad markers either, so it must not pass for an ad-free playlist.
        if (!response.status.isSuccess() || !media.trimStart().startsWith("#EXTM3U")) {
            // A 4xx means the cached master/token is stale (stream restarted or
            // token expired): drop it so the next attempt re-mints. A 5xx or a
            // timeout says nothing about the token and keeps it.
            if (response.status.value !in 500..599) invalidate(channelLogin, playerType, master)
            return null
        }
        if ("#EXTINF:" !in media || MediaPlaylistCleaner.segmentCount(media) == 0) return null
        return media
    }

    private suspend fun cachedOrFetchMaster(
        channelLogin: String,
        playerType: String,
        oauthToken: String?,
        nowMs: Long,
    ): MasterPlaylistResult? {
        val key = "$channelLogin|$playerType"
        val pending = cacheLock.withLock {
            val cached = masterCache[key]
            if (cached != null) {
                if (nowMs - cached.fetchedAtMs < cacheTtlMs) return cached.master
                // Stale — drop it so the map doesn't accumulate dead entries.
                masterCache.remove(key)
            }
            val failedAt = failedAtMs[key]
            if (failedAt != null) {
                if (nowMs - failedAt < failureBackoffMs) return null
                failedAtMs.remove(key)
            }
            inFlight[key] ?: scope.async { mint(key, channelLogin, playerType, oauthToken, nowMs) }
                .also { inFlight[key] = it }
        }
        return try {
            pending.await()
        } catch (e: CancellationException) {
            // Either this refresh gave up (rethrown by ensureActive) or the mint's
            // scope was shut down, which says nothing about the player type.
            currentCoroutineContext().ensureActive()
            null
        }
    }

    private suspend fun mint(key: String, channelLogin: String, playerType: String, oauthToken: String?, nowMs: Long): MasterPlaylistResult? {
        var master: MasterPlaylistResult? = null
        var failed = false
        try {
            // A rescue's label ("embed" + FRESH) is a fresh session of the plain type.
            master = attempt { streamResolver.resolveMasterPlaylist(channelLogin, oauthToken, playerType.removeSuffix(FRESH)) }
                ?.takeIf { it.variants.isNotEmpty() }
            failed = master == null
        } finally {
            // Also on cancellation, so a shut-down mint is not waited on forever.
            withContext(NonCancellable) {
                cacheLock.withLock {
                    inFlight.remove(key)
                    if (failed) {
                        failedAtMs[key] = nowMs
                        // Same bound as the master cache, and for the same reason.
                        if (failedAtMs.size > maxEntries) failedAtMs.entries.removeAll { nowMs - it.value >= failureBackoffMs }
                    } else if (master != null) {
                        masterCache[key] = CachedMaster(master!!, nowMs)
                        pruneLocked(nowMs)
                    }
                }
            }
        }
        return master
    }

    /** Caller must hold [cacheLock]. Drop expired entries, then evict oldest down to [maxEntries]. */
    private fun pruneLocked(nowMs: Long) {
        masterCache.entries.removeAll { nowMs - it.value.fetchedAtMs >= cacheTtlMs }
        if (masterCache.size > maxEntries) {
            masterCache.entries
                .sortedBy { it.value.fetchedAtMs }
                .take(masterCache.size - maxEntries)
                .forEach { masterCache.remove(it.key) }
        }
    }

    private suspend fun invalidate(channelLogin: String, playerType: String, master: MasterPlaylistResult) {
        val key = "$channelLogin|$playerType"
        cacheLock.withLock { if (masterCache[key]?.master === master) masterCache.remove(key) }
    }

    data class BackupResult(
        val playerType: String,
        val mediaPlaylist: String,
        /** Which session of [playerType] answered; changes when the type is minted afresh. */
        val session: String = playerType,
        /** Only a matching rendition can replace the primary past the end of the break. */
        val exactMatch: Boolean = true,
    )

    companion object {
        private const val QUALITY_GRACE_MS = 250L
        private const val STARTUP_BUDGET_MS = 500L
        private val VIDEO_ORDER = compareBy<PlaylistVariant>(
            { it.quality != StreamQuality.AUDIO_ONLY }, { HlsMasterParser.pixelCount(it.resolution) },
            { it.frameRate }, { it.bandwidth },
        )

        /** The backup order every app ships with (see the constructor). */
        val DEFAULT_BACKUP_PLAYER_TYPES: List<String> = PlayerTypeOrder.BACKUPS

        /** Marks a rescue's fresh session of a player type ("embed*"), kept apart from the cached one. */
        const val FRESH = "*"

        private const val SITE = "site"

        /** Rescues this far apart belong to different breaks. */
        private const val RESCUE_NEW_BREAK_MS = 60_000L
    }
}

/**
 * [runCatching] for the ad blocker's network calls, except that cancellation
 * goes through. A refresh that ran out of time, or a player that closed the
 * request, is not a failed fetch: swallowing it made the caller record a
 * failure for a player type that was merely slow, and carry on as if it were
 * still allowed to run.
 */
internal inline fun <T> attempt(block: () -> T): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
