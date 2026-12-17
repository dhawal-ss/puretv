package com.puretv.twitch.core.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveDockTest {
    private val none = LiveDockState()
    private val watching = LiveDockState("a", SurfaceOwner.STREAM_SCREEN)
    private val docked = LiveDockState("a", SurfaceOwner.MINI_CARD)

    @Test fun openingAStreamStartsASessionOnTheStreamScreen() {
        val step = LiveDock.showStream(none, "a")
        assertEquals(watching, step.state)
        assertEquals("a", step.start)
        assertNull(step.end)
    }

    @Test fun leavingToBrowseDocksTheStream() {
        val step = LiveDock.leaveStream(watching, "a", LeftFor.BROWSING, enabled = true, playable = true)
        assertEquals(docked, step.state)
        assertNull(step.start)
        assertNull(step.end)
        assertEquals(SurfaceOwner.MINI_CARD, step.state.owner)
    }

    @Test fun expandingTakesTheSameSessionBackWithoutARestart() {
        assertEquals("a", LiveDock.expandTarget(docked))
        // Case does not make it another channel.
        val step = LiveDock.showStream(docked, "A")
        assertEquals(SurfaceOwner.STREAM_SCREEN, step.state.owner)
        assertNull(step.start)
        assertNull(step.end)
    }

    @Test fun openingAnotherStreamReplacesTheDockedOne() {
        val step = LiveDock.showStream(docked, "b")
        assertEquals(LiveDockState("b", SurfaceOwner.STREAM_SCREEN), step.state)
        assertEquals("b", step.start)
        assertEquals("a", step.end)
    }

    @Test fun flippingReplacesTheStreamOnScreen() {
        val step = LiveDock.showStream(watching, "b")
        assertEquals("b", step.start)
        assertEquals("a", step.end)
    }

    @Test fun closingTheMiniPlayerEndsTheStream() {
        val step = LiveDock.close(docked)
        assertEquals(none, step.state)
        assertEquals("a", step.end)
        // Nothing docked: close changes nothing.
        assertEquals(LiveDockStep(watching), LiveDock.close(watching))
    }

    @Test fun withTheSettingOffLeavingEndsTheStreamAsBefore() {
        val step = LiveDock.leaveStream(watching, "a", LeftFor.BROWSING, enabled = false, playable = true)
        assertEquals(none, step.state)
        assertEquals("a", step.end)
    }

    @Test fun anotherPlayerOrAStopEndsTheStream() {
        for (why in listOf(LeftFor.ANOTHER_PLAYER, LeftFor.STOP)) {
            val step = LiveDock.leaveStream(watching, "a", why, enabled = true, playable = true)
            assertEquals(none, step.state, "$why")
            assertEquals("a", step.end, "$why")
        }
    }

    @Test fun aStreamWithNothingPlayingIsNotDocked() {
        val step = LiveDock.leaveStream(watching, "a", LeftFor.BROWSING, enabled = true, playable = false)
        assertEquals(none, step.state)
        assertEquals("a", step.end)
    }

    @Test fun aReplacedScreenLeavingChangesNothing() {
        val now = LiveDockState("b", SurfaceOwner.STREAM_SCREEN)
        assertEquals(LiveDockStep(now), LiveDock.leaveStream(now, "a", LeftFor.BROWSING, enabled = true, playable = true))
        // Already docked: a second leave does not end it.
        assertEquals(LiveDockStep(docked), LiveDock.leaveStream(docked, "a", LeftFor.STOP, enabled = true, playable = true))
    }

    @Test fun anotherPlayerClosesTheMiniPlayer() {
        assertEquals("a", LiveDock.anotherPlayerOpened(docked).end)
        assertNull(LiveDock.anotherPlayerOpened(watching).end)
    }

    @Test fun turningTheSettingOffClosesTheMiniPlayerOnly() {
        assertEquals("a", LiveDock.settingChanged(docked, enabled = false).end)
        assertEquals(LiveDockStep(watching), LiveDock.settingChanged(watching, enabled = false))
        assertEquals(LiveDockStep(docked), LiveDock.settingChanged(docked, enabled = true))
    }

    @Test fun nothingToExpandUnlessDocked() {
        assertNull(LiveDock.expandTarget(none))
        assertNull(LiveDock.expandTarget(watching))
    }
}
