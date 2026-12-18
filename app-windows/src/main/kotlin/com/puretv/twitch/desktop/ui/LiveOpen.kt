package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr

/**
 * What opening a live channel from a list does: go straight to the stream, or to the
 * channel's page first. Saved by [key]; the default is [WATCH].
 */
enum class LiveOpen(val key: String, private val labelKey: Str) {
    WATCH("watch", Str.LiveOpenWatch),
    PAGE("page", Str.LiveOpenPage),
    ;

    val label: String get() = tr(labelKey)

    companion object {
        /** Anything unknown (or missing) is [WATCH]. */
        fun parse(raw: String?): LiveOpen = entries.firstOrNull { it.key == raw } ?: WATCH
    }
}
