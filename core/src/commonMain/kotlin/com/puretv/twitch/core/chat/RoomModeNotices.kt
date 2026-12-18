package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatEvent

/**
 * Whether a chat NOTICE's `msg-id` is Twitch refusing a message because of a room mode the
 * viewer ran into (slow, emote-only, followers-only, subscribers-only, unique-only, a
 * verified-email requirement). The desktop room-mode chips use it to come back after being
 * hidden or dismissed: a viewer who cannot chat is owed the explanation.
 */
fun isRoomModeRejection(msgId: String): Boolean = when {
    msgId == "msg_slowmode" -> true
    msgId == "msg_emoteonly" -> true
    msgId == "msg_subsonly" -> true
    msgId == "msg_r9k" || msgId == "msg_duplicate" -> true
    msgId == "msg_verified_email" -> true
    msgId.startsWith("msg_followersonly") -> true
    else -> false
}

/** How many of [events] are room-mode refusals; the chips treat each new one as a reason to show. */
fun roomModeRejections(events: List<ChatEvent>): Int =
    events.count { it is ChatEvent.Notice && isRoomModeRejection(it.msgId) }
