package com.puretv.twitch.core.stream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveEdgeTest {
    // 2026-10-19T21:37:10.618Z
    private val t0 = 1_792_445_830_618L

    private fun playlist(vararg stamps: String) = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-TARGETDURATION:2")
        stamps.forEachIndexed { i, s ->
            appendLine("#EXT-X-PROGRAM-DATE-TIME:$s")
            appendLine("#EXTINF:2.000,live")
            appendLine("https://cdn.invalid/seg-$i")
        }
    }

    @Test fun parsesUtcTimes() {
        assertEquals(0L, LiveEdge.parseIso("1970-01-01T00:00:00Z"))
        assertEquals(t0, LiveEdge.parseIso("2026-10-19T21:37:10.618Z"))
        assertEquals(951_782_400_000L, LiveEdge.parseIso("2000-02-29T00:00:00Z"))
        assertEquals(t0, LiveEdge.parseIso("2026-10-19T23:37:10.618+02:00"))
        assertEquals(t0 - 600, LiveEdge.parseIso("2026-10-19T21:37:10.018Z"))
        assertNull(LiveEdge.parseIso("yesterday"))
    }

    @Test fun theEdgeIsTheLastStampPlusItsLength() {
        val p = playlist("2026-10-19T21:37:10.618Z", "2026-10-19T21:37:12.618Z")
        assertEquals(t0 + 2000 + 2000, LiveEdge.edgeEpochMs(p))
    }

    @Test fun segmentsWithoutAStampFollowOnFromTheLastOne() {
        val p = playlist("2026-10-19T21:37:10.618Z") + "#EXTINF:2.000,prefetch\nhttp://127.0.0.1/p\n"
        assertEquals(t0 + 4000, LiveEdge.edgeEpochMs(p))
    }

    @Test fun ageIsMeasuredAgainstTheClockAndNeverNegative() {
        val p = playlist("2026-10-19T21:37:10.618Z")
        assertEquals(1500, LiveEdge.ageMs(p, t0 + 2000 + 1500))
        assertEquals(0, LiveEdge.ageMs(p, t0))
    }

    @Test fun noStampsMeansNoAnswer() {
        assertNull(LiveEdge.ageMs("#EXTM3U\n#EXTINF:2.0,live\nseg\n", 1))
        assertNull(LiveEdge.edgeEpochMs(""))
    }

    @Test fun secondsReadsToOneDecimal() {
        assertEquals("2.1 s", LiveEdge.seconds(2150))
        assertEquals("0.0 s", LiveEdge.seconds(40))
    }
}
