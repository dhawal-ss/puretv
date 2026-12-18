package com.puretv.twitch.desktop.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.puretv.twitch.desktop.platform.OverlayHooks.Overlay

class OverlayHooksTest {
    @Test fun theNvidiaCaptureHookIsRecognisedFromAFullPath() {
        val modules = listOf(
            """C:\Windows\system32\nvspcap64.dll""",
            """C:\Windows\SYSTEM32\Dxgi.dll""",
            """C:\Users\x\.skiko\abc\skiko-windows-x64.dll""",
        )
        assertEquals(listOf(Overlay.NVIDIA), OverlayHooks.classify(modules))
    }

    @Test fun severalOverlaysComeBackInAFixedOrder() {
        val modules = listOf("RTSSHooks64.dll", "GameOverlayRenderer64.dll", "DiscordHook64.dll", "nvspcap64.dll")
        assertEquals(listOf(Overlay.NVIDIA, Overlay.DISCORD, Overlay.STEAM, Overlay.RTSS), OverlayHooks.classify(modules))
    }

    @Test fun plainGraphicsLibrariesAreNotOverlays() {
        val modules = listOf("d3d11.dll", "dxgi.dll", "nvwgf2umx.dll", "opengl32.dll", "libvlc.dll", "dcomp.dll")
        assertTrue(OverlayHooks.classify(modules).isEmpty())
    }

    @Test fun matchingIgnoresCaseAndSlashStyle() {
        assertEquals(listOf(Overlay.OBS), OverlayHooks.classify(listOf("C:/Program Files/obs-studio/data/GRAPHICS-HOOK64.DLL")))
    }

    @Test fun theDescriptionIsReadable() {
        assertEquals("none", OverlayHooks.describe(emptyList()))
        assertEquals("NVIDIA overlay, Steam overlay", OverlayHooks.describe(listOf(Overlay.NVIDIA, Overlay.STEAM)))
    }

    @Test fun readingTheRealModuleListWorksOnThisMachine() {
        // On Windows a process always holds at least kernel32; elsewhere the list is simply empty.
        if (HostOs.current == HostOs.WINDOWS) {
            assertTrue(OverlayHooks.processModuleNames().any { it.lowercase().endsWith("kernel32.dll") })
        }
    }
}
