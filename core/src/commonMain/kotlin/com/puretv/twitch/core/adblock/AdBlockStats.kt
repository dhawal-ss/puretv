package com.puretv.twitch.core.adblock

import kotlin.concurrent.Volatile
import kotlin.jvm.Synchronized

/**
 * What the ad blocker did since the app started, for "Report a problem" on every platform:
 * how many playlist refreshes it looked at, how many had an ad, and what it did about each
 * (served a clean backup, cut the ad out, held the picture), and how long it held. Counts only,
 * in memory, never a channel name or a link, and nothing leaves the device unless the viewer
 * pastes the report somewhere. Recorded by [MediaPlaylistCleaner] for every player.
 */
class AdBlockStats {
    data class Snapshot(
        val refreshes: Int,
        val adRefreshes: Int,
        val backupServed: Int,
        /** Backup refreshes served from a fresh session opened mid-break (see [BackupStreamResolver]). */
        val rescued: Int,
        val stripped: Int,
        val adSegmentsRemoved: Int,
        val heldRefreshes: Int,
        val heldMs: Long,
        val longestHeldMs: Long,
        val failed: Int,
        val qualityFallbacks: Int,
    )

    private var refreshes = 0
    private var adRefreshes = 0
    private var backupServed = 0
    private var qualityFallbacks = 0
    private var rescued = 0
    private var stripped = 0
    private var adSegmentsRemoved = 0
    private var heldRefreshes = 0
    private var heldMs = 0L
    private var longestHeldMs = 0L
    private var failed = 0

    @Volatile private var startedAtMs: Long = 0L

    /** One refresh's outcome. */
    @Synchronized
    fun record(result: MediaPlaylistCleaner.Result) {
        refreshes++
        if (result.verdict != AdVerdict.CLEAN) adRefreshes++
        when (result.strategy) {
            MediaPlaylistCleaner.Strategy.BACKUP -> {
                backupServed++
                if (result.qualityFallback) qualityFallbacks++
                if (result.backupPlayerType?.endsWith(BackupStreamResolver.FRESH) == true) rescued++
            }
            MediaPlaylistCleaner.Strategy.STRIP -> {
                stripped++
                adSegmentsRemoved += result.adSegmentsRemoved
            }
            MediaPlaylistCleaner.Strategy.FAILED -> failed++
            MediaPlaylistCleaner.Strategy.CLEAN -> Unit
        }
        if (result.heldMs > 0) {
            heldRefreshes++
            heldMs += result.heldMs
            if (result.heldMs > longestHeldMs) longestHeldMs = result.heldMs
        }
    }

    @Synchronized
    fun snapshot() = Snapshot(refreshes, adRefreshes, backupServed, rescued, stripped, adSegmentsRemoved, heldRefreshes, heldMs, longestHeldMs, failed, qualityFallbacks)

    @Synchronized
    fun reset() {
        refreshes = 0; adRefreshes = 0; backupServed = 0; rescued = 0; stripped = 0
        qualityFallbacks = 0
        adSegmentsRemoved = 0; heldRefreshes = 0; heldMs = 0; longestHeldMs = 0; failed = 0
    }

    /** A few readable lines for a report. */
    fun summary(): String {
        val s = snapshot()
        if (s.refreshes == 0) return "no playlist refreshed yet"
        return buildString {
            appendLine("playlist refreshes ${s.refreshes}, with an ad ${s.adRefreshes}")
            appendLine("clean backup served ${s.backupServed} (fresh session ${s.rescued}, quality fallback ${s.qualityFallbacks}), ad cut out ${s.stripped} (${s.adSegmentsRemoved} segments)")
            append("held ${s.heldRefreshes} refreshes, ${s.heldMs / 1000} s in all, longest ${s.longestHeldMs / 1000} s; failed ${s.failed}")
        }
    }
}
