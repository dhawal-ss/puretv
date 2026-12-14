package com.puretv.twitch.core.stream

import com.puretv.twitch.core.emotes.ResolvedEmote
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.EmoteProvider
import com.puretv.twitch.core.model.MessagePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ReplayBufferTest {
    private fun c(id: String, off: Int, text: String = "m") = ReplayComment(
        offsetSeconds = off,
        message = ChatMessage(id, "", "u", "u", "", text, listOf(MessagePart.Text(text)), emptyList(), 0, false, false, false),
    )

    @Test fun dueFiltersAndSorts() {
        val b = ReplayBuffer()
        b.add(listOf(c("a", 40), c("b", 10), c("c", 100)))
        assertEquals(listOf("b", "a"), b.due(50).map { it.message.id })
    }

    @Test fun addDedupesById() {
        val b = ReplayBuffer()
        b.add(listOf(c("a", 10)))
        b.add(listOf(c("a", 10), c("b", 20)))
        assertEquals(2, b.due(100).size)
        assertEquals(20, b.maxOffsetSeconds)
    }

    @Test fun resetClears() {
        val b = ReplayBuffer()
        b.add(listOf(c("a", 10)))
        b.reset()
        assertEquals(0, b.due(100).size)
    }

    @Test fun sameOffsetKeepsArrivalOrder() {
        val b = ReplayBuffer()
        b.add(listOf(c("a", 5), c("b", 5)))
        b.add(listOf(c("c", 5)))
        assertEquals(listOf("a", "b", "c"), b.due(5).map { it.message.id })
    }

    @Test fun aLatePageAmongDueCommentsKeepsTheCursorRight() {
        val b = ReplayBuffer()
        b.add(listOf(c("a", 10), c("c", 30)))
        assertEquals(listOf("a"), b.due(20).map { it.message.id })
        b.add(listOf(c("b", 15)))
        assertEquals(listOf("a", "b"), b.due(20).map { it.message.id })
        assertEquals(listOf("a", "b", "c"), b.due(30).map { it.message.id })
        // And back again, which takes the binary search.
        assertEquals(listOf("a"), b.due(12).map { it.message.id })
    }

    @Test fun dueTailReturnsOnlyTheNewest() {
        val b = ReplayBuffer()
        b.add((1..10).map { c("m$it", it) })
        assertEquals(listOf("m8", "m9", "m10"), b.dueTail(10, 3).map { it.message.id })
    }

    @Test fun dropBehindForgetsOldCommentsAndDoesNotTakeThemBack() {
        val b = ReplayBuffer()
        b.add((1..10).map { c("m$it", it) })
        b.dueTail(8, 3)
        b.dropBehind(3)
        assertEquals(listOf("m6", "m7", "m8"), b.due(8).map { it.message.id })
        // A page overlapping the dropped stretch doesn't resurrect it.
        b.add(listOf(c("m2", 2), c("m11", 11)))
        assertEquals(listOf("m6", "m7", "m8", "m9", "m10", "m11"), b.due(11).map { it.message.id })
    }

    @Test fun windowKeepsTheSameInstancesAcrossTicks() {
        val w = ReplayWindow(maxVisible = 3)
        w.buffer.add((1..5).map { c("m$it", it) })
        val first = w.at(3, emptyMap())
        assertSame(first, w.at(3, emptyMap()), "an unchanged tick republishes the same list")
        val next = w.at(4, emptyMap())
        assertNotSame(first, next)
        assertSame(first[1], next[0])
        assertSame(first[2], next[1])
    }

    @Test fun windowTokenizesEachCommentOnceUntilTheIndexChanges() {
        var calls = 0
        val w = ReplayWindow(maxVisible = 3) { parts, index -> calls++; com.puretv.twitch.core.emotes.applyThirdPartyEmotes(parts, index) }
        w.buffer.add((1..6).map { c("m$it", it, "hi catJAM") })
        val index = mapOf("catJAM" to ResolvedEmote("catJAM", "u/catJAM", animated = false, provider = EmoteProvider.SEVENTV, zeroWidth = false))
        for (sec in 1L..6L) w.at(sec, index)
        assertEquals(6, calls, "every comment is tokenized once as it enters the window")
        val shown = w.at(6, index)
        assertTrue(shown.all { it.parsedParts.last() is MessagePart.ThirdPartyEmote })
        // A new index (even an equal one) re-tokenizes only what is on screen.
        w.at(6, HashMap(index))
        assertEquals(9, calls)
    }
}
