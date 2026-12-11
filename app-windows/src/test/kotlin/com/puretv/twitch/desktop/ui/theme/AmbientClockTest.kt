package com.puretv.twitch.desktop.ui.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AmbientClockTest {
    @Test fun thePulseBreathesBetweenFullAndDim() {
        val half = PureTvMotion.LivePulseMs.toLong()
        assertEquals(1f, livePulseAlpha(0), 0.0001f)
        assertEquals(0.35f, livePulseAlpha(half), 0.0001f)
        assertEquals(1f, livePulseAlpha(2 * half), 0.0001f)
        // Symmetric about the dim point, as the reversing transition was.
        assertEquals(livePulseAlpha(half - 300), livePulseAlpha(half + 300), 0.0001f)
        for (t in 0L..(4 * half) step 50) assertTrue(livePulseAlpha(t) in 0.35f..1f)
    }

    @Test fun aSweepingShimmerNeedsEveryFramePulsesDoNot() {
        assertEquals(AmbientClock.Mode.Off, AmbientClock.ambientMode(0, 0))
        assertEquals(AmbientClock.Mode.Slow, AmbientClock.ambientMode(3, 0))
        assertEquals(AmbientClock.Mode.Smooth, AmbientClock.ambientMode(3, 1))
        assertEquals(AmbientClock.Mode.Smooth, AmbientClock.ambientMode(0, 32))
    }
}
