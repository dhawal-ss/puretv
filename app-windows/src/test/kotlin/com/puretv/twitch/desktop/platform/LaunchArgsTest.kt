package com.puretv.twitch.desktop.platform

import com.puretv.twitch.core.link.TwitchLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LaunchArgsTest {
    @Test
    fun `both spellings open the channel in lower case`() {
        assertEquals("forsen", LaunchArgs.channel(arrayOf("--channel", "Forsen")))
        assertEquals("forsen", LaunchArgs.channel(arrayOf("--background", "--channel=forsen")))
    }

    @Test
    fun `missing or invalid logins are ignored`() {
        assertNull(LaunchArgs.channel(arrayOf()))
        assertNull(LaunchArgs.channel(arrayOf("--channel")))
        assertNull(LaunchArgs.channel(arrayOf("--channel", "../etc/passwd")))
        assertNull(LaunchArgs.channel(arrayOf("--channel=a b")))
        assertNull(LaunchArgs.channel(arrayOf("--channel", "x".repeat(26))))
    }

    @Test
    fun `a second launch hands its channel to the running copy`() {
        assertEquals("channel:forsen", LaunchArgs.request(arrayOf("--channel", "Forsen")))
        assertEquals("show", LaunchArgs.request(arrayOf()))
        assertEquals("forsen", LaunchArgs.channelFromRequest("channel:forsen\n"))
        assertNull(LaunchArgs.channelFromRequest("show"))
        assertNull(LaunchArgs.channelFromRequest("channel:../x"))
        assertNull(LaunchArgs.channelFromRequest("forsen"))
    }

    @Test
    fun `links open their channel through the shared parser`() {
        assertEquals("forsen", LaunchArgs.channel(arrayOf("https://www.twitch.tv/Forsen")))
        assertEquals("forsen", LaunchArgs.channel(arrayOf("--channel", "https://m.twitch.tv/forsen")))
        assertEquals("forsen", LaunchArgs.channel(arrayOf("--background", "puretv://channel/forsen")))
        assertEquals("forsen", LaunchArgs.channel(arrayOf("https://www.twitch.tv/forsen/clip/SomeClip")))
        assertNull(LaunchArgs.channel(arrayOf("https://example.com/forsen")))
        assertNull(LaunchArgs.channel(arrayOf("https://www.twitch.tv/videos/123")))
        assertEquals("channel:forsen", LaunchArgs.request(arrayOf("twitch.tv/forsen")))
    }

    @Test
    fun `a video link is handed over as a link`() {
        val request = LaunchArgs.request(arrayOf("https://www.twitch.tv/videos/123?t=1m5s"))
        assertEquals("link:puretv://video/123?t=1m5s", request)
        assertEquals(TwitchLink.Video("123", 65), LaunchArgs.linkFromRequest(request))
        assertNull(LaunchArgs.channelFromRequest(request))
        assertNull(LaunchArgs.linkFromRequest("show"))
    }
}
