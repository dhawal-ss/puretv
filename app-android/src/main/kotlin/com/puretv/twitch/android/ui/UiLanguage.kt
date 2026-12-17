package com.puretv.twitch.android.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import com.puretv.twitch.core.i18n.AppLanguage
import com.puretv.twitch.core.i18n.L10n
import com.puretv.twitch.core.i18n.LanguageSetting

/**
 * The UI language as Compose state. Every `tr(...)` reads it through [L10n], so a
 * change in Settings redraws the open screens straight away, with no Activity
 * recreate (which would drop the player and the back stack).
 *
 * The setting itself lives in the encrypted settings store, which opens a moment
 * after the first frame; the last value is mirrored in a small plain preferences
 * file so a German UI doesn't flash English on every start.
 */
object UiLanguage {
    private const val CACHE = "ui_language"
    private const val KEY = "language"

    private val current = mutableStateOf(AppLanguage.ENGLISH)
    private var setting: String = LanguageSetting.SYSTEM

    fun install(context: Context) {
        setting = context.getSharedPreferences(CACHE, Context.MODE_PRIVATE).getString(KEY, null) ?: LanguageSetting.SYSTEM
        current.value = LanguageSetting.resolve(setting)
        L10n.install { current.value }
    }

    /** A new value from the settings store. Must run on the main thread (it writes Compose state). */
    fun apply(context: Context, value: String) {
        if (value != setting) {
            setting = value
            context.getSharedPreferences(CACHE, Context.MODE_PRIVATE).edit().putString(KEY, value).apply()
        }
        refresh()
    }

    /** Re-reads the system languages, for "System default" after the device language changed. */
    fun refresh() {
        val next = LanguageSetting.resolve(setting)
        if (current.value != next) current.value = next
    }
}
