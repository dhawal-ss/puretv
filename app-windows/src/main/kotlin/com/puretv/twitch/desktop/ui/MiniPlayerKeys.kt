package com.puretv.twitch.desktop.ui

import java.awt.event.KeyEvent

/** The in-app mini player's one key (see LiveMiniPlayer). */
internal object MiniPlayerKeys {
    /**
     * Space plays and pauses the mini player: a plain press (no modifier, not a key held
     * down), in this window, while no text field has the keyboard (Space is a space there).
     * Esc and every other key stay with the page under it.
     */
    fun togglesPlay(keyCode: Int, modifiers: Boolean, isRepeat: Boolean, typing: Boolean, windowHasKeys: Boolean): Boolean =
        keyCode == KeyEvent.VK_SPACE && !modifiers && !isRepeat && !typing && windowHasKeys
}
