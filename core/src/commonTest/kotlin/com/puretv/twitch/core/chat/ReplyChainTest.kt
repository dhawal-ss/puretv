package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReplyChainTest {
    private fun msg(id: String, login: String, body: String, parent: String? = null, quotedName: String? = null, quotedBody: String? = null, deleted: Boolean = false) =
        ChatMessage(
            id = id, channel = "chan", username = login, displayName = login.replaceFirstChar { it.uppercase() },
            color = "#fff", message = body, parsedParts = listOf(MessagePart.Text(body)), badges = emptyList(),
            timestamp = 0L, isSubscriber = false, isModerator = false, isBroadcaster = false,
            replyParentId = parent, replyParentDisplayName = quotedName, replyParentBody = quotedBody, deleted = deleted,
        )

    @Test fun aPlainMessageIsAChainOfOne() {
        val a = msg("1", "ann", "hi")
        assertEquals(listOf("hi"), replyChain(a, listOf(a)).map { it.body })
    }

    @Test fun aThreadIsReadOldestFirstEndingWithThePressedMessage() {
        val a = msg("1", "ann", "who is playing?")
        val b = msg("2", "bob", "i think cat", parent = "1", quotedName = "Ann", quotedBody = "who is playing?")
        val c = msg("3", "cat", "yes me", parent = "2", quotedName = "Bob", quotedBody = "i think cat")
        val chain = replyChain(c, listOf(a, b, c))
        assertEquals(listOf("who is playing?", "i think cat", "yes me"), chain.map { it.body })
        assertEquals(listOf(false, false, true), chain.map { it.isSelected })
        assertTrue(chain.all { it.inChat })
    }

    @Test fun aParentGoneFromChatIsTakenFromTheQuotedWordsAndEndsTheChain() {
        val b = msg("2", "bob", "i think cat", parent = "1", quotedName = "Ann", quotedBody = "who is playing?")
        val c = msg("3", "cat", "yes me", parent = "2", quotedName = "Bob", quotedBody = "i think cat")
        val chain = replyChain(c, listOf(b, c))
        assertEquals(listOf("who is playing?", "i think cat", "yes me"), chain.map { it.body })
        assertFalse(chain.first().inChat, "the oldest is only known from the quote")
        assertEquals("Ann", chain.first().displayName)
    }

    @Test fun aDeletedParentIsNotShownAsItsOwnWords() {
        val a = msg("1", "ann", "something rude", deleted = true)
        val b = msg("2", "bob", "huh", parent = "1", quotedName = "Ann", quotedBody = "something rude")
        val chain = replyChain(b, listOf(a, b))
        assertFalse(chain.first().inChat)
    }

    @Test fun aLoopCannotRunAway() {
        val a = msg("1", "ann", "x", parent = "2", quotedName = "Bob", quotedBody = "y")
        val b = msg("2", "bob", "y", parent = "1", quotedName = "Ann", quotedBody = "x")
        val chain = replyChain(a, listOf(a, b))
        assertTrue(chain.size <= 4, "was ${chain.size}")
    }

    @Test fun aVeryLongThreadIsCapped() {
        val rows = (1..40).map { msg("$it", "u$it", "m$it", parent = if (it == 1) null else "${it - 1}") }
        assertEquals(12, replyChain(rows.last(), rows).size)
    }
}
