package com.puretv.twitch.android.ui.components

import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ChatRowsTest {
    private fun row(id: String, deleted: Boolean = false) = ChatMessage(
        id = id, channel = "c", username = "u", displayName = "U", color = "", message = id,
        parsedParts = listOf(MessagePart.Text(id)), badges = emptyList(), timestamp = 0L,
        isSubscriber = false, isModerator = false, isBroadcaster = false, deleted = deleted,
    )
    private fun rows(vararg ids: String) = ids.map { row(it) }

    @Test
    fun rowsTheLiveListDroppedStayWhileReading() {
        val shown = rows("1", "2", "3", "4")
        val live = rows("3", "4", "5", "6")
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), keepReadRows(shown, live).map { it.id })
    }

    @Test
    fun nothingDroppedGivesTheLiveList() {
        val live = rows("1", "2", "3")
        assertSame(live, keepReadRows(rows("1", "2"), live))
    }

    @Test
    fun liveRowsWinSoADeleteStillShows() {
        val live = listOf(row("2", deleted = true), row("3"))
        val kept = keepReadRows(rows("1", "2"), live)
        assertEquals(listOf("1", "2", "3"), kept.map { it.id })
        assertEquals(true, kept[1].deleted)
    }

    @Test
    fun historyLandingOnTopGivesTheLiveList() {
        val live = rows("h1", "h2", "1", "2")
        assertSame(live, keepReadRows(rows("1", "2"), live))
    }

    @Test
    fun readingBackIsCappedFromTheTop() {
        val kept = keepReadRows(rows("1", "2", "3"), rows("3", "4", "5"), max = 4)
        assertEquals(listOf("2", "3", "4", "5"), kept.map { it.id })
    }
}
