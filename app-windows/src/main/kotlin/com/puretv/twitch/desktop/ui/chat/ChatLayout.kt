package com.puretv.twitch.desktop.ui.chat

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * How wide the chat column is and how far it may be dragged. Pure, so it is tested.
 *
 * Widths are in dp. Chat never gets narrower than [MIN_W] or wider than [MAX_W], and as long
 * as there is room it leaves the video at least [MIN_VIDEO_W].
 */
object ChatLayout {
    const val MIN_W = 260f
    const val MAX_W = 600f

    /** Twitch's own chat column; also what a double click on the handle goes back to. */
    const val DEFAULT_W = 340f

    /** The narrowest the video may get from chat being widened. */
    const val MIN_VIDEO_W = 480f

    /** A drag that ends this close to [DEFAULT_W] lands on it, so the default is easy to find again. */
    const val SNAP_DP = 10f

    /** A saved width from a settings file, made safe: anything odd loads as the default. */
    fun sanitize(saved: Float): Float = if (saved.isFinite()) saved.coerceIn(MIN_W, MAX_W) else DEFAULT_W

    /** The widest chat may be when [availableDp] is shared between it and the video. */
    fun maxWidth(availableDp: Float): Float = max(MIN_W, min(MAX_W, availableDp - MIN_VIDEO_W))

    /** The width chat gets for [requested] with [availableDp] to share: never past what is there at all. */
    fun clampWidth(requested: Float, availableDp: Float): Float =
        min(requested.coerceIn(MIN_W, maxWidth(availableDp)), max(0f, availableDp))

    /** Where a drag of [deltaDp] (positive widens) from [current] lands, held inside [MIN_W] and [maxDp]. */
    fun dragTo(current: Float, deltaDp: Float, maxDp: Float): Float =
        (current + deltaDp).coerceIn(MIN_W, max(MIN_W, min(MAX_W, maxDp)))

    /** The width a drag ending at [w] keeps. */
    fun snap(w: Float): Float = if (abs(w - DEFAULT_W) < SNAP_DP) DEFAULT_W else w
}
