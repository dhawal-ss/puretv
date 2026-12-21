package com.puretv.twitch.desktop.ui.chat

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.ChatOverlayBounds
import com.puretv.twitch.desktop.ui.PlayerMode
import java.awt.Rectangle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Where chat sits on the stream screen. Saved by [key]. [OVER_VIDEO_IMMERSIVE] keeps chat
 * beside the video in the normal window and floats it over the picture in theater and
 * fullscreen.
 */
enum class ChatPlacement(val key: String, private val labelKey: Str) {
    SIDE("side", Str.ChatPlacementSide),
    OVER_VIDEO("overlay", Str.ChatPlacementOver),
    OVER_VIDEO_IMMERSIVE("overlay_immersive", Str.ChatPlacementOverTheater),
    ;

    val label: String get() = tr(labelKey)
    companion object {
        /** Anything unknown (or missing) is [SIDE]. */
        fun parse(raw: String?): ChatPlacement = entries.firstOrNull { it.key == raw } ?: SIDE
    }
}

/**
 * How wide the chat column is and how far it may be dragged. Pure, so it is tested.
 *
 * Widths are in dp. Chat never gets narrower than [MIN_W] or wider than [MAX_W], and as long
 * as there is room it leaves the video at least [MIN_VIDEO_W].
 */
object ChatLayout {
    const val MIN_W = 200f
    const val MAX_W = 600f

    /** Twitch's own chat column; also what a double click on the handle goes back to. */
    const val DEFAULT_W = 340f

    /** The narrowest the video may get from chat being widened. */
    const val MIN_VIDEO_W = 480f

    /** A drag that ends this close to [DEFAULT_W] lands on it, so the default is easy to find again. */
    const val SNAP_DP = 10f

    /** Where [widthDp] sits on a slider from [MIN_W] (0) to [MAX_W] (1). */
    fun sliderFraction(widthDp: Float): Float = ((widthDp - MIN_W) / (MAX_W - MIN_W)).coerceIn(0f, 1f)

    /** The width for a slider at [fraction], whole dp, landing on [DEFAULT_W] when it is within [SNAP_DP]. */
    fun widthForSlider(fraction: Float): Float {
        val w = (MIN_W + fraction.coerceIn(0f, 1f) * (MAX_W - MIN_W)).let { kotlin.math.round(it) }
        return if (kotlin.math.abs(w - DEFAULT_W) <= SNAP_DP) DEFAULT_W else w
    }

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

    // ── Chat over the video ─────────────────────────────────────────────────────

    /**
     * Whether chat floats over the video. Only where a see-through window can be laid over it
     * ([overlaySupported]); never in the mini player, which has no chat.
     */
    fun overVideo(placement: ChatPlacement, mode: PlayerMode, overlaySupported: Boolean): Boolean =
        overlaySupported && mode != PlayerMode.MINI && when (placement) {
            ChatPlacement.SIDE -> false
            ChatPlacement.OVER_VIDEO -> true
            ChatPlacement.OVER_VIDEO_IMMERSIVE -> mode != PlayerMode.DEFAULT
        }

    /** What the O key switches to: chat that is over the video goes beside it, and the other way. */
    fun toggled(overVideoNow: Boolean): ChatPlacement = if (overVideoNow) ChatPlacement.SIDE else ChatPlacement.OVER_VIDEO

    // All overlay geometry is relative to the player in dp, independent of monitor DPI.
    const val MIN_OVERLAY_W = 220
    const val MIN_OVERLAY_H = 240

    /** A smaller player only constrains what's shown. It never overwrites the saved size. */
    fun overlayRect(w: Int, h: Int, saved: ChatOverlayBounds?, initialWidth: Float): Rectangle {
        val width = (saved?.widthDp ?: sanitize(initialWidth).roundToInt()).coerceAtLeast(MIN_OVERLAY_W).coerceAtMost(w)
        val height = (saved?.heightDp ?: (h * 0.65f).roundToInt()).coerceAtLeast(MIN_OVERLAY_H).coerceAtMost(h)
        val x = if (saved == null) (w - width - 12).coerceAtLeast(0) else ((w - width) * saved.x).roundToInt()
        val y = ((h - height) * (saved?.y ?: 0.5f)).roundToInt()
        return Rectangle(x, y, width, height)
    }

    enum class Grip(val horizontal: Int, val vertical: Int) {
        MOVE(0, 0), LEFT(-1, 0), RIGHT(1, 0), TOP(0, -1), BOTTOM(0, 1),
        TOP_LEFT(-1, -1), TOP_RIGHT(1, -1), BOTTOM_LEFT(-1, 1), BOTTOM_RIGHT(1, 1),
    }

    /** Deltas are from pointer-down. Resizing keeps the opposite edge anchored. */
    fun dragOverlay(w: Int, h: Int, start: Rectangle, grip: Grip, dx: Int, dy: Int): Rectangle {
        if (grip == Grip.MOVE) return Rectangle(
            (start.x + dx).coerceIn(0, w - start.width),
            (start.y + dy).coerceIn(0, h - start.height),
            start.width, start.height,
        )
        val right = start.x + start.width
        val bottom = start.y + start.height
        val minW = min(w, MIN_OVERLAY_W)
        val minH = min(h, MIN_OVERLAY_H)
        val x = if (grip.horizontal < 0) (start.x + dx).coerceIn(0, right - minW) else start.x
        val y = if (grip.vertical < 0) (start.y + dy).coerceIn(0, bottom - minH) else start.y
        val endX = if (grip.horizontal > 0) (right + dx).coerceIn(x + minW, w) else right
        val endY = if (grip.vertical > 0) (bottom + dy).coerceIn(y + minH, h) else bottom
        return Rectangle(x, y, endX - x, endY - y)
    }

    fun saveOverlay(w: Int, h: Int, rect: Rectangle, previous: ChatOverlayBounds?, grip: Grip): ChatOverlayBounds {
        // Moving a large panel in a temporarily smaller window shouldn't shrink it.
        val width = if (grip.horizontal == 0 && previous != null) previous.widthDp else rect.width
        val height = if (grip.vertical == 0 && previous != null) previous.heightDp else rect.height
        return ChatOverlayBounds(
            if (w > rect.width) rect.x.toFloat() / (w - rect.width) else previous?.x ?: 1f,
            if (h > rect.height) rect.y.toFloat() / (h - rect.height) else previous?.y ?: 0.5f,
            width, height,
        )
    }
}
