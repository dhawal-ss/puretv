package com.puretv.twitch.core.vod

import com.puretv.twitch.core.model.MutedSegment

/** Part of a seek bar, as fractions of the video's length (0 = start, 1 = end). */
data class BarStretch(val start: Float, val end: Float)

/**
 * Where a VOD's audio was muted for copyright (Helix `muted_segments`), as seek bar
 * marks. Display only: the muted audio is gone from Twitch's copy and nothing here
 * tries to get it back. Shared so every app marks the same stretches.
 */
object MutedStretches {
    /**
     * The muted stretches of a [durationMs] video as bar fractions, sorted, with
     * overlapping or touching ones merged and each at least [minFraction] wide so
     * a 30-second mute on a ten-hour video still shows.
     */
    fun onBar(segments: List<MutedSegment>, durationMs: Long, minFraction: Float = 0.004f): List<BarStretch> {
        if (durationMs <= 0 || segments.isEmpty()) return emptyList()
        val duration = durationMs.toDouble()
        val raw = segments
            .filter { it.durationSeconds > 0 }
            .map { seg ->
                val start = (seg.offsetSeconds * 1000.0 / duration).coerceIn(0.0, 1.0).toFloat()
                val end = ((seg.offsetSeconds + seg.durationSeconds) * 1000.0 / duration).coerceIn(0.0, 1.0).toFloat()
                widen(start, end, minFraction)
            }
            .filter { it.end > it.start }
            .sortedBy { it.start }
        val merged = ArrayList<BarStretch>(raw.size)
        for (s in raw) {
            val last = merged.lastOrNull()
            if (last != null && s.start <= last.end) merged[merged.lastIndex] = BarStretch(last.start, maxOf(last.end, s.end))
            else merged += s
        }
        return merged
    }

    /** True when [positionMs] is inside a muted stretch. */
    fun isMuted(segments: List<MutedSegment>, positionMs: Long): Boolean {
        val sec = positionMs / 1000
        return segments.any { sec >= it.offsetSeconds && sec < it.offsetSeconds + it.durationSeconds }
    }

    private fun widen(start: Float, end: Float, min: Float): BarStretch {
        if (end - start >= min) return BarStretch(start, end)
        val mid = (start + end) / 2
        val lo = (mid - min / 2).coerceAtLeast(0f)
        return BarStretch(lo, (lo + min).coerceAtMost(1f))
    }
}
