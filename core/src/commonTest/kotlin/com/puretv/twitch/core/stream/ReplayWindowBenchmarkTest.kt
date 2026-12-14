package com.puretv.twitch.core.stream

import com.puretv.twitch.core.emotes.ResolvedEmote
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.EmoteProvider
import com.puretv.twitch.core.model.MessagePart
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * Micro-benchmark: the cost of one replay tick must not grow with how much chat is
 * loaded. Before the cursor/caching rewrite a tick filtered and sorted the whole
 * history and re-tokenized 200 rows, so 50k loaded comments made every tick about
 * fifty times dearer than 1k. Timing on shared CI hardware is noisy, so the bound
 * is generous: it catches a return to O(history), not a few percent.
 */
class ReplayWindowBenchmarkTest {
    private val index = mapOf(
        "catJAM" to ResolvedEmote("catJAM", "u/catJAM", animated = false, provider = EmoteProvider.SEVENTV, zeroWidth = false),
        "KEKW" to ResolvedEmote("KEKW", "u/KEKW", animated = false, provider = EmoteProvider.BTTV, zeroWidth = false),
    )

    // Ten comments a second, like a busy channel.
    private fun comments(n: Int) = List(n) { i ->
        val text = "message $i catJAM some words KEKW"
        ReplayComment(
            offsetSeconds = i / 10,
            message = ChatMessage("c$i", "", "u", "u", "", text, listOf(MessagePart.Text(text)), emptyList(), 0, false, false, false),
        )
    }

    /** Nanoseconds per tick, ticking a second at a time from the start through [ticks] seconds. */
    private fun perTick(history: Int, ticks: Int): Double {
        val w = ReplayWindow()
        // Load in pages, as the comments API delivers them.
        comments(history).chunked(100).forEach { w.buffer.add(it) }
        // Warm up the JIT on a throwaway window first.
        ReplayWindow().apply { buffer.add(comments(2_000)) }.let { warm -> for (s in 0L until 200L) warm.at(s, index) }
        val mark = TimeSource.Monotonic.markNow()
        for (s in 0L until ticks.toLong()) w.at(s, index)
        return mark.elapsedNow().inWholeNanoseconds.toDouble() / ticks
    }

    @Test
    fun tickCostDoesNotGrowWithHistory() {
        val ticks = 100
        // Repeat and keep the best run, which is the least disturbed by GC and scheduling.
        val small = (1..5).minOf { perTick(history = 1_000, ticks = ticks) }
        val large = (1..5).minOf { perTick(history = 50_000, ticks = ticks) }
        println("ReplayWindow per tick: 1k comments ${(small / 1000).format()} us, 50k comments ${(large / 1000).format()} us")
        assertTrue(
            large < small * 4 + 200_000,
            "a tick with 50k comments loaded (${large}ns) should cost about the same as with 1k (${small}ns)",
        )
    }

    @Test
    fun aWholeVodOfChatStaysBoundedInMemory() {
        val w = ReplayWindow()
        comments(50_000).chunked(100).forEach { w.buffer.add(it) }
        for (s in 0L..5_000L) w.at(s, index)
        assertTrue(w.buffer.size <= 400, "only the newest due comments are kept behind the playhead, kept ${w.buffer.size}")
    }

    private fun Double.format(): String = (kotlin.math.round(this * 10) / 10).toString()
}
