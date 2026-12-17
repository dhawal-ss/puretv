package com.puretv.twitch.core.i18n

import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

// The display category, not the format one: on Windows the two can differ (an
// English UI with German number formats), and the UI language is what we follow.
actual fun systemLanguageTags(): List<String> =
    listOf(Locale.getDefault(Locale.Category.DISPLAY).toLanguageTag(), Locale.getDefault().toLanguageTag())

internal actual fun platformFormatInteger(value: Long, languageTag: String): String =
    spaces(NumberFormat.getIntegerInstance(Locale.forLanguageTag(languageTag)).format(value))

internal actual fun platformFormatDecimal(value: Double, fractionDigits: Int, languageTag: String): String =
    spaces(
        NumberFormat.getNumberInstance(Locale.forLanguageTag(languageTag)).apply {
            minimumFractionDigits = fractionDigits
            maximumFractionDigits = fractionDigits
        }.format(value),
    )

internal actual fun platformFormatDate(epochMs: Long, withYear: Boolean, languageTag: String): String {
    val locale = Locale.forLanguageTag(languageTag)
    val date = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()
    val formatter = if (withYear) {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    } else {
        DateTimeFormatter.ofPattern(if (languageTag.startsWith("en")) "MMM d" else "d MMM", locale)
    }
    return spaces(formatter.format(date))
}

// French groups thousands with a narrow no-break space and newer JDKs put one
// before AM/PM. Not every bundled font has that glyph, so use the ordinary
// no-break space, which every font has and which still never wraps.
private fun spaces(s: String): String = s.replace('\u202F', '\u00A0')

internal actual fun platformParseIsoMillis(iso: String): Long? =
    runCatching { Instant.parse(iso.trim()).toEpochMilli() }.getOrNull()
