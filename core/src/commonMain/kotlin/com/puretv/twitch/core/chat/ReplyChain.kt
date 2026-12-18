package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatMessage

/** One message of a reply conversation. */
data class ReplyLink(
    val id: String?,
    val displayName: String,
    val body: String,
    /** True for the message the viewer pressed; the others are what it answers. */
    val isSelected: Boolean = false,
    /** False when the message is no longer in chat and only its quoted words are known. */
    val inChat: Boolean = true,
)

/**
 * The conversation a reply belongs to, oldest first, ending with [message] itself: each
 * parent is looked up in [rows] (the chat as shown) by the id the reply names; the first
 * parent that is gone from chat is taken from the words the reply quotes, and the chain
 * stops there since nothing above it is known. At most [maxDepth] messages, so a loop
 * (a message that names itself) or a very long thread cannot run away. A message that is
 * not a reply is a chain of one.
 */
fun replyChain(message: ChatMessage, rows: List<ChatMessage>, maxDepth: Int = 12): List<ReplyLink> {
    val byId = HashMap<String, ChatMessage>()
    for (row in rows) if (row.id.isNotEmpty() && !row.isSystem) byId.putIfAbsent(row.id, row)
    val links = ArrayList<ReplyLink>()
    links += ReplyLink(message.id, message.displayName.ifBlank { message.username }, message.message, isSelected = true)
    val seen = HashSet<String>().apply { if (message.id.isNotEmpty()) add(message.id) }
    var current = message
    while (links.size < maxDepth) {
        val parentId = current.replyParentId?.takeIf { it.isNotBlank() }
        val parent = parentId?.let { byId[it] }
        if (parent != null && !parent.deleted && seen.add(parent.id)) {
            links += ReplyLink(parent.id, parent.displayName.ifBlank { parent.username }, parent.message)
            current = parent
            continue
        }
        // Gone from chat (older than what is kept, deleted): the reply still quotes it.
        val name = current.replyParentDisplayName
        val body = current.replyParentBody
        if (name != null && body != null) links += ReplyLink(parentId, name, body, inChat = false)
        break
    }
    return links.reversed()
}
