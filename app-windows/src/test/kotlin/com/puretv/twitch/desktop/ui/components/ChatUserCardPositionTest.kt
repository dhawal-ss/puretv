package com.puretv.twitch.desktop.ui.components

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatUserCardPositionTest {

    // The chat message area: 400 wide, from y=100 to y=900, right of the video at x=1000.
    private val area = IntRect(left = 1000, top = 100, right = 1400, bottom = 900)
    private val card = IntSize(360, 300)
    private val margin = 8

    @Test
    fun theCardSitsBelowTheRowItCameFromCentredInChat() {
        val at = userCardOffset(area, card, rows = 200..230, margin = margin)
        assertEquals(IntOffset(1020, 230), at)
    }

    @Test
    fun aRowNearTheBottomGetsTheCardAboveIt() {
        val at = userCardOffset(area, card, rows = 800..830, margin = margin)
        assertEquals(IntOffset(1020, 500), at)
    }

    @Test
    fun withNoRoomEitherWayItKeepsInsideTheArea() {
        val tall = IntSize(360, 700)
        val at = userCardOffset(area, tall, rows = 450..480, margin = margin)
        assertEquals(892 - 700, at.y)
    }

    @Test
    fun userCommandPutsItAtTheBottomByTheComposer() {
        assertEquals(IntOffset(1020, 892 - 300), userCardOffset(area, card, rows = null, margin = margin))
    }

    @Test
    fun itNeverReachesLeftOfChatIntoTheVideo() {
        val wide = IntSize(380, 300)
        val narrow = IntRect(left = 1000, top = 100, right = 1392, bottom = 900)
        assertTrue(userCardOffset(narrow, wide, rows = 300..330, margin = margin).x >= 1000)
    }

    private fun msg(id: String, user: String = "bob", system: Boolean = false, deleted: Boolean = false) = ChatMessage(
        id = id, channel = "c", username = user, displayName = "Bob", color = "", message = "hi",
        parsedParts = listOf(MessagePart.Text("hi")), badges = emptyList(), timestamp = 0L,
        isSubscriber = false, isModerator = false, isBroadcaster = false, isSystem = system, deleted = deleted,
    )

    @Test
    fun theRightClickMenuOnlyOffersWhatTheRowCanDo() {
        val all = ChatRowActions(onOpenUserCard = {}, onReply = {}, onMention = {}, onCopyMessage = {})
        val real = msg("885196de-cb67-427a-baa8-82f9b0fcd05f")
        assertEquals(
            listOf("Reply", "Mention @Bob", "Show user card", "Copy message"),
            all.menuFor(real) { null }.map { it.label },
        )
        // Our own echoed line has no Twitch id yet, so it cannot be replied to.
        assertEquals(listOf("Mention @Bob", "Show user card", "Copy message"), all.menuFor(msg("self-1")) { null }.map { it.label })
        // A deleted message has nothing to copy or reply to.
        assertEquals(
            listOf("Mention @Bob", "Show user card"),
            all.menuFor(msg("885196de-cb67-427a-baa8-82f9b0fcd05f", deleted = true)) { null }.map { it.label },
        )
        // Signed out: nothing to send.
        val readOnly = ChatRowActions(onOpenUserCard = {}, onCopyMessage = {})
        assertEquals(listOf("Show user card", "Copy message"), readOnly.menuFor(real) { null }.map { it.label })
    }
}
