package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatEvent
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import com.puretv.twitch.core.storage.TextStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BlockedChatTest {
    private class MapStore : TextStore {
        val files = HashMap<String, String>()
        override suspend fun read(name: String): String? = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
    }

    private fun msg(id: String, login: String, body: String = "hello") = ChatMessage(
        id = id, channel = "chan", username = login, displayName = login, color = "#fff", message = body,
        parsedParts = listOf(MessagePart.Text(body)), badges = emptyList(), timestamp = 0L,
        isSubscriber = false, isModerator = false, isBroadcaster = false,
    )

    private fun timeline(blocked: BlockedUsers) =
        ChatTimeline("chan", selfLogin = { "me" }, clock = { 1L }, isBlocked = blocked::contains)

    @Test fun aBlockedChattersLiveLinesNeverBecomeRows() = runTest {
        val blocked = BlockedUsers().also { it.add("Troll") }
        val t = timeline(blocked)
        val state = ChatTimelineState().applying(
            t.changesFor(listOf(ChatEvent.Message(msg("1", "troll")), ChatEvent.Message(msg("2", "friend")), ChatEvent.Message(msg("3", "TROLL")))),
        )
        assertEquals(listOf("2"), state.messages.map { it.id })
    }

    @Test fun theirLinesInTheRecentBackfillAreHiddenToo() = runTest {
        val blocked = BlockedUsers().also { it.add("troll") }
        val t = timeline(blocked)
        val state = ChatTimelineState().applying(
            t.changesFor(listOf(ChatEvent.History("chan", listOf(ChatEvent.Message(msg("h1", "troll")), ChatEvent.Message(msg("h2", "friend")))))),
        )
        assertEquals(listOf("h2"), state.messages.map { it.id })
    }

    @Test fun theirAttachedUserNoticeTextIsHiddenButTheSystemLineStays() = runTest {
        val blocked = BlockedUsers().also { it.add("troll") }
        val t = timeline(blocked)
        val state = ChatTimelineState().applying(
            t.changesFor(listOf(ChatEvent.UserNotice("troll subscribed", msg("n1", "troll", "my resub words")))),
        )
        assertEquals(1, state.messages.size)
        assertTrue(state.messages.single().isSystem)
    }

    @Test fun blockingSomeoneMidChatRemovesWhatWasAlreadyShown() = runTest {
        val shown = ChatTimelineState(messages = listOf(msg("1", "troll"), msg("2", "friend"), msg("3", "Troll")))
        val after = shown.applying(listOf(ChatChange.RemoveUser("TROLL")))
        assertEquals(listOf("2"), after.messages.map { it.id })
    }

    @Test fun removingSomeoneWhoIsNotThereChangesNothing() {
        val shown = ChatTimelineState(messages = listOf(msg("2", "friend")))
        assertTrue(shown.applying(listOf(ChatChange.RemoveUser("troll"))) === shown)
    }

    @Test fun theirRowsLeaveTheMentionsListToo() {
        val ping = msg("1", "troll", "hi @me").copy(mentionsSelf = true)
        val shown = ChatTimelineState(messages = listOf(ping), mentions = listOf(ping))
        val after = shown.applying(listOf(ChatChange.RemoveUser("troll")))
        assertEquals(emptyList(), after.messages)
        assertEquals(emptyList(), after.mentions)
    }

    @Test fun unblockingLetsTheirLinesThroughAgain() = runTest {
        val blocked = BlockedUsers()
        blocked.add("troll")
        blocked.remove("troll")
        assertFalse(blocked.contains("troll"))
    }

    @Test fun theListSurvivesARestart() = runTest {
        val store = MapStore()
        BlockedUsers(store).apply { ensureLoaded(); add("Troll"); add("spam") }
        val reopened = BlockedUsers(store)
        assertFalse(reopened.contains("troll"), "nothing is known until the saved list is read")
        reopened.ensureLoaded()
        assertTrue(reopened.contains("TROLL") && reopened.contains("spam"))
    }

    @Test fun aCorruptSavedListIsJustEmpty() = runTest {
        val store = MapStore().also { it.files["blocked-users.json"] = "{not json" }
        val blocked = BlockedUsers(store)
        blocked.ensureLoaded()
        assertFalse(blocked.contains("anyone"))
        blocked.add("troll")
        assertTrue(blocked.contains("troll"))
    }

    @Test fun anEmptyNameIsNeverBlocked() {
        assertFalse(BlockedUsers().contains(""))
    }

    @Test fun aBlockBeforeTheListIsReadKeepsTheSavedOnes() = runTest {
        val store = MapStore()
        BlockedUsers(store).apply { ensureLoaded(); add("old") }
        val fresh = BlockedUsers(store)
        fresh.add("new") // typed before anything called ensureLoaded
        assertTrue(fresh.contains("old") && fresh.contains("new"))
        val again = BlockedUsers(store).apply { ensureLoaded() }
        assertTrue(again.contains("old") && again.contains("new"))
    }

    @Test fun theListFromTwitchReplacesTheLocalOneAndSurvivesARestart() = runTest {
        val store = MapStore()
        val users = BlockedUsers(store).apply { ensureLoaded(); add("local-only") }
        users.replaceWith(listOf("Troll", "spam"))
        assertTrue(users.contains("troll") && users.contains("SPAM"))
        assertFalse(users.contains("local-only"), "unblocked on twitch.tv: no longer hidden")
        val reopened = BlockedUsers(store).apply { ensureLoaded() }
        assertTrue(reopened.contains("troll") && reopened.contains("spam"))
        assertEquals(2, reopened.size)
    }
}
