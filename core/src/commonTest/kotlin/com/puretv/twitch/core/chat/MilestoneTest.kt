package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MilestoneTest {
    private val line =
        "@badge-info=;badges=;color=#FF0000;display-name=Alice;id=abc;login=alice;msg-id=viewermilestone;" +
            "msg-param-category=watch-streak;msg-param-copoReward=450;msg-param-id=u1;msg-param-value=5;" +
            "system-msg=Alice\\swatched\\s5\\sconsecutive\\sstreams\\sthis\\smonth\\sand\\ssparked\\sa\\swatch\\sstreak!;" +
            "tmi-sent-ts=1;user-id=7 :tmi.twitch.tv USERNOTICE #somechannel"

    private fun parsed() = TwitchIrcParser.parse(line, "somechannel") as ChatEvent.UserNotice

    @Test fun aSharedWatchStreakIsParsedWithItsNumbersAndReward() {
        val m = parsed().milestone!!
        assertTrue(m.isWatchStreak)
        assertEquals("alice", m.login)
        assertEquals(5, m.value)
        assertEquals(450, m.rewardPoints)
    }

    @Test fun otherNoticesAreNotMilestones() {
        val sub = TwitchIrcParser.parse(
            "@login=bob;msg-id=sub;system-msg=Bob\\ssubscribed. :tmi.twitch.tv USERNOTICE #somechannel",
            "somechannel",
        ) as ChatEvent.UserNotice
        assertNull(sub.milestone)
    }

    @Test fun aMilestoneWithoutAnyNumbersStillParses() {
        val m = (TwitchIrcParser.parse(
            "@login=a;msg-id=viewermilestone;msg-param-category=watch-streak;system-msg=hi :tmi.twitch.tv USERNOTICE #c",
            "c",
        ) as ChatEvent.UserNotice).milestone!!
        assertNull(m.value)
        assertNull(m.rewardPoints)
    }

    @Test fun theTimelineMakesItABannerRowWithTheRewardAppended() {
        val timeline = ChatTimeline("somechannel", selfLogin = { null }, clock = { 1L })
        val state = ChatTimelineState().applying(timeline.changesFor(listOf(parsed())))
        val row = state.messages.single()
        assertTrue(row.isMilestone && row.isSystem)
        assertEquals("Alice watched 5 consecutive streams this month and sparked a watch streak! +450 channel points", row.message)
    }

    @Test fun anOrdinaryNoticeStaysAPlainSystemRow() {
        val timeline = ChatTimeline("c", selfLogin = { null }, clock = { 1L })
        val state = ChatTimelineState().applying(timeline.changesFor(listOf(ChatEvent.UserNotice("Bob subscribed.", null))))
        assertFalse(state.messages.single().isMilestone)
    }

    @Test fun aBlockedChattersMilestoneIsLeftOut() {
        val timeline = ChatTimeline("c", selfLogin = { null }, clock = { 1L }, isBlocked = { it == "alice" })
        assertEquals(emptyList(), ChatTimelineState().applying(timeline.changesFor(listOf(parsed()))).messages)
    }
}
