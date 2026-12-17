package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChannelInfo
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatUserCardTest {

    // Shaped like api.ivr.fi/v2/twitch/subage/{user}/{channel} answers (December 2026).
    private val following = "{\"user\":{\"id\":\"1\",\"login\":\"a\",\"displayName\":\"a\"},\"channel\":{\"id\":\"2\"," +
        "\"login\":\"b\",\"displayName\":\"b\"},\"statusHidden\":false,\"followedAt\":\"2020-05-01T12:00:00Z\"," +
        "\"streak\":null,\"cumulative\":null,\"meta\":null}"

    @Test
    fun followAgeReadsFollowedAt() {
        assertEquals("2020-05-01T12:00:00Z", FollowAgeClient.parse(following)?.followedAt)
    }

    @Test
    fun aNullFollowedAtParsesAsNoDate() {
        val notFollowing = following.replace("\"2020-05-01T12:00:00Z\"", "null")
        assertEquals(FollowAgeClient.FollowAge(null), FollowAgeClient.parse(notFollowing))
    }

    @Test
    fun anErrorAnswerIsUnknownNotNotFollowing() {
        val missing = "{\"statusCode\":404,\"sentryEventID\":null,\"requestID\":\"x\",\"error\":{\"message\":\"User was not found\"}}"
        assertNull(FollowAgeClient.parse(missing))
        assertNull(FollowAgeClient.parse("<html>bad gateway</html>"))
    }

    private fun msg(
        id: String,
        system: Boolean = false,
        deleted: Boolean = false,
        user: String = "a",
        display: String = user,
        color: String = "",
    ) = ChatMessage(
        id = id, channel = "c", username = user, displayName = display, color = color, message = "hi",
        parsedParts = listOf(MessagePart.Text("hi")), badges = emptyList(), timestamp = 0L,
        isSubscriber = false, isModerator = false, isBroadcaster = false, isSystem = system, deleted = deleted,
    )

    @Test
    fun onlyRealTwitchMessagesCanBeRepliedTo() {
        assertTrue(msg("885196de-cb67-427a-baa8-82f9b0fcd05f").canReplyTo())
        assertFalse(msg("self-3").canReplyTo(), "our own echo has no Twitch id")
        assertFalse(msg("sys-1", system = true).canReplyTo())
        assertFalse(msg("885196de-cb67-427a-baa8-82f9b0fcd05f", deleted = true).canReplyTo())
        assertFalse(msg("1796194028707-someone-4").canReplyTo(), "a synthesized fallback id")
    }

    @Test
    fun aCardOpensFromTheClickedRowWithItsNameAndColour() {
        val row = msg("885196de-cb67-427a-baa8-82f9b0fcd05f", user = "Alice", display = "Alice", color = "#FF0000")
        val card = ChatUserCard.of(row)!!
        assertEquals("alice", card.login)
        assertEquals("Alice", card.displayName)
        assertEquals("#FF0000", card.color)
        assertTrue(card.canReply)
        assertTrue(card.profileLoading)
        assertNull(card.followKnown)
    }

    @Test
    fun systemRowsAndOurOwnEchoesBehaveLikeThePhone() {
        assertNull(ChatUserCard.of(msg("sys-1", system = true)))
        assertNull(ChatUserCard.of(msg("x", user = "")))
        assertFalse(ChatUserCard.of(msg("self-3"))!!.canReply, "a card from our own echo offers no Reply")
        assertFalse(ChatUserCard.forLogin("bob", emptyList()).canReply, "/user has no row to reply to")
    }

    @Test
    fun userCommandDressesTheCardFromTheirLatestLine() {
        val lines = listOf(
            msg("1", user = "bob", display = "Bob", color = "#111111"),
            msg("2", user = "carol", display = "Carol", color = "#222222"),
            msg("3", user = "bob", display = "BoB", color = "#333333"),
        )
        val card = ChatUserCard.forLogin("@Bob", lines)
        assertEquals("bob", card.login)
        assertEquals("BoB", card.displayName)
        assertEquals("#333333", card.color)
        assertNull(card.origin)

        val stranger = ChatUserCard.forLogin("Dave", lines)
        assertEquals("dave", stranger.login)
        assertEquals("Dave", stranger.displayName)
        assertEquals("", stranger.color)
    }

    @Test
    fun theirMessagesAreTheirOwnNewestLines() {
        val lines = (1..40).map { msg(it.toString(), user = if (it % 2 == 0) "Bob" else "carol") } +
            msg("sys", system = true, user = "bob")
        val theirs = messagesFrom("bob", lines, limit = 5)
        assertEquals(listOf("32", "34", "36", "38", "40"), theirs.map { it.id })
    }

    @Test
    fun mentionKeepsAReCasedLoginButNotALocalizedName() {
        assertEquals("BoB", ChatUserCard("bob", "BoB", "").mentionName)
        assertEquals("xiaoming", ChatUserCard("xiaoming", "小明", "").mentionName)
    }

    @Test
    fun theLoaderFillsInProfileAndFollowDate() = runTest {
        val profile = ChannelInfo(id = "1", login = "bob", displayName = "Bobby", createdAt = "2019-03-12T10:00:00Z")
        val loader = ChatUserCardLoader(
            profile = { login -> profile.takeIf { login == "bob" } },
            followAge = { user, channel -> FollowAgeClient.FollowAge("2020-05-01T12:00:00Z".takeIf { user == "bob" && channel == "chan" }) },
        )
        var card: ChatUserCard? = ChatUserCard("bob", "bob", "")
        loader.fill(card!!, "chan") { change -> card = card.updatedFor("bob", change) }
        assertEquals(profile, card!!.profile)
        assertFalse(card!!.profileLoading)
        assertEquals("Bobby", card!!.shownName)
        assertEquals(true, card!!.followKnown)
        assertEquals("2020-05-01T12:00:00Z", card!!.followedAt)
    }

    @Test
    fun anAnswerWithNoDateIsUnknownNeverNotFollowing() = runTest {
        val loader = ChatUserCardLoader(
            profile = { null },
            followAge = { _, _ -> FollowAgeClient.FollowAge(null) },
        )
        var card: ChatUserCard? = ChatUserCard("bob", "bob", "")
        loader.fill(card!!, "chan") { change -> card = card.updatedFor("bob", change) }
        assertEquals(false, card!!.followKnown, "the card hides the line, it does not say 'not following'")
        assertNull(card!!.followedAt)
    }

    @Test
    fun failedLookupsHideTheirLinesInsteadOfGuessing() = runTest {
        val loader = ChatUserCardLoader(
            profile = { throw IllegalStateException("helix down") },
            followAge = { _, _ -> null },
        )
        var card: ChatUserCard? = ChatUserCard("bob", "bob", "")
        loader.fill(card!!, "chan") { change -> card = card.updatedFor("bob", change) }
        assertNull(card!!.profile)
        assertFalse(card!!.profileLoading)
        assertEquals(false, card!!.followKnown)
        assertEquals("bob", card!!.shownName)
    }

    @Test
    fun aLateLookupNeverLandsOnAnotherPersonsCard() = runTest {
        val gate = CompletableDeferred<Unit>()
        val loader = ChatUserCardLoader(
            profile = { gate.await(); ChannelInfo(id = "1", login = it, displayName = it) },
            followAge = { _, _ -> gate.await(); FollowAgeClient.FollowAge(null) },
        )
        var open: ChatUserCard? = ChatUserCard("bob", "bob", "")
        val job = launch { loader.fill(open!!, "chan") { change -> open = open.updatedFor("bob", change) } }
        open = ChatUserCard("carol", "carol", "") // another name clicked before bob's lookups finish
        gate.complete(Unit)
        job.join()
        assertEquals("carol", open!!.login)
        assertNull(open!!.profile)
        assertNull(open!!.followKnown)
    }
}
