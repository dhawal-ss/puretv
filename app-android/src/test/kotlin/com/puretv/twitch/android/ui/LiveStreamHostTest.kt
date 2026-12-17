package com.puretv.twitch.android.ui

import com.puretv.twitch.android.ui.components.MinimiseSwipe
import com.puretv.twitch.core.playback.SurfaceOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The phone's live stream host carrying out the shared LiveDock rules on sessions. */
class LiveStreamHostTest {
    private class Session(val login: String) {
        var ended = false
        var playable = true
    }

    private var enabled = true
    private val started = mutableListOf<Session>()

    private val host = LiveStreamHost(
        ops = LiveSessionOps(
            start = { login -> Session(login).also { started += it } },
            end = { it.ended = true },
            playable = { it.playable },
        ),
        enabled = { enabled },
    )

    @Test fun backToHomeDocksAndTappingTheBarTakesTheSameSessionBack() {
        val a = host.acquire("a")
        host.shown(a)
        host.routeChanged(Routes.HOME)
        assertSame(a, host.docked)
        assertEquals(SurfaceOwner.MINI_CARD, host.owner)
        assertFalse(a.ended)

        assertEquals("a", host.expandTarget())
        val again = host.acquire("a")
        host.shown(again)
        assertSame(a, again)
        assertNull(host.docked)
        assertEquals(1, started.size)
    }

    @Test fun anotherStreamReplacesTheDockedOneOnceItsScreenIsUp() {
        val a = host.acquire("a")
        host.routeChanged(Routes.HOME)
        val b = host.acquire("b")
        // Not in composition: the old one ends when the new screen is up.
        assertFalse(a.ended)
        host.shown(b)
        assertTrue(a.ended)
        assertFalse(b.ended)
    }

    @Test fun anEndedSessionSaysSoAndIsNeverGivenAViewModelAgain() {
        // What keeps a stream screen or mini bar that is still fading out from asking the
        // emptied store for a new view model (see sessionViewModel).
        val session = StreamSession("forsen")
        assertFalse(session.ended)
        session.end()
        assertTrue(session.ended)
        assertNull(session.viewModel)
        assertNull(session.endedViewModel)
        session.end() // ending twice is harmless
        assertTrue(session.ended)
    }

    @Test fun closeEndsTheStream() {
        val a = host.acquire("a")
        host.routeChanged(Routes.CHANNEL)
        host.close()
        assertTrue(a.ended)
        assertNull(host.docked)
    }

    @Test fun withTheSettingOffLeavingEndsTheStreamAsBefore() {
        enabled = false
        val a = host.acquire("a")
        host.routeChanged(Routes.HOME)
        assertTrue(a.ended)
        assertNull(host.docked)
    }

    @Test fun aPastBroadcastOrClipEndsTheLiveStream() {
        val a = host.acquire("a")
        host.routeChanged(Routes.VOD)
        assertTrue(a.ended)

        val b = host.acquire("b")
        host.routeChanged(Routes.HOME)
        host.routeChanged(Routes.CLIP)
        assertTrue(b.ended)
        assertNull(host.docked)
    }

    @Test fun aStreamThatFailedIsNotDocked() {
        val a = host.acquire("a")
        a.playable = false
        host.routeChanged(Routes.HOME)
        assertTrue(a.ended)
    }

    @Test fun movingBetweenPagesKeepsTheMiniPlayer() {
        val a = host.acquire("a")
        host.routeChanged(Routes.HOME)
        host.routeChanged(Routes.BROWSE)
        host.routeChanged(Routes.CHANNEL)
        assertSame(a, host.docked)
        assertFalse(a.ended)
    }

    @Test fun turningTheSettingOffClosesTheMiniPlayer() {
        val a = host.acquire("a")
        host.routeChanged(Routes.HOME)
        host.settingChanged(false)
        assertTrue(a.ended)
    }

    @Test fun signingOutEndsEverything() {
        val a = host.acquire("a")
        host.routeChanged(Routes.HOME)
        host.endAll()
        assertTrue(a.ended)
        assertNull(host.docked)
        assertEquals(SurfaceOwner.NONE, host.owner)
    }

    @Test fun onlyAClearlyDownwardDragMinimises() {
        val slop = 8f
        assertTrue(MinimiseSwipe.claims(dx = 2f, dy = 20f, slop = slop))
        assertFalse(MinimiseSwipe.claims(dx = 0f, dy = 5f, slop = slop), "within the slop")
        assertFalse(MinimiseSwipe.claims(dx = 30f, dy = 20f, slop = slop), "more sideways than down")
        assertTrue(MinimiseSwipe.rejects(dx = 0f, dy = -20f, slop = slop), "upward")
        assertTrue(MinimiseSwipe.rejects(dx = 30f, dy = 10f, slop = slop), "sideways")
        assertFalse(MinimiseSwipe.rejects(dx = 2f, dy = 4f, slop = slop), "still deciding")
    }
}
