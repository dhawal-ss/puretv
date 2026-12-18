package com.puretv.twitch.desktop.ui.chat

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.ui.PlayerMode
import java.awt.Rectangle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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

    /** The widest chat may float over a video [videoWidth] wide: half of it, inside the usual limits. */
    fun overlayMaxWidth(videoWidth: Int, margin: Int): Float =
        max(MIN_W, min(MAX_W, videoWidth / 2f - margin))

    /**
     * Chat over the [video] rectangle (screen units, which are dp here): along its right edge,
     * [margin] in from it, [widthDp] wide within [overlayMaxWidth]. Null when the video is too
     * small to hold it.
     */
    fun overlayRect(video: Rectangle, widthDp: Float, margin: Int): Rectangle? {
        if (video.width < MIN_W + 2 * margin || video.height < 4 * margin + MIN_OVERLAY_H) return null
        val w = min(widthDp.coerceIn(MIN_W, overlayMaxWidth(video.width, margin)), (video.width - 2 * margin).toFloat()).toInt()
        return Rectangle(video.x + video.width - w - margin, video.y + margin, w, video.height - 2 * margin)
    }

    /**
     * What the floating controls cover when chat is over the video: the video left of [chat]
     * and a [gap] before it, so the two see-through windows never overlap and never fight
     * over clicks. All of the video when there is no chat over it.
     */
    fun controlsRect(video: Rectangle, chat: Rectangle?, gap: Int): Rectangle {
        if (chat == null) return video
        val width = (chat.x - gap - video.x).coerceAtLeast(1)
        return Rectangle(video.x, video.y, width, video.height)
    }

    /** The shortest video chat still floats over. */
    private const val MIN_OVERLAY_H = 200
}
