package com.puretv.twitch.android.player

import kotlin.math.roundToInt

/**
 * The arithmetic behind the player's touch gestures, kept free of Android and
 * Compose so it is unit tested: how far a swipe moves brightness or volume, how
 * that lands on the device's volume steps, and how repeated taps add up to one
 * longer skip on a past broadcast.
 */
internal object SwipeLevels {
    /** Brightness never goes fully black: a 0 override makes some panels switch off. */
    const val MIN_BRIGHTNESS = 0.01f

    /**
     * The level after dragging [dragPx] (positive is down, as touch reports it)
     * from [startLevel], where dragging the whole [spanPx] covers the full range.
     */
    fun levelAfterDrag(startLevel: Float, dragPx: Float, spanPx: Float): Float {
        if (spanPx <= 0f) return startLevel.coerceIn(0f, 1f)
        return (startLevel - dragPx / spanPx).coerceIn(0f, 1f)
    }

    /** The volume step nearest [level], between the stream's [minIndex] and [maxIndex]. */
    fun volumeIndex(level: Float, minIndex: Int, maxIndex: Int): Int {
        if (maxIndex <= minIndex) return minIndex
        return (minIndex + level.coerceIn(0f, 1f) * (maxIndex - minIndex)).roundToInt().coerceIn(minIndex, maxIndex)
    }

    /** Where [index] sits between [minIndex] and [maxIndex], 0 to 1. */
    fun volumeLevel(index: Int, minIndex: Int, maxIndex: Int): Float {
        if (maxIndex <= minIndex) return 0f
        return ((index - minIndex).toFloat() / (maxIndex - minIndex)).coerceIn(0f, 1f)
    }

    /**
     * The system brightness setting (0..255 on almost every device) as a window
     * brightness. A few panels report a larger range; those just start at full.
     */
    fun brightnessFromSystem(setting: Int): Float = (setting / 255f).coerceIn(MIN_BRIGHTNESS, 1f)
}

/** Which third of the picture a tap landed in. */
internal enum class TapZone { Back, Middle, Forward }

internal fun tapZoneOf(x: Float, width: Float): TapZone = when {
    width <= 0f -> TapZone.Middle
    x < width / 3f -> TapZone.Back
    x > width * 2f / 3f -> TapZone.Forward
    else -> TapZone.Middle
}

/**
 * One run of skip taps on a side of the picture: a double tap starts it, and each
 * further tap on either side within [DoubleTapSeek.BURST_WINDOW_MS] of the last
 * skips another 10 seconds at once, so four quick taps skip 30 seconds, not 20.
 * [totalMs] is what the indicator shows ("30 seconds").
 */
internal data class SeekBurst(val zone: TapZone, val totalMs: Long, val lastTapAtMs: Long)

internal object DoubleTapSeek {
    const val SKIP_MS = 10_000L
    const val BURST_WINDOW_MS = 750L

    /** What a tap did: the burst to show now (null when none) and how far to seek. */
    data class Step(val burst: SeekBurst?, val seekByMs: Long)

    /** True while [burst] is still taking single taps at [nowMs]. */
    fun isActive(burst: SeekBurst?, nowMs: Long): Boolean =
        burst != null && nowMs - burst.lastTapAtMs <= BURST_WINDOW_MS

    /**
     * A single tap during an active burst: skips again at once, adding to the
     * total on the same side and starting afresh on the other. The middle third
     * ends the burst without seeking. Null when no burst is running, so the
     * caller treats the tap as an ordinary one (show or hide the controls).
     */
    fun continueBurst(burst: SeekBurst?, zone: TapZone, nowMs: Long): Step? {
        if (burst == null || !isActive(burst, nowMs)) return null
        return when (zone) {
            TapZone.Middle -> Step(burst = null, seekByMs = 0L)
            burst.zone -> Step(burst.copy(totalMs = burst.totalMs + SKIP_MS, lastTapAtMs = nowMs), signed(zone))
            else -> Step(SeekBurst(zone, SKIP_MS, nowMs), signed(zone))
        }
    }

    /** A double tap: starts a burst on either side; null in the middle third. */
    fun startBurst(zone: TapZone, nowMs: Long): Step? =
        if (zone == TapZone.Middle) null else Step(SeekBurst(zone, SKIP_MS, nowMs), signed(zone))

    private fun signed(zone: TapZone): Long = if (zone == TapZone.Back) -SKIP_MS else SKIP_MS
}
