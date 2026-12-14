package com.puretv.twitch.core.vod

import com.puretv.twitch.core.model.MutedSegment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MutedStretchesTest {
    private fun seg(offset: Int, duration: Int) = MutedSegment(durationSeconds = duration, offsetSeconds = offset)

    @Test fun fractionsOfTheVideo() {
        val out = MutedStretches.onBar(listOf(seg(100, 100), seg(500, 100)), durationMs = 1_000_000)
        assertEquals(listOf(BarStretch(0.1f, 0.2f), BarStretch(0.5f, 0.6f)), out)
    }

    @Test fun overlappingAndUnsortedStretchesMerge() {
        val out = MutedStretches.onBar(listOf(seg(150, 100), seg(100, 100), seg(250, 50)), durationMs = 1_000_000)
        assertEquals(listOf(BarStretch(0.1f, 0.3f)), out)
    }

    @Test fun tinyStretchesStayVisibleAndEverythingIsClamped() {
        val out = MutedStretches.onBar(listOf(seg(18_000, 30), seg(35_990, 600)), durationMs = 36_000_000)
        assertEquals(2, out.size)
        assertTrue(out[0].end - out[0].start >= 0.004f - 1e-6f)
        assertEquals(1f, out[1].end)
    }

    @Test fun nothingWithoutALength() {
        assertEquals(emptyList(), MutedStretches.onBar(listOf(seg(1, 1)), durationMs = 0))
        assertEquals(emptyList(), MutedStretches.onBar(listOf(seg(1, 0)), durationMs = 1000))
    }

    @Test fun isMuted() {
        assertTrue(MutedStretches.isMuted(listOf(seg(10, 5)), 12_000))
        assertFalse(MutedStretches.isMuted(listOf(seg(10, 5)), 15_000))
    }
}
