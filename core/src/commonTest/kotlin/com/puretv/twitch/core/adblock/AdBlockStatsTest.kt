package com.puretv.twitch.core.adblock

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.puretv.twitch.core.adblock.MediaPlaylistCleaner.Result
import com.puretv.twitch.core.adblock.MediaPlaylistCleaner.Strategy

class AdBlockStatsTest {
    @Test fun countsWhatTheBlockerDid() {
        val stats = AdBlockStats()
        stats.record(Result("a", Strategy.CLEAN))
        stats.record(Result("a", Strategy.BACKUP, backupPlayerType = "frontpage", verdict = AdVerdict.FULL, qualityFallback = true))
        stats.record(Result("a", Strategy.BACKUP, backupPlayerType = "embed" + BackupStreamResolver.FRESH, verdict = AdVerdict.FULL))
        stats.record(Result("a", Strategy.STRIP, adSegmentsRemoved = 3, verdict = AdVerdict.PARTIAL))
        stats.record(Result("a", Strategy.STRIP, adSegmentsRemoved = 2, heldMs = 12_000, verdict = AdVerdict.FULL))
        stats.record(Result("a", Strategy.FAILED, verdict = AdVerdict.PARTIAL))
        val s = stats.snapshot()
        assertEquals(6, s.refreshes)
        assertEquals(5, s.adRefreshes)
        assertEquals(2, s.backupServed)
        assertEquals(1, s.qualityFallbacks)
        assertEquals(1, s.rescued)
        assertEquals(2, s.stripped)
        assertEquals(5, s.adSegmentsRemoved)
        assertEquals(1, s.heldRefreshes)
        assertEquals(12_000, s.heldMs)
        assertEquals(1, s.failed)
    }

    @Test fun theSummaryIsPlainCountsOnly() {
        val stats = AdBlockStats()
        assertEquals("no playlist refreshed yet", stats.summary())
        stats.record(Result("https://x.ttvnw.net/secret.m3u8?token=abc", Strategy.STRIP, adSegmentsRemoved = 1, heldMs = 5_000, verdict = AdVerdict.FULL))
        val text = stats.summary()
        assertTrue("ad cut out 1" in text && "longest 5 s" in text)
        assertFalse("ttvnw" in text || "token" in text, "never content of a playlist")
    }

    @Test fun resetStartsAgain() {
        val stats = AdBlockStats().apply { record(Result("a", Strategy.CLEAN)) }
        stats.reset()
        assertEquals(0, stats.snapshot().refreshes)
    }
}
