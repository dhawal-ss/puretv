package com.puretv.twitch.desktop.ui.chat

import com.puretv.twitch.core.chat.ChatRoomModes

/** What the chips were dismissed at: the modes then, and how many refusals had come in. */
data class ChipsDismissal(val modes: ChatRoomModes, val refusals: Int)

/**
 * Whether the room-mode chips are drawn. They are when the room has a mode and the viewer
 * has not dismissed them, and either they are switched on in Settings or a message has been
 * refused because of a room mode ([refusals] above zero): someone who cannot chat is owed
 * the explanation, so a refusal brings the chips back even when they are hidden, and a new
 * refusal brings them back after a dismissal too.
 */
fun roomModeChipsVisible(
    modes: ChatRoomModes,
    hasModes: Boolean,
    showSetting: Boolean,
    refusals: Int,
    dismissed: ChipsDismissal?,
): Boolean {
    if (!hasModes) return false
    if (dismissed == ChipsDismissal(modes, refusals)) return false
    return showSetting || refusals > 0
}
