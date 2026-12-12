package com.puretv.twitch.core.adblock

import com.puretv.twitch.core.stream.StreamResolver
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * SECTION 4.1 [CRITICAL — the actual ad remover] — backup player-type swap.
 *
 * Server-side port of the primary technique in pixeltris/TwitchAdSolutions
 * (vaft). Twitch fingerprints the GQL `playerType` for ad targeting: the web
 * player (`site`) gets the most ads, while `embed`/`popout` frequently get an
 * ad-free manifest for the *same* live stream at the *same* instant.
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
 */
class BackupStreamResolver(
    private val httpClient: HttpClient,
    private val streamResolver: StreamResolver,
    /**
     * Player types to try, in order. Every app now resolves its PRIMARY stream as
     * [com.puretv.twitch.core.stream.StreamResolver.PRIMARY_PLAYER_TYPE]
     * (`popout`), so trying `popout` again here would only re-ask the session
     * that just served the ad. `embed` is the usual clean alternative; `site`
     * (the web player) is a last try. Both deliver Source quality on the default
     * `web` platform, so they need no GQL hash or variable changes. Adapted from
     * vaft's `BackupPlayerTypes` (minus `autoplay`, which needs
     * `platform=android` and only yields 360p).
     */
    private val backupPlayerTypes: List<String> = DEFAULT_BACKUP_PLAYER_TYPES,
    private val cacheTtlMs: Long = 90_000,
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
) {
    private data class CachedMaster(val master: String, val fetchedAtMs: Long)

    // key = "channel|playerType"
    private val masterCache = HashMap<String, CachedMaster>()
    private val failedAtMs = HashMap<String, Long>()
    private val cacheLock = Mutex()

    /**
     * Returns an ad-free media playlist for [channelLogin] at the requested
     * quality, or null if no backup player type produced a clean one (caller
     * should then fall back to [ManifestRewriter]).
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
    ): BackupResult? {
        for (playerType in backupPlayerTypes) {
            val master = cachedOrFetchMaster(channelLogin, playerType, oauthToken, nowMs) ?: continue
            val variantUrl = streamResolver.selectVariantUrl(master, targetResolution, targetFrameRate) ?: continue

            // An error answer (a 403 from an expired session, a 404 after a restart) has
            // no ad markers either, so it must not pass for an ad-free playlist.
            val media = runCatching {
                val response = httpClient.get(variantUrl)
                response.bodyAsText().takeIf { response.status.isSuccess() && it.trimStart().startsWith("#EXTM3U") }
            }.getOrNull()
            if (media == null) {
                // The cached master/token is probably stale (stream restarted or
                // token expired) — drop it so the next attempt re-mints.
                invalidate(channelLogin, playerType)
                continue
            }
            if (!AdMarkers.containsAds(media)) {
                return BackupResult(playerType = playerType, mediaPlaylist = media)
            }
        }
        return null
    }

    private suspend fun cachedOrFetchMaster(
        channelLogin: String,
        playerType: String,
        oauthToken: String?,
        nowMs: Long,
    ): String? {
        val key = "$channelLogin|$playerType"
        cacheLock.withLock {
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
        }
        val master = runCatching {
            streamResolver.resolveMasterPlaylist(channelLogin, oauthToken, playerType).rawContent
        }.getOrNull()
        cacheLock.withLock {
            if (master == null) {
                failedAtMs[key] = nowMs
                // Same bound as the master cache, and for the same reason.
                if (failedAtMs.size > maxEntries) failedAtMs.entries.removeAll { nowMs - it.value >= failureBackoffMs }
            } else {
                masterCache[key] = CachedMaster(master, nowMs)
                pruneLocked(nowMs)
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

    data class BackupResult(val playerType: String, val mediaPlaylist: String)

    companion object {
        /** The backup order every app ships with (see the constructor). */
        val DEFAULT_BACKUP_PLAYER_TYPES: List<String> = listOf("embed", "site")
    }
}
