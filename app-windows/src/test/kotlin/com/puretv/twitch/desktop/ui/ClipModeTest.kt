package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.link.OpenTarget
import com.puretv.twitch.core.link.OpenTargetResolver
import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.desktop.ui.screens.clipColumnsFor
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipModeTest {
    private val clip = ClipInfo(
        slug = "FunnySlug", title = "big play", broadcasterId = "9", broadcasterLogin = "forsen", broadcasterName = "Forsen",
        creatorName = "Clipper", gameName = "Chess", viewCount = 10, durationSeconds = 30.0, createdAt = "",
        thumbnailUrl = "https://t/1.jpg", vodId = "123", vodOffsetSeconds = 95,
    )

    @Test fun aClipLinkOpensTheVideoPlayerInClipMode() {
        val route = OpenTarget.Clip(clip).toRoute() as Route.Vod
        assertEquals(clip, route.launch.clip)
        assertEquals("forsen", route.launch.channelLogin)
        assertNull(route.launch.startMs, "a clip has no resume offer to skip")
        // The window a link is sent to opens the same screen.
        val dest = OpenTarget.Clip(clip).toWindowDestination()
        assertEquals(WindowDestination.Clip(clip), dest)
        assertEquals(route, dest!!.toStartScreen().route)
        assertTrue(dest.startsPlayer())
    }

    @Test fun clipsAndVideosNeverShareAPlayerKey() {
        val asClip = VodLaunch.forClip(clip.copy(slug = "123"))
        val asVideo = VodLaunch("123", "forsen", "", "")
        assertTrue(asClip.playerKey != asVideo.playerKey)
    }

    @Test fun watchFullVideoOpensTheBroadcastAtTheClip() {
        val full = clip.fullVideoLaunch()!!
        assertEquals("123", full.vodId)
        assertEquals(95_000L, full.startMs)
        assertNull(full.clip)
        assertNull(clip.copy(vodOffsetSeconds = null).fullVideoLaunch())
        assertNull(clip.copy(vodId = "").fullVideoLaunch())
    }

    @Test fun theBylineNamesChannelAndClipper() {
        assertEquals("Forsen  ·  clipped by Clipper", clipByline(clip))
        assertEquals("forsen", clipByline(clip.copy(broadcasterName = "", creatorName = "")))
    }

    @Test fun theEndIsAStillPositionNearTheDuration() {
        // libVLC: still "playing", but the clock has stopped at the end.
        assertTrue(ClipEnd.reached(29_600, 29_600, 30_000, isPlaying = true))
        // mpv holds the last frame paused.
        assertTrue(ClipEnd.reached(29_000, 29_900, 30_000, isPlaying = false))
        // Still running through the last second.
        assertFalse(ClipEnd.reached(29_200, 29_600, 30_000, isPlaying = true))
        // Paused mid-clip is not the end, and nothing ends before the length is known.
        assertFalse(ClipEnd.reached(10_000, 10_000, 30_000, isPlaying = false))
        assertFalse(ClipEnd.reached(0, 0, 0, isPlaying = false))
    }

    @Test fun failuresSayWhetherTheClipIsGone() {
        assertEquals(OpenTargetResolver.CLIP_GONE, ClipEnd.failureMessage(ClipGoneException()))
        assertEquals(OpenTargetResolver.CLIP_LOOKUP_FAILED, ClipEnd.failureMessage(RuntimeException("net")))
    }

    @Test fun theGridFitsAsManyCardsAsTheColumnHolds() {
        assertEquals(2, clipColumnsFor(300.dp))
        assertEquals(3, clipColumnsFor(800.dp))
        assertEquals(5, clipColumnsFor(3000.dp))
    }
}
