package com.puretv.twitch.desktop.ui

import com.puretv.twitch.desktop.platform.HostOs
import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppShortcutsTest {
    private fun key(code: Int, shortcut: Boolean = false, alt: Boolean = false, shift: Boolean = false, os: HostOs = HostOs.WINDOWS) =
        appShortcutFor(code, shortcut, alt, shift, os)

    @Test fun backAndForwardAreAltArrowsOnWindowsAndLinux() {
        assertEquals(AppShortcut.Back, key(KeyEvent.VK_LEFT, alt = true))
        assertEquals(AppShortcut.Forward, key(KeyEvent.VK_RIGHT, alt = true, os = HostOs.LINUX))
        // Plain arrows (the player's seek, a caret in a text field) are not ours.
        assertNull(key(KeyEvent.VK_LEFT))
        assertNull(key(KeyEvent.VK_LEFT, alt = true, shortcut = true))
    }

    @Test fun onMacOptionArrowStaysTheWordJump() {
        assertNull(key(KeyEvent.VK_LEFT, alt = true, os = HostOs.MACOS))
        assertEquals(AppShortcut.Back, key(KeyEvent.VK_OPEN_BRACKET, shortcut = true, os = HostOs.MACOS))
        assertEquals(AppShortcut.Forward, key(KeyEvent.VK_CLOSE_BRACKET, shortcut = true, os = HostOs.MACOS))
        assertNull(key(KeyEvent.VK_OPEN_BRACKET, shortcut = true))
    }

    @Test fun searchSettingsAndNewWindow() {
        assertEquals(AppShortcut.Search, key(KeyEvent.VK_K, shortcut = true))
        assertEquals(AppShortcut.Search, key(KeyEvent.VK_F, shortcut = true))
        assertEquals(AppShortcut.Settings, key(KeyEvent.VK_COMMA, shortcut = true))
        assertEquals(AppShortcut.NewWindow, key(KeyEvent.VK_N, shortcut = true))
        // Plain F is the player's fullscreen; Shift or Alt variants are left alone.
        assertNull(key(KeyEvent.VK_F))
        assertNull(key(KeyEvent.VK_N, shortcut = true, shift = true))
        assertNull(key(KeyEvent.VK_K, shortcut = true, alt = true))
        assertNull(key(KeyEvent.VK_F5))
    }

    @Test fun theMouseSideButtonsGoBackAndForward() {
        assertEquals(AppShortcut.Back, appShortcutForMouseButton(4))
        assertEquals(AppShortcut.Forward, appShortcutForMouseButton(5))
        assertNull(appShortcutForMouseButton(1))
    }
}
