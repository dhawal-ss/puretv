package com.puretv.twitch.core.adblock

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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.concurrent.Volatile
import kotlin.jvm.Synchronized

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
 * First clean player type wins → seamless, ad-free, no freeze.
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
     * Never the primary's own type, which would only re-ask the session that
     * just served the ad. All of them deliver Source quality on the default
     * `web` platform, so they need no GQL hash or variable changes.
     */
    private val backupPlayerTypes: List<String> = DEFAULT_BACKUP_PLAYER_TYPES,
    /**
     * How long a backup master is reused. Its playback token lives about 20
     * minutes and its media playlist URLs stay valid for over half an hour, so
     * ten minutes is safe; a master that did go stale answers 4xx and is
     * dropped at once (see [tryPlayerType]). Shorter meant re-minting during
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
    private data class CachedMaster(val master: String, val fetchedAtMs: Long)

    // Per channel: when rescues ran (for the limits) and the fresh sessions they opened.
    private val rescuesAt = HashMap<String, ArrayDeque<Long>>()
    private val rescuedLabels = HashMap<String, List<String>>()
    private val rescueTurns = HashMap<String, Int>()

    // key = "channel|playerType"
    private val masterCache = HashMap<String, CachedMaster>()
    private val failedAtMs = HashMap<String, Long>()
    private val inFlight = HashMap<String, Deferred<String?>>()
    private val cacheLock = Mutex()

    /**
     * Returns an ad-free media playlist for [channelLogin] at the requested
     * quality, or null if no backup player type produced a clean one in time
     * (caller should then fall back to [ManifestRewriter]).
     *
     * Every backup type is asked at once, and the most preferred clean answer
     * wins: a type is only passed over once it has answered with an ad or an
     * error. When [budgetMs] runs out first, the best clean answer already in
     * is used, so a quick second choice is not thrown away while the first
     * choice is still minting. The mints carry on in the background either way.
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
        val answers = Answers(types.size)
        val found = coroutineScope {
            val attempts = types.mapIndexed { index, playerType ->
                async {
                    tryPlayerType(channelLogin, playerType, targetResolution, targetFrameRate, nowMs, oauthToken, answers)
                        ?.also { answers.set(index, it) }
                }
            }
            try {
                withTimeoutOrNull(budgetMs) {
                    for (attempt in attempts) attempt.await()?.let { return@withTimeoutOrNull it }
                    null
                } ?: answers.best()
            } finally {
                attempts.forEach { it.cancel() }
            }
        }
        // Every session asked is in the break: open fresh ones for the next refresh.
        if (found == null && onlyPlayerType == null && answers.sawAd) rescue(channelLogin, nowMs, oauthToken)
        return found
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

    private suspend fun tryPlayerType(
        channelLogin: String,
        playerType: String,
        targetResolution: String,
        targetFrameRate: Double,
        nowMs: Long,
        oauthToken: String?,
        answers: Answers? = null,
    ): BackupResult? {
        val master = cachedOrFetchMaster(channelLogin, playerType, oauthToken, nowMs) ?: return null
        val variantUrl = streamResolver.selectVariantUrl(master, targetResolution, targetFrameRate) ?: return null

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
            if (response.status.value !in 500..599) invalidate(channelLogin, playerType)
            return null
        }
        if (AdMarkers.containsAds(media)) {
            answers?.sawAd = true
            return null
        }
        // The media URL path is per session: a re-mint of the same type (after a
        // 4xx, or once the cached master ages out) is a new session, and the
        // timeline has to mark the switch to it like any other.
        return BackupResult(playerType = playerType, mediaPlaylist = media, session = "$playerType@${variantUrl.substringBefore('?')}")
    }

    private suspend fun cachedOrFetchMaster(
        channelLogin: String,
        playerType: String,
        oauthToken: String?,
        nowMs: Long,
    ): String? {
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

    private suspend fun mint(key: String, channelLogin: String, playerType: String, oauthToken: String?, nowMs: Long): String? {
        var master: String? = null
        var failed = false
        try {
            // A rescue's label ("embed" + FRESH) is a fresh session of the plain type.
            master = attempt { streamResolver.resolveMasterPlaylist(channelLogin, oauthToken, playerType.removeSuffix(FRESH)).rawContent }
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

    private suspend fun invalidate(channelLogin: String, playerType: String) {
        cacheLock.withLock { masterCache.remove("$channelLogin|$playerType") }
    }

    /**
     * The clean answers in so far, by preference. Written by attempts that can
     * run on other threads (the caller's dispatcher may be a pool) and read by
     * the refresh once its budget runs out, without an await to order the two.
     */
    private class Answers(size: Int) {
        private val byPreference = arrayOfNulls<BackupResult>(size)

        /** At least one session answered with an ad (rather than only errors or timeouts). */
        @Volatile var sawAd = false

        @Synchronized
        fun set(index: Int, answer: BackupResult) {
            byPreference[index] = answer
        }

        @Synchronized
        fun best(): BackupResult? = byPreference.firstOrNull { it != null }
    }

    data class BackupResult(
        val playerType: String,
        val mediaPlaylist: String,
        /** Which session of [playerType] answered; changes when the type is minted afresh. */
        val session: String = playerType,
    )

    companion object {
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
