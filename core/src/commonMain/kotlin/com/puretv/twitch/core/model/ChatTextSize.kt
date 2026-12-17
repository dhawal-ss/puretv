package com.puretv.twitch.core.model

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import kotlin.math.abs

/**
 * Chat text size presets. Stored in [AppSettings.chatFontSize] as the base text
 * size in sp, so older settings files (always 14) read as [DEFAULT]. Apps apply
 * [scale] to the whole chat column, so emotes and badges grow with the text.
 */
enum class ChatTextSize(private val labelKey: Str, val sp: Float) {
    SMALL(Str.TextSizeSmall, 12f),
    DEFAULT(Str.TextSizeDefault, 14f),
    LARGE(Str.TextSizeLarge, 16f),
    LARGER(Str.TextSizeLarger, 19f),
    HUGE(Str.TextSizeHuge, 22f),
    ;

    val label: String get() = tr(labelKey)


    val scale: Float get() = sp / DEFAULT.sp

    companion object {
        /** The preset closest to a stored size. */
        fun from(sp: Float): ChatTextSize = entries.minBy { abs(it.sp - sp) }
    }
}
