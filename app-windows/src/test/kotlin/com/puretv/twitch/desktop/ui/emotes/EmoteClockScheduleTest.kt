package com.puretv.twitch.desktop.ui.emotes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The emote clock sleeps until the next frame change of any emote on screen. These pin the
 * arithmetic it relies on, and count how often it now moves against the old fixed 50 Hz.
 */
class EmoteClockScheduleTest {
    @Test fun nextChangeIsWhenTheShownFrameEnds() {
        val t = FrameTimeline(listOf(100, 50, 100))
        assertEquals(100, t.nextChangeAfter(0))
        assertEquals(100, t.nextChangeAfter(99))
        assertEquals(150, t.nextChangeAfter(100))
        assertEquals(250, t.nextChangeAfter(150))
        // Second loop: absolute time, not time within the loop.
        assertEquals(350, t.nextChangeAfter(260))
    }

    @Test fun aStillNeverChanges() {
        assertEquals(Long.MAX_VALUE, FrameTimeline(listOf(100)).nextChangeAfter(5))
        assertEquals(Long.MAX_VALUE, FrameTimeline(emptyList()).nextChangeAfter(5))
        assertEquals(Long.MAX_VALUE, nextFrameChange(0, listOf(FrameTimeline(listOf(80)))))
        assertEquals(Long.MAX_VALUE, nextFrameChange(0, emptyList()))
    }

    @Test fun theEarliestEmoteWins() {
        val slow = FrameTimeline(listOf(100, 100))
        val fast = FrameTimeline(listOf(30, 30, 30))
        assertEquals(30, nextFrameChange(0, listOf(slow, fast)))
        assertEquals(90, nextFrameChange(60, listOf(slow, fast)))
        assertEquals(100, nextFrameChange(95, listOf(slow, fast)))
    }

    @Test fun theClockOnlyMovesWhenAFrameChanges() {
        // A typical chat: a few emotes at 50 to 100 ms a frame.
        val timelines = listOf(
            FrameTimeline(List(10) { 100 }),
            FrameTimeline(List(8) { 60 }),
            FrameTimeline(List(12) { 50 }),
        )
        val ticks = ticksInOneSecond(timelines)
        // The old clock ticked 50 times a second whatever the emotes showed.
        assertTrue(ticks < 50, "ticks: $ticks")
        // And every tick showed a new frame of at least one emote.
        var shown = 0L
        var t = 0L
        repeat(ticks) {
            t = maxOf(nextFrameChange(shown, timelines), shown + EmoteClock.MIN_TICK_MS)
            assertTrue(timelines.any { it.indexAt(t) != it.indexAt(shown) })
            shown = t
        }
    }

    @Test fun oneSlowEmoteTicksTenTimesASecond() {
        assertEquals(10, ticksInOneSecond(listOf(FrameTimeline(List(4) { 100 }))))
    }

    private fun ticksInOneSecond(timelines: List<FrameTimeline>): Int {
        var shown = 0L
        var ticks = 0
        while (true) {
            val next = maxOf(nextFrameChange(shown, timelines), shown + EmoteClock.MIN_TICK_MS)
            if (next > 1_000) return ticks
            shown = next
            ticks++
        }
    }
}
