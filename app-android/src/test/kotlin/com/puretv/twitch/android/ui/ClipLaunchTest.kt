package com.puretv.twitch.android.ui

import com.puretv.twitch.core.model.ClipInfo
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class ClipLaunchTest {
    private val clip = ClipInfo(
        slug = "FunnySlug", title = "big play", broadcasterId = "9", broadcasterLogin = "forsen", broadcasterName = "Forsen",
        creatorName = "Clipper", gameName = "Chess", viewCount = 10, durationSeconds = 30.0, createdAt = "",
        thumbnailUrl = "https://t/1.jpg", vodId = "123", vodOffsetSeconds = 95,
    )

    @Test fun aClipOpensTheVideoPlayerInClipMode() {
        val launch = VodLaunch.forClip(clip)
        assertTrue(launch.isClip)
        assertEquals("FunnySlug", launch.clipSlug)
        assertEquals("forsen", launch.channelLogin)
        // No start offer to skip and no video id to save progress under.
        assertNull(launch.startAtMs)
        assertEquals("", launch.vodId)
        assertFalse(VodLaunch("1", "a", "", "").isClip)
    }

    @Test fun watchFullVideoOpensTheBroadcastAtTheClip() {
        val full = clip.fullVideoLaunch()!!
        assertEquals("123", full.vodId)
        assertEquals(95_000L, full.startAtMs)
        assertFalse(full.isClip)
        assertNull(clip.copy(vodOffsetSeconds = null).fullVideoLaunch())
        assertNull(clip.copy(vodId = "").fullVideoLaunch())
    }
}
