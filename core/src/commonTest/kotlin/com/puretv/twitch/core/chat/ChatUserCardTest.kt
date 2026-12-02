package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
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
    fun aNullFollowedAtMeansNotFollowing() {
        val notFollowing = following.replace("\"2020-05-01T12:00:00Z\"", "null")
        assertEquals(FollowAgeClient.FollowAge(null), FollowAgeClient.parse(notFollowing))
    }

    @Test
    fun anErrorAnswerIsUnknownNotNotFollowing() {
        val missing = "{\"statusCode\":404,\"sentryEventID\":null,\"requestID\":\"x\",\"error\":{\"message\":\"User was not found\"}}"
        assertNull(FollowAgeClient.parse(missing))
        assertNull(FollowAgeClient.parse("<html>bad gateway</html>"))
    }

    private fun msg(id: String, system: Boolean = false, deleted: Boolean = false) = ChatMessage(
        id = id, channel = "c", username = "a", displayName = "a", color = "", message = "hi",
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
}
