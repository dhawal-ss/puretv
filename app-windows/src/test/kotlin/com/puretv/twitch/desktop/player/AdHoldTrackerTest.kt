package com.puretv.twitch.desktop.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AdHoldTrackerTest {
    private var now = 1_000L
    private val tracker = AdHoldTracker { now }

    @Test
    fun aChannelNeverHeldHasNoActivity() {
        assertNull(tracker.lastActivityMs("somechannel"))
    }

    @Test
    fun anActiveHoldReadsAsNowAndAnEndedOneAsWhenItEnded() {
        tracker.started("SomeChannel")
        now = 5_000
        assertEquals(5_000, tracker.lastActivityMs("somechannel"))
        now = 9_000
        tracker.ended("somechannel")
        now = 12_000
        assertEquals(9_000, tracker.lastActivityMs("somechannel"))
    }

    @Test
    fun overlappingHoldsOfOneChannelLastUntilTheLastEnds() {
        tracker.started("a")
        tracker.started("a")
        now = 3_000
        tracker.ended("a")
        now = 4_000
        assertEquals(4_000, tracker.lastActivityMs("a"), "one hold is still on")
        tracker.ended("a")
        now = 6_000
        assertEquals(4_000, tracker.lastActivityMs("a"))
    }

    @Test
    fun anEndWithoutAStartChangesNothing() {
        tracker.ended("a")
        assertNull(tracker.lastActivityMs("a"))
    }

    @Test
    fun longQuietChannelsAreForgotten() {
        tracker.started("old")
        tracker.ended("old")
        now += 10 * 60_000L
        tracker.started("new")
        tracker.ended("new")
        assertNull(tracker.lastActivityMs("old"))
        assertEquals(now, tracker.lastActivityMs("new"))
    }
}
