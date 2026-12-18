package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatEvent
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Payloads shaped exactly like recent-messages.robotty.de answers (captured
 * December 2026, names changed): tags in the service's own order, `historical=1`
 * and `rm-received-ts` added, and single-word bodies re-serialized without ':'.
 */
class RecentMessagesTest {

    private val plain =
        "@id=371ad954-a07a-42d3-8427-04f9e9b17e2e;historical=1;user-id=719612507;display-name=LeapingFrog;" +
            "returning-chatter=0;turbo=0;color=#DAA520;mod=0;flags;emotes;badge-info;badges=fright-fest-2025/1;" +
            "room-id=71092938;first-msg=0;tmi-sent-ts=1796194028707;subscriber=0;user-type;rm-received-ts=1796194028874 " +
            ":leapingfrog!leapingfrog@leapingfrog.tmi.twitch.tv PRIVMSG #somechannel :HIDE SCREEN"

    // No ':' before a one-word body: valid IRC, and what the service sends.
    private val noColon =
        "@turbo=0;emotes;room-id=71092938;user-id=547623882;rm-received-ts=1796194029043;user-type;" +
            "badge-info=subscriber/50;id=d985e54d-6dd3-43a9-8b94-dedeb5170454;mod=0;subscriber=1;first-msg=0;" +
            "display-name=Erkii;flags;tmi-sent-ts=1796194028871;color=#426BC5;badges=subscriber/48;historical=1 " +
            ":erkii!erkii@erkii.tmi.twitch.tv PRIVMSG #somechannel SERIOUSLY"

    private val deletedThenTimedOut = listOf(
        "@badge-info=subscriber/1;room-id=71092938;turbo=0;emotes;id=b72b9dc6-8b70-49d9-a1a0-646214a8668d;historical=1;" +
            "user-type;subscriber=1;rm-received-ts=1796193829385;rm-deleted=1;badges=subscriber/0;first-msg=0;" +
            "color=#0000FF;flags;mod=0;tmi-sent-ts=1796193829218;display-name=Fistiron;user-id=1420262848 " +
            ":fistiron!fistiron@fistiron.tmi.twitch.tv PRIVMSG #somechannel :something rude",
        "@historical=1;badge-info;id=c0ffee00-0000-4000-8000-000000000001;display-name=Fistiron;user-id=1420262848;" +
            "tmi-sent-ts=1796193829300;color=#0000FF;emotes;badges " +
            ":fistiron!fistiron@fistiron.tmi.twitch.tv PRIVMSG #somechannel :and more",
        "@target-user-id=1420262848;ban-duration=180;rm-received-ts=1796193829580;tmi-sent-ts=1796193829489;" +
            "room-id=71092938;historical=1 :tmi.twitch.tv CLEARCHAT #somechannel fistiron",
    )

    private val reply =
        "@badges=subscriber/30;reply-parent-user-id=233163051;color=#67FBCE;" +
            "reply-thread-parent-msg-id=3fb4f061-3b71-4ef0-bdea-340c38172e60;display-name=Vlorn;first-msg=0;" +
            "reply-parent-display-name=Ilwin;reply-parent-msg-body=is\\sthat\\sactually\\sjesse;" +
            "reply-parent-user-login=ilwin;reply-parent-msg-id=3fb4f061-3b71-4ef0-bdea-340c38172e60;historical=1;" +
            "id=0387ee3e-4b14-430a-984c-833707e6019f;tmi-sent-ts=1796193821111;emotes " +
            ":vlorn!vlorn@vlorn.tmi.twitch.tv PRIVMSG #somechannel :@Ilwin yes"

    private val resub =
        "@badge-info=subscriber/2;badges=subscriber/0;color=;display-name=BigAct;emotes;flags;" +
            "id=8d403d94-9a77-4401-bdad-6902e23b98aa;login=bigact;mod=0;msg-id=resub;msg-param-months=0;" +
            "msg-param-sub-plan=1000;room-id=71092938;subscriber=1;" +
            "system-msg=BigAct\\ssubscribed\\sat\\sTier\\s1.\\sThey've\\ssubscribed\\sfor\\s2\\smonths!;" +
            "tmi-sent-ts=1796193952872;user-id=100;user-type;historical=1;rm-received-ts=1796193952961 " +
            ":tmi.twitch.tv USERNOTICE #somechannel"

    private fun payload(vararg lines: String, extra: String = "\"error\":null,\"error_code\":null"): String =
        "{\"messages\":[" + lines.joinToString(",") { "\"" + it.replace("\\", "\\\\") + "\"" } + "]," + extra + "}"

    private fun messages(events: List<ChatEvent>): List<ChatMessage> =
        events.filterIsInstance<ChatEvent.Message>().map { it.message }

    @Test
    fun parsesHistoricalLinesThroughTheIrcParser() {
        val events = RecentMessages.parse(payload(plain), "somechannel")
        val m = messages(events).single()
        assertEquals("371ad954-a07a-42d3-8427-04f9e9b17e2e", m.id)
        assertEquals("leapingfrog", m.username)
        assertEquals("LeapingFrog", m.displayName)
        assertEquals("HIDE SCREEN", m.message)
        assertEquals(1796194028707L, m.timestamp)
        assertEquals("somechannel", m.channel)
        assertFalse(m.deleted)
    }

    @Test
    fun aOneWordBodyWithoutAColonKeepsItsText() {
        val m = messages(RecentMessages.parse(payload(noColon), "somechannel")).single()
        assertEquals("SERIOUSLY", m.message)
        assertEquals(listOf<MessagePart>(MessagePart.Text("SERIOUSLY")), m.parsedParts)
    }

    @Test
    fun removedMessagesAndTimeoutsComeThrough() {
        val events = RecentMessages.parse(payload(*deletedThenTimedOut.toTypedArray()), "somechannel")
        val rows = messages(events)
        assertTrue(rows[0].deleted, "rm-deleted=1 marks the row deleted")
        assertFalse(rows[1].deleted)
        // The CLEARCHAT target has no ':' either; it must not read as a full clear.
        assertEquals(ChatEvent.ClearChat(targetUser = "fistiron", durationSeconds = 180), events[2])
    }

    @Test
    fun aFullClearIsNotReadAsATimeoutOfTheChannel() {
        val clear = "@room-id=71092938;tmi-sent-ts=1796193838028;historical=1 :tmi.twitch.tv CLEARCHAT #somechannel"
        assertEquals(ChatEvent.ClearChat(targetUser = null, durationSeconds = null), TwitchIrcParser.parse(clear, "somechannel"))
        val withColon = "@ban-duration=600 :tmi.twitch.tv CLEARCHAT #somechannel :someone"
        assertEquals(ChatEvent.ClearChat(targetUser = "someone", durationSeconds = 600), TwitchIrcParser.parse(withColon, "somechannel"))
    }

    @Test
    fun replyTagsAreParsedAndUnescaped() {
        val m = messages(RecentMessages.parse(payload(reply), "somechannel")).single()
        assertEquals("Ilwin", m.replyParentDisplayName)
        assertEquals("3fb4f061-3b71-4ef0-bdea-340c38172e60", m.replyParentId, "the id a tap on the reply line jumps to")
        assertEquals("is that actually jesse", m.replyParentBody)
        assertEquals("@Ilwin yes", m.message)
    }

    @Test
    fun aResubWithoutAMessageIsJustItsSystemLine() {
        val notice = RecentMessages.parse(payload(resub), "somechannel").single() as ChatEvent.UserNotice
        assertEquals("BigAct subscribed at Tier 1. They've subscribed for 2 months!", notice.systemMessage)
        // Only the channel after USERNOTICE: no body, so no row of the viewer's own words.
        assertNull(notice.raw)
    }

    @Test
    fun anErrorAnswerGivesNoHistory() {
        val body = "{\"status\":400,\"status_message\":\"Bad Request\",\"error\":\"Invalid channel login: " +
            "Invalid login name\",\"error_code\":\"invalid_channel_login\"}"
        assertEquals(emptyList(), RecentMessages.parse(body, "x"))
        assertEquals(emptyList(), RecentMessages.parse(payload(), "x"))
        assertEquals(emptyList(), RecentMessages.parse("<html>502 Bad Gateway</html>", "x"))
    }

    @Test
    fun roomAndSelfStateAreLeftToTheLiveConnection() {
        val roomState = "@emote-only=0;followers-only=-1;r9k=0;room-id=1;slow=0;subs-only=0 :tmi.twitch.tv ROOMSTATE #somechannel"
        assertEquals(emptyList(), RecentMessages.parse(payload(roomState), "somechannel"))
    }

    // ---- Into the timeline ----

    private val timeline = ChatTimeline(channel = "somechannel", selfLogin = { "viewer" }, clock = { 1L })

    private fun live(id: String, body: String = "live") = ChatMessage(
        id = id, channel = "somechannel", username = "alice", displayName = "alice", color = "",
        message = body, parsedParts = listOf(MessagePart.Text(body)), badges = emptyList(), timestamp = 0L,
        isSubscriber = false, isModerator = false, isBroadcaster = false,
    )

    private fun history(vararg lines: String): ChatEvent.History =
        ChatEvent.History("somechannel", RecentMessages.parse(payload(*lines), "somechannel"))

    @Test
    fun historyGoesAboveLiveRowsAndSkipsLinesAlreadyShown() {
        val liveFirst = ChatTimelineState().applying(
            timeline.changesFor(listOf(ChatEvent.Message(live("d985e54d-6dd3-43a9-8b94-dedeb5170454")), ChatEvent.Message(live("L2")))),
        )
        val after = liveFirst.applying(timeline.changesFor(listOf(history(plain, noColon))))
        assertEquals(
            listOf("371ad954-a07a-42d3-8427-04f9e9b17e2e", "d985e54d-6dd3-43a9-8b94-dedeb5170454", "L2"),
            after.messages.map { it.id },
        )
        assertTrue(after.messages[0].isHistory)
        // The copy that came in live stays live.
        assertFalse(after.messages[1].isHistory)
    }

    @Test
    fun moderationInsideHistoryTombstonesTheEarlierLines() {
        val after = ChatTimelineState().applying(timeline.changesFor(listOf(history(*deletedThenTimedOut.toTypedArray()))))
        assertEquals(2, after.messages.size)
        assertTrue(after.messages.all { it.deleted && it.isHistory })
    }

    @Test
    fun historySystemRowsNeverReuseALiveRowId() {
        val first = ChatTimelineState().applying(
            timeline.changesFor(listOf(ChatEvent.Notice("msg_slowmode", "This room is in slow mode."))),
        )
        val after = first.applying(timeline.changesFor(listOf(history(resub))))
        val ids = after.messages.map { it.id }
        assertEquals(ids.distinct(), ids)
        assertTrue(after.messages.first().isHistory && after.messages.first().isSystem)
    }

    @Test
    fun aRepeatedIdInsideThePayloadIsShownOnce() {
        val after = ChatTimelineState().applying(timeline.changesFor(listOf(history(plain, plain))))
        assertEquals(1, after.messages.size)
    }

    @Test
    fun historyIsCappedWithTheRest() {
        val full = ChatTimelineState(messages = (1..200).map { live("m$it") })
        val after = full.applying(timeline.changesFor(listOf(history(plain))))
        assertEquals(200, after.messages.size)
        assertEquals("m1", after.messages.first().id, "the oldest (history) row is what falls off")
    }

    @Test
    fun historyNeverLandsInMentions() {
        val ping = plain.replace("HIDE SCREEN", "hi @viewer")
        val after = ChatTimelineState().applying(timeline.changesFor(listOf(history(ping))))
        assertTrue(after.messages.single().mentionsSelf)
        assertEquals(emptyList(), after.mentions)
    }
}
