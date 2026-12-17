package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.playback.LeftFor
import com.puretv.twitch.core.playback.SurfaceOwner
import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MiniPlayerKeysTest {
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

/** The host carrying out the shared LiveDock steps on sessions: which one is kept, ended or docked. */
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
