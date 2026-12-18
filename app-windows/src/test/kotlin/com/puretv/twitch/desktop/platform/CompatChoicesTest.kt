package com.puretv.twitch.desktop.platform

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompatChoicesTest {
    @AfterTest fun clean() { System.clearProperty("skiko.renderApi") }

    @Test fun unknownOrMissingMeansAutomatic() {
        assertEquals(RenderChoice.AUTO, RenderChoice.parse(null))
        assertEquals(RenderChoice.AUTO, RenderChoice.parse("vulkan"))
        assertEquals(VideoOutputChoice.AUTO, VideoOutputChoice.parse("nonsense"))
        for (c in RenderChoice.entries) assertEquals(c, RenderChoice.parse(c.key))
        for (c in VideoOutputChoice.entries) assertEquals(c, VideoOutputChoice.parse(c.key))
    }

    @Test fun automaticLeavesSkiaAlone() {
        assertNull(RenderChoice.applyAtStart(RenderChoice.AUTO, env = emptyMap()))
        assertNull(System.getProperty("skiko.renderApi"))
    }

    @Test fun aChoiceIsPassedToSkia() {
        assertEquals("OPENGL", RenderChoice.applyAtStart(RenderChoice.OPENGL, env = emptyMap()))
        assertEquals("OPENGL", System.getProperty("skiko.renderApi"))
    }

    @Test fun aValueSetFromOutsideWins() {
        System.setProperty("skiko.renderApi", "SOFTWARE")
        assertEquals("SOFTWARE", RenderChoice.applyAtStart(RenderChoice.OPENGL, env = emptyMap()))
        assertEquals("SOFTWARE", System.getProperty("skiko.renderApi"))
        System.clearProperty("skiko.renderApi")
        assertEquals("DIRECT3D", RenderChoice.applyAtStart(RenderChoice.OPENGL, env = mapOf("SKIKO_RENDER_API" to "DIRECT3D")))
        assertNull(System.getProperty("skiko.renderApi"), "the environment value is Skia's own to read")
    }

    @Test fun compatibleVideoOutputAsksVlcForDirect3d9OnWindows() {
        assertEquals(listOf("--vout=direct3d9"), VideoOutputChoice.COMPATIBLE.vlcArgs(rtxInUse = false, os = HostOs.WINDOWS))
        assertTrue(VideoOutputChoice.AUTO.vlcArgs(rtxInUse = false, os = HostOs.WINDOWS).isEmpty())
    }

    @Test fun rtxVideoKeepsDirect3d11() {
        assertTrue(VideoOutputChoice.COMPATIBLE.vlcArgs(rtxInUse = true, os = HostOs.WINDOWS).isEmpty())
    }

    @Test fun otherSystemsAreLeftAlone() {
        assertTrue(VideoOutputChoice.COMPATIBLE.vlcArgs(rtxInUse = false, os = HostOs.LINUX).isEmpty())
        assertTrue(VideoOutputChoice.COMPATIBLE.mpvOptions(os = HostOs.MACOS).isEmpty())
    }

    @Test fun compatibleVideoOutputTurnsMpvFlipOff() {
        assertEquals(listOf("d3d11-flip" to "no"), VideoOutputChoice.COMPATIBLE.mpvOptions(os = HostOs.WINDOWS))
    }
}
