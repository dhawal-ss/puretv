package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatMessage

/** Twitch gives every chat message a UUID; anything else is an id we made up. */
private val TWITCH_MESSAGE_ID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/**
 * Whether a reply to this row can be sent (`@reply-parent-msg-id`). Twitch refuses
 * a parent id it never issued, so our own optimistic echoes, system rows and the
 * fallback ids of tagless lines are out, and so is a message a moderator removed.
 */
fun ChatMessage.canReplyTo(): Boolean = !isSystem && !deleted && TWITCH_MESSAGE_ID.matches(id)
