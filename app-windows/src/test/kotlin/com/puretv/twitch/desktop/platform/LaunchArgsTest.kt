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
        // A bare link is handed over as a link, so the running copy can check whether the channel is live.
        assertEquals("link:puretv://channel/forsen", LaunchArgs.request(arrayOf("twitch.tv/forsen")))
    }

    @Test
    fun `a video link is handed over as a link`() {
        val request = LaunchArgs.request(arrayOf("https://www.twitch.tv/videos/123?t=1m5s"))
        assertEquals("link:puretv://video/123?t=1m5s", request)
        assertEquals(TwitchLink.Video("123", 65), LaunchArgs.linkFromRequest(request))
        assertNull(LaunchArgs.channelFromRequest(request))
        assertNull(LaunchArgs.linkFromRequest("show"))
    }

    @Test
    fun `a launch opens --channel as a stream and a bare link through a lookup`() {
        assertEquals(LaunchOpen.Stream("forsen"), LaunchArgs.open(arrayOf("--channel", "Forsen")))
        // --channel wins over a link elsewhere on the line.
        assertEquals(LaunchOpen.Stream("forsen"), LaunchArgs.open(arrayOf("--channel=forsen", "twitch.tv/videos/1")))
        assertEquals(LaunchOpen.Link(TwitchLink.Channel("forsen")), LaunchArgs.open(arrayOf("https://twitch.tv/Forsen")))
        assertEquals(LaunchOpen.Link(TwitchLink.Video("9", 90)), LaunchArgs.open(arrayOf("--background", "puretv://video/9?t=90")))
        assertNull(LaunchArgs.open(arrayOf("--background")))
    }

    @Test
    fun `only twitch and puretv links are ever acted on`() {
        assertNull(LaunchArgs.open(arrayOf("https://example.com/videos/1")))
        assertNull(LaunchArgs.open(arrayOf("file:///C:/Windows/System32/calc.exe")))
        assertNull(LaunchArgs.open(arrayOf("javascript:alert(1)")))
        assertEquals("show", LaunchArgs.request(arrayOf("https://evil.example/twitch.tv/forsen")))
        // A request file edited by something else is parsed again, not trusted.
        assertNull(LaunchArgs.linkFromRequest("link:https://example.com/forsen"))
        assertNull(LaunchArgs.linkFromRequest("link:puretv://channel/../../etc"))
    }

    @Test
    fun `a clip link is handed over as a clip, from either host`() {
        assertEquals("link:puretv://clip/SomeClip", LaunchArgs.request(arrayOf("https://www.twitch.tv/forsen/clip/SomeClip")))
        assertEquals("link:puretv://clip/SomeClip", LaunchArgs.request(arrayOf("https://clips.twitch.tv/SomeClip")))
        // The running copy reads it back as the same clip.
        assertEquals(TwitchLink.Clip("SomeClip", null), LaunchArgs.linkFromRequest("link:puretv://clip/SomeClip"))
    }
}
