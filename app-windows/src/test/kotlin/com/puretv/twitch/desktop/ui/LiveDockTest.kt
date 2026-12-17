package com.puretv.twitch.desktop.ui

import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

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

    @Test fun spaceTogglesOnlyWhenNothingElseWantsIt() {
        fun toggles(
            key: Int = KeyEvent.VK_SPACE,
            modifiers: Boolean = false,
            repeat: Boolean = false,
            typing: Boolean = false,
            keys: Boolean = true,
        ) = MiniPlayerKeys.togglesPlay(key, modifiers, repeat, typing, keys)
        assertTrue(toggles())
        assertFalse(toggles(typing = true), "a space typed in a text field")
        assertFalse(toggles(repeat = true), "a held Space toggles once")
        assertFalse(toggles(modifiers = true))
        assertFalse(toggles(keys = false), "another window has the keyboard")
        assertFalse(toggles(key = KeyEvent.VK_ESCAPE), "Esc leaves the mini player alone")
    }
}

/** The host carrying out [LiveDock]'s steps on sessions: which one is kept, ended or docked. */
class LivePlayerHostTest {
    private class Session(val login: String) {
        var ended = false
        var playable = true
    }

    private var leftFor = LeftFor.BROWSING
    private var enabled = true
    private val started = mutableListOf<Session>()
    private val order = mutableListOf<String>()

    private val host = LivePlayerHost(
        ops = LiveSessionOps(
            start = { login -> Session(login).also { started += it; order += "start $login" } },
            end = { it.ended = true; order += "end ${it.login}" },
            playable = { it.playable },
        ),
        newSurface = { error("no surface in these tests") },
        leftFor = { leftFor },
        enabled = { enabled },
    )

    @Test fun leavingDocksAndExpandingReusesTheSameSession() {
        val a = host.acquire("a")
        host.shown(a)
        assertNull(host.docked)

        host.screenLeft(a)
        assertSame(a, host.docked)
        assertFalse(a.ended)
        assertEquals(SurfaceOwner.MINI_CARD, host.owner)

        assertEquals("a", host.expandTarget())
        val again = host.acquire("a")
        assertSame(a, again, "the same stream, not a reload")
        host.shown(again)
        assertNull(host.docked)
        assertEquals(1, started.size)
    }

    @Test fun aNewStreamStartsBeforeTheOldOneEnds() {
        val a = host.acquire("a")
        host.screenLeft(a)
        val b = host.acquire("b")
        assertTrue(a.ended)
        assertFalse(b.ended)
        // The new one takes the player first, so the old one's stop cannot reach it.
        assertEquals(listOf("start a", "start b", "end a"), order)
    }

    @Test fun closeEndsTheDockedSession() {
        val a = host.acquire("a")
        host.screenLeft(a)
        host.close()
        assertTrue(a.ended)
        assertNull(host.docked)
        assertEquals(SurfaceOwner.NONE, host.owner)
    }

    @Test fun withTheSettingOffLeavingEndsTheSession() {
        enabled = false
        val a = host.acquire("a")
        host.screenLeft(a)
        assertTrue(a.ended)
        assertNull(host.docked)
    }

    @Test fun anExplicitStopNeverDocks() {
        val a = host.acquire("a")
        host.stopOnLeave()
        host.screenLeft(a)
        assertTrue(a.ended)
        // Used up: the next stream docks again.
        val b = host.acquire("b")
        host.screenLeft(b)
        assertSame(b, host.docked)
    }

    @Test fun goingToAnotherPlayerEndsTheSession() {
        leftFor = LeftFor.ANOTHER_PLAYER
        val a = host.acquire("a")
        host.screenLeft(a)
        assertTrue(a.ended)
    }

    @Test fun anotherPlayerOpeningClosesTheMiniPlayer() {
        val a = host.acquire("a")
        host.screenLeft(a)
        host.anotherPlayerOpened()
        assertTrue(a.ended)
        assertNull(host.docked)
    }

    @Test fun aStaleScreenLeavingDoesNotTouchTheNewSession() {
        val a = host.acquire("a")
        val b = host.acquire("b") // a flip
        host.screenLeft(a)
        assertFalse(b.ended)
        assertNull(host.docked)
        assertEquals(SurfaceOwner.STREAM_SCREEN, host.owner)
    }

    @Test fun turningTheSettingOffClosesTheMiniPlayer() {
        val a = host.acquire("a")
        host.screenLeft(a)
        host.settingChanged(false)
        assertTrue(a.ended)
    }

    @Test fun closingTheWindowEndsEverything() {
        val a = host.acquire("a")
        host.screenLeft(a)
        host.dispose()
        assertTrue(a.ended)
        assertNull(host.docked)
    }
}
