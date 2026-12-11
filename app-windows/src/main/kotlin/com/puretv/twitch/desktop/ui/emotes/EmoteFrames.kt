package com.puretv.twitch.desktop.ui.emotes

import androidx.compose.ui.graphics.ImageBitmap
import org.jetbrains.skia.Image

/**
 * Decoded animated emote: one ImageBitmap per frame plus each frame's display duration.
 *
 * Each ImageBitmap is backed by a native (off-heap) skia [Image]; we keep those handles in
 * [nativeImages] so [EmoteFrameCache] can free them deterministically on eviction via [close].
 * Without that, the JVM only reclaims them when HEAP pressure eventually runs their Cleaner —
 * and GC is driven by heap, not native, pressure, so a long chat session of distinct animated
 * emotes bloats native memory unbounded (audit P0-5 / "worse the longer chat runs").
 */
class AnimatedEmoteFrames(
    val frames: List<ImageBitmap>,
    val durationsMs: List<Int>,
    private val nativeImages: List<Image> = emptyList(),
    /**
     * The emote's own size, before [frames] were scaled down to save memory. Layout uses
     * it, so the animated emote takes exactly the box the static one (loaded at full size
     * by Coil) had, with no reflow and no shrinking on very high-DPI screens.
     */
    val width: Int = frames.firstOrNull()?.width ?: 0,
    val height: Int = frames.firstOrNull()?.height ?: 0,
) {
    /** Off-heap pixel bytes held by [frames]; the cache budgets by this. */
    val byteSize: Long = frames.sumOf { it.width.toLong() * it.height * 4 }

    /** One timeline per decoded emote, shared by every copy on screen (the clock counts each once). */
    val timeline: FrameTimeline by lazy { FrameTimeline(durationsMs) }

    @Volatile private var closed = false

    /** Visible for tests: whether [close] has freed the native handles. */
    internal val isClosed: Boolean get() = closed

    /**
     * Free the off-heap pixel memory. MUST only be called once no composable still renders
     * these frames — the ImageBitmaps wrap these Images directly, so closing one that is still
     * being drawn is a use-after-free. The cache gates this behind a reference count. Idempotent.
     */
    fun close() {
        if (closed) return
        closed = true
        nativeImages.forEach { runCatching { it.close() } }
    }
}

/**
 * How long a frame really shows. GIFs that ask for 10 ms or less (often 0, from old
 * encoders) are played at 100 ms, as browsers do; taking them literally makes those
 * emotes race, and a 0 would never advance at all.
 */
fun normalizeFrameDuration(ms: Int): Int = if (ms <= 10) 100 else ms

/** Frame index to show at [elapsedMs] given per-frame [durationsMs], looping. */
fun frameIndexAt(elapsedMs: Long, durationsMs: List<Int>): Int = FrameTimeline(durationsMs).indexAt(elapsedMs)

/**
 * [frameIndexAt] with the running totals worked out once, so finding the frame on every
 * draw allocates nothing and is a binary search.
 */
class FrameTimeline(durationsMs: List<Int>) {
    // ends[i] = when frame i stops showing, from the start of the loop.
    private val ends = LongArray(durationsMs.size)
    private val total: Long

    init {
        var sum = 0L
        durationsMs.forEachIndexed { i, d ->
            sum += normalizeFrameDuration(d)
            ends[i] = sum
        }
        total = sum
    }

    fun indexAt(elapsedMs: Long): Int {
        if (ends.size <= 1 || total <= 0) return 0
        val t = Math.floorMod(elapsedMs, total)
        // The first frame that ends after t.
        var lo = 0
        var hi = ends.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (ends[mid] > t) hi = mid else lo = mid + 1
        }
        return lo
    }

    /**
     * When the frame shown at [elapsedMs] stops showing, on the same clock: always later than
     * [elapsedMs], or [Long.MAX_VALUE] for a still (one frame never changes).
     */
    fun nextChangeAfter(elapsedMs: Long): Long {
        if (ends.size <= 1 || total <= 0) return Long.MAX_VALUE
        val t = Math.floorMod(elapsedMs, total)
        return elapsedMs - t + ends[indexAt(elapsedMs)]
    }
}

/**
 * The earliest time after [shownMs] at which any of [timelines] shows a different frame, or
 * [Long.MAX_VALUE] when none of them ever will.
 */
fun nextFrameChange(shownMs: Long, timelines: Iterable<FrameTimeline>): Long {
    var next = Long.MAX_VALUE
    for (timeline in timelines) next = minOf(next, timeline.nextChangeAfter(shownMs))
    return next
}
