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
    fun leavingWithoutARunningProxyOrAUrlDoesNothing() {
        LocalStreamProxy.playerLeaving(null)
        LocalStreamProxy.playerLeaving("https://example.com/whatever")
    }
}
