package com.puretv.twitch.desktop.player

import com.puretv.twitch.core.model.StreamQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocalStreamProxyLeaveTest {
    @Test
    fun readsTheChannelOfAStreamUrlItHandedOut() {
        assertEquals("xqc", LocalStreamProxy.channelOfStreamUrl(LocalStreamProxy.streamUrl("xqc")))
        assertEquals("eslcs", LocalStreamProxy.channelOfStreamUrl(LocalStreamProxy.streamUrl("eslcs", StreamQuality.P1080P60)))
    }

    @Test
    fun ignoresAnyOtherUrl() {
        assertNull(LocalStreamProxy.channelOfStreamUrl(null))
        assertNull(LocalStreamProxy.channelOfStreamUrl("https://usher.ttvnw.net/vod/123.m3u8"))
        assertNull(LocalStreamProxy.channelOfStreamUrl("http://127.0.0.1:7979/variant?url=x&channel=xqc"))
    }

    @Test
    fun aPlayerTagIsAddedOnceAndReadBack() {
        val url = LocalStreamProxy.forPlayer(LocalStreamProxy.streamUrl("xqc"), 3)
        assertEquals("3", LocalStreamProxy.playerOfUrl(url))
        assertEquals("xqc", LocalStreamProxy.channelOfStreamUrl(url))
        // Re-tagged by another player (a stream moving windows), it carries only the new tag.
        val moved = LocalStreamProxy.forPlayer(url, 7)
        assertEquals("7", LocalStreamProxy.playerOfUrl(moved))
        assertEquals(1, Regex("&p=").findAll(moved).count())
        // Anything the proxy did not hand out is left alone.
        assertEquals("https://usher.ttvnw.net/vod/1.m3u8", LocalStreamProxy.forPlayer("https://usher.ttvnw.net/vod/1.m3u8", 3))
        assertNull(LocalStreamProxy.playerOfUrl(LocalStreamProxy.streamUrl("xqc")))
    }

    @Test
    fun onlyThePrefetchLinesOfAPlaylistAreTagged() {
        val prefetch = "http://127.0.0.1:${LocalStreamProxy.PORT}/prefetch?url=a&variant=b"
        val playlist = "#EXTM3U\n#EXTINF:2.000,live\nhttps://edge.ttvnw.net/seg1.ts\n#EXTINF:2.000,live\n$prefetch\n"
        val tagged = LocalStreamProxy.tagPrefetches(playlist, "4")
        assertEquals(playlist.replace(prefetch, "$prefetch&p=4"), tagged)
        assertEquals("4", LocalStreamProxy.playerOfUrl("$prefetch&p=4"))
        assertEquals(playlist, LocalStreamProxy.tagPrefetches(playlist, null))
    }

    @Test
    fun leavingWithoutARunningProxyOrAUrlDoesNothing() {
        LocalStreamProxy.playerLeaving(null)
        LocalStreamProxy.playerLeaving("https://example.com/whatever")
    }
}
