package com.puretv.twitch.core.i18n

/**
 * The languages PureTV ships. [tag] is the BCP 47 tag used for number and date
 * formatting and stored in settings; [nativeName] is how the language names
 * itself, which is what a language picker should show regardless of the
 * language the rest of the UI is currently in.
 */
enum class AppLanguage(val tag: String, val nativeName: String) {
    ENGLISH("en", "English"),
    SPANISH("es", "Español"),
    PORTUGUESE_BR("pt-BR", "Português (Brasil)"),
    GERMAN("de", "Deutsch"),
    FRENCH("fr", "Français"),
    ITALIAN("it", "Italiano"),
    ;

    /**
     * CLDR's cardinal "one" category, which is all these languages need. French and
     * Brazilian Portuguese put 0 in "one" ("0 spectateur", "0 espectador"); the rest
     * only 1. Fractions never reach here: counts are whole numbers.
     */
    fun isOne(count: Long): Boolean = when (this) {
        FRENCH, PORTUGUESE_BR -> count == 0L || count == 1L
        else -> count == 1L
    }

    companion object {
        fun fromTag(tag: String?): AppLanguage? =
            if (tag.isNullOrBlank()) null else entries.firstOrNull { it.tag.equals(tag.trim(), ignoreCase = true) }

        /**
         * The first supported language in the user's ordered preferences, matched on
         * the primary subtag so "es-MX", "de-AT" or "pt-PT" still land on Spanish,
         * German and Portuguese. Anything unsupported falls back to English rather
         * than to a half-understood neighbour.
         */
        fun resolve(preferredTags: List<String>): AppLanguage {
            for (raw in preferredTags) {
                val primary = raw.trim().replace('_', '-').substringBefore('-').lowercase()
                val match = when (primary) {
                    "en" -> ENGLISH
                    "es" -> SPANISH
                    "pt" -> PORTUGUESE_BR
                    "de" -> GERMAN
                    "fr" -> FRENCH
                    "it" -> ITALIAN
                    else -> null
                }
                if (match != null) return match
            }
            return ENGLISH
        }
    }
}

/**
 * The stored Language setting: either [SYSTEM] (follow the device) or one of
 * [AppLanguage.tag]. Kept as a plain string so each app's settings store can hold
 * it without knowing about the enum, and so an unknown value from a newer build
 * reads back as "follow the system".
 */
object LanguageSetting {
    const val SYSTEM = "system"

    /** The setting values a picker offers, in order: system first, then each language. */
    val choices: List<String> = listOf(SYSTEM) + AppLanguage.entries.map { it.tag }

    fun resolve(setting: String?, systemTags: List<String> = systemLanguageTags()): AppLanguage =
        AppLanguage.fromTag(setting.takeUnless { it == SYSTEM }) ?: AppLanguage.resolve(systemTags)

    /** What a picker row shows for [setting]: the native name, or "System default". */
    fun label(setting: String): String =
        AppLanguage.fromTag(setting.takeUnless { it == SYSTEM })?.nativeName ?: tr(Str.LanguageSystemDefault)
}
