package com.puretv.twitch.desktop.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransitionGateTest {
    private val gate = TransitionGate<PlayerMode>(minIntervalMs = 300, movesWindow = ::movesWindow)
    private val apply = TransitionGate.Decision.Apply
    private val queued = TransitionGate.Decision.Queued
    private val ignored = TransitionGate.Decision.Ignored

    @Test fun askingForWhatIsShownDoesNothing() {
        assertEquals(ignored, gate.request(PlayerMode.DEFAULT, PlayerMode.DEFAULT, 0))
        assertFalse(gate.inFlight)
    }

    @Test fun fullscreenRunsOneChangeAtATime() {
        assertEquals(apply, gate.request(PlayerMode.FULLSCREEN, PlayerMode.DEFAULT, 0))
        assertTrue(gate.inFlight)
        // F pressed again while the window is still on its way: kept, not applied.
        assertEquals(queued, gate.request(PlayerMode.DEFAULT, PlayerMode.FULLSCREEN, 50))
        assertEquals(PlayerMode.DEFAULT, gate.settled(PlayerMode.FULLSCREEN))
        assertFalse(gate.inFlight)
    }

    @Test fun aBurstOfTogglesEndsOnTheLastRequestWithoutReplayingEachStep() {
        gate.request(PlayerMode.FULLSCREEN, PlayerMode.DEFAULT, 0)
        // Held F: off, on, off, on while entering.
        gate.request(PlayerMode.DEFAULT, PlayerMode.FULLSCREEN, 10)
        gate.request(PlayerMode.FULLSCREEN, PlayerMode.FULLSCREEN, 20)
        gate.request(PlayerMode.DEFAULT, PlayerMode.FULLSCREEN, 30)
        gate.request(PlayerMode.FULLSCREEN, PlayerMode.FULLSCREEN, 40)
        // The last word is where it already went: nothing more to do.
        assertNull(gate.settled(PlayerMode.FULLSCREEN))
        assertNull(gate.pending)
    }

    @Test fun theNextChangeWaitsForTheMinimumInterval() {
        gate.request(PlayerMode.FULLSCREEN, PlayerMode.DEFAULT, 1_000)
        gate.settled(PlayerMode.FULLSCREEN)
        val d = gate.request(PlayerMode.DEFAULT, PlayerMode.FULLSCREEN, 1_120)
        assertEquals(TransitionGate.Decision.Deferred(180), d)
        assertEquals(PlayerMode.DEFAULT, gate.pending)
        assertEquals(PlayerMode.DEFAULT, gate.takeDue())
        assertEquals(apply, gate.request(PlayerMode.DEFAULT, PlayerMode.FULLSCREEN, 1_300))
    }

    @Test fun aDeferredRequestIsDroppedWhenTheViewerChangesTheirMind() {
        gate.request(PlayerMode.FULLSCREEN, PlayerMode.DEFAULT, 0)
        gate.settled(PlayerMode.FULLSCREEN)
        gate.request(PlayerMode.DEFAULT, PlayerMode.FULLSCREEN, 100)
        assertEquals(ignored, gate.request(PlayerMode.FULLSCREEN, PlayerMode.FULLSCREEN, 150))
        assertNull(gate.takeDue())
    }

    @Test fun theaterLeavesTheWindowAloneAndIsNeverHeldBack() {
        assertEquals(apply, gate.request(PlayerMode.THEATER, PlayerMode.DEFAULT, 0))
        assertFalse(gate.inFlight)
        assertEquals(apply, gate.request(PlayerMode.DEFAULT, PlayerMode.THEATER, 10))
    }

    @Test fun onlyFullscreenAndMiniMoveTheWindow() {
        assertTrue(movesWindow(PlayerMode.DEFAULT, PlayerMode.FULLSCREEN))
        assertTrue(movesWindow(PlayerMode.FULLSCREEN, PlayerMode.THEATER))
        assertTrue(movesWindow(PlayerMode.FULLSCREEN, PlayerMode.MINI))
        assertTrue(movesWindow(PlayerMode.MINI, PlayerMode.DEFAULT))
        assertFalse(movesWindow(PlayerMode.DEFAULT, PlayerMode.THEATER))
        assertFalse(movesWindow(PlayerMode.FULLSCREEN, PlayerMode.FULLSCREEN))
    }

    @Test fun resetForgetsAChangeInProgress() {
        gate.request(PlayerMode.FULLSCREEN, PlayerMode.DEFAULT, 0)
        gate.request(PlayerMode.DEFAULT, PlayerMode.FULLSCREEN, 10)
        gate.reset()
        assertFalse(gate.inFlight)
        assertNull(gate.pending)
    }

    @Test fun worksForAPlainOnOffToo() {
        val popout = TransitionGate<Boolean>(300) { a, b -> a != b }
        assertEquals(apply, popout.request(true, false, 0))
        assertEquals(queued, popout.request(false, true, 10))
        assertEquals(false, popout.settled(true))
    }
}
