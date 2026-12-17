package com.puretv.twitch.core.i18n

/** The device's preferred UI languages, most preferred first, as BCP 47 tags. */
expect fun systemLanguageTags(): List<String>

internal expect fun platformFormatInteger(value: Long, languageTag: String): String

internal expect fun platformFormatDecimal(value: Double, fractionDigits: Int, languageTag: String): String

internal expect fun platformFormatDate(epochMs: Long, withYear: Boolean, languageTag: String): String

internal expect fun platformParseIsoMillis(iso: String): Long?

/**
 * Numbers and dates in the current UI language, so "12.3K", "1,234" and "Mar 5"
 * become "12,3 mil", "1.234" and "5 mar" where that is how the language writes
 * them. Everything takes an explicit [language] for tests and defaults to the
 * current one.
 */
object LocaleFormat {
    fun integer(value: Long, language: AppLanguage = L10n.language): String =
        if (language == AppLanguage.ENGLISH && value in 0..999) value.toString()
        else platformFormatInteger(value, language.tag)

    /** [value] with exactly [fractionDigits] decimals in the language's notation ("1.5" / "1,5"). */
    fun decimal(value: Double, fractionDigits: Int, language: AppLanguage = L10n.language): String =
        platformFormatDecimal(value, fractionDigits, language.tag)

    /**
     * A short count for tiles and badges: 947, 12.3K, 1.2M (English), with one
     * decimal below 100 of a unit and none above, and no ".0". [truncate] cuts
     * instead of rounding, for the places that always have (so 12,399 stays
     * "12.3K" there).
     */
    fun compact(value: Long, language: AppLanguage = L10n.language, truncate: Boolean = false): String {
        if (value < 1_000) return integer(value.coerceAtLeast(0), language)
        val (scaled, key) = if (value >= 1_000_000) value / 1_000_000.0 to Str.CompactMillions else value / 1_000.0 to Str.CompactThousands
        val tenths = if (truncate) (scaled * 10).toLong() else kotlin.math.round(scaled * 10).toLong()
        val number = when {
            tenths >= 1_000 -> integer(tenths / 10, language)
            tenths % 10 == 0L -> integer(tenths / 10, language)
            else -> decimal(tenths / 10.0, 1, language)
        }
        return trIn(language, key, "n" to number)
    }

    /** A calendar date such as "Mar 5, 2024" / "5 mar 2024"; [withYear] false drops the year. */
    fun date(epochMs: Long, withYear: Boolean = true, language: AppLanguage = L10n.language): String =
        platformFormatDate(epochMs, withYear, language.tag)

    /** An ISO 8601 instant from Helix ("2024-03-05T18:00:00Z") as [date]; the raw day if it won't parse. */
    fun isoDate(iso: String, language: AppLanguage = L10n.language): String =
        platformParseIsoMillis(iso)?.let { date(it, language = language) } ?: iso.take(10)

    /**
     * Twitch's broadcaster type ("partner", "affiliate") as a word in the UI
     * language; anything else is shown as Twitch sent it, capitalised.
     */
    fun broadcasterType(raw: String, language: AppLanguage = L10n.language): String = when (raw.trim().lowercase()) {
        "partner" -> trIn(language, Str.BroadcasterPartner)
        "affiliate" -> trIn(language, Str.BroadcasterAffiliate)
        else -> raw.replaceFirstChar { it.uppercaseChar() }
    }
}
