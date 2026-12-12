package com.puretv.twitch.desktop.platform

import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettleTrackerTest {
    private val full = Rectangle(0, 0, 1920, 1080)
    private val small = Rectangle(100, 100, 1280, 720)

    @Test fun settlesOnceTheWindowHoldsStillPastTheMinimum() {
        val t = SettleTracker(minMs = 120, maxMs = 1_500, stableTicks = 2)
        t.start(0, small)
        assertFalse(t.look(40, full, reached = true))
        assertFalse(t.look(80, full, reached = true))
        // Still for two looks, but not yet past the minimum.
        assertFalse(t.look(110, full, reached = true))
        assertTrue(t.look(130, full, reached = true))
    }

    @Test fun keepsWaitingWhileTheWindowStillMoves() {
        val t = SettleTracker(minMs = 0, maxMs = 1_500, stableTicks = 2)
        t.start(0, small)
        assertFalse(t.look(40, Rectangle(0, 0, 1500, 900), reached = true))
        assertFalse(t.look(80, Rectangle(0, 0, 1700, 1000), reached = true))
        assertFalse(t.look(120, full, reached = true))
        assertFalse(t.look(160, full, reached = true))
        assertTrue(t.look(200, full, reached = true))
    }

    @Test fun waitsForTheOsToReportWhatWasAskedFor() {
        val t = SettleTracker(minMs = 0, maxMs = 2_500, stableTicks = 1)
        t.start(0, small)
        assertFalse(t.look(400, small, reached = false))
        assertFalse(t.look(800, small, reached = false))
        assertTrue(t.look(900, small, reached = true))
    }

    @Test fun neverHoldsEverythingUpPastTheMaximum() {
        val t = SettleTracker(minMs = 120, maxMs = 1_500, stableTicks = 2)
        t.start(0, small)
        assertFalse(t.look(1_000, full, reached = false))
        assertTrue(t.look(1_500, Rectangle(1, 1, 2, 2), reached = false))
    }
}
