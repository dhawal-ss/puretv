package com.puretv.twitch.desktop.ui

import com.puretv.twitch.desktop.platform.HostOs
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent

/** The window-wide shortcuts (the player screens keep their own; see PlayerShortcuts). */
internal enum class AppShortcut { NewWindow, Back, Forward, Search, Settings }

/**
 * Which window shortcut a key press is, if any. [shortcut] is the platform's shortcut
 * modifier (Ctrl, or Cmd on macOS) and [alt] the Alt (Option) key.
 *
 *  - Ctrl+N: a new window.
 *  - Alt+Left / Alt+Right: Back and Forward, as in a browser. On macOS that would steal
 *    Option+arrow, the word jump in every text field, so there it is Cmd+[ and Cmd+],
 *    as in Safari.
 *  - Ctrl+K or Ctrl+F: Search, with the cursor in the box.
 *  - Ctrl+, : Settings.
 */
internal fun appShortcutFor(
    keyCode: Int,
    shortcut: Boolean,
    alt: Boolean,
    shift: Boolean,
    os: HostOs = HostOs.current,
): AppShortcut? {
    if (shift) return null
    val mac = os == HostOs.MACOS
    return when {
        shortcut && !alt -> when (keyCode) {
            KeyEvent.VK_N -> AppShortcut.NewWindow
            KeyEvent.VK_K, KeyEvent.VK_F -> AppShortcut.Search
            KeyEvent.VK_COMMA -> AppShortcut.Settings
            KeyEvent.VK_OPEN_BRACKET -> if (mac) AppShortcut.Back else null
            KeyEvent.VK_CLOSE_BRACKET -> if (mac) AppShortcut.Forward else null
            else -> null
        }
        alt && !shortcut && !mac -> when (keyCode) {
            KeyEvent.VK_LEFT -> AppShortcut.Back
            KeyEvent.VK_RIGHT -> AppShortcut.Forward
            else -> null
        }
        else -> null
    }
}

/** The mouse's side buttons: 4 is Back and 5 is Forward, as in every browser. */
internal fun appShortcutForMouseButton(button: Int): AppShortcut? = when (button) {
    MOUSE_BACK -> AppShortcut.Back
    MOUSE_FORWARD -> AppShortcut.Forward
    else -> null
}

// AWT numbers the side buttons after the wheel: 4 and 5 (MouseEvent has no constants for them).
private const val MOUSE_BACK = MouseEvent.BUTTON3 + 1
private const val MOUSE_FORWARD = MouseEvent.BUTTON3 + 2
