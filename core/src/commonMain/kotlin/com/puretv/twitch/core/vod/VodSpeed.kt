package com.puretv.twitch.core.vod

import com.puretv.twitch.core.i18n.LocaleFormat
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Playback speeds offered for past broadcasts. Live streams never use these:
 * there the player nudges its own speed to hold the latency target, and a
 * viewer-set speed would fight it.
 */
object VodSpeed {
    const val NORMAL = 1f
    val OPTIONS: List<Float> = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

    /** The nearest offered speed, so a hand-edited or out-of-range value can't reach the player. */
    fun coerce(speed: Float): Float =
        if (speed.isNaN()) NORMAL else OPTIONS.minBy { abs(it - speed) }

    /** "Normal", "0.5x", "1.25x". */
    fun label(speed: Float): String {
        val s = coerce(speed)
        if (s == NORMAL) return tr(Str.SpeedNormal)
        val hundredths = (s * 100).roundToInt()
        // The decimal mark follows the language ("1,25x" in most of Europe).
        val text = when {
            hundredths % 100 == 0 -> "${hundredths / 100}"
            hundredths % 10 == 0 -> LocaleFormat.decimal(hundredths / 100.0, 1)
            else -> LocaleFormat.decimal(hundredths / 100.0, 2)
        }
        return "${text}x"

    }
}
