package com.puretv.twitch.desktop.ui

import androidx.compose.runtime.mutableStateOf
import com.puretv.twitch.core.i18n.AppLanguage
import com.puretv.twitch.core.i18n.L10n
import com.puretv.twitch.core.i18n.LanguageSetting

/**
 * The UI language as Compose state. Every `tr(...)` reads it through [L10n], so a
 * change in Settings recomposes whatever shows text, in every window, at once and
 * without a restart. A plain field would leave screens in the old language until
 * something else made them redraw.
 */
object UiLanguage {
    private val current = mutableStateOf(AppLanguage.ENGLISH)

    /** Called once at startup, before the first window, with the saved setting. */
    fun install(setting: String) {
        current.value = LanguageSetting.resolve(setting)
        L10n.install { current.value }
    }

    fun apply(setting: String) {
        val next = LanguageSetting.resolve(setting)
        if (current.value != next) current.value = next
    }
}
