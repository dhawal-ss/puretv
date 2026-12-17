package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.i18n.L10n
import com.puretv.twitch.core.i18n.LocaleFormat
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Compact count for display: 11_301_990 -> "11.3M", 12_400 -> "12.4K", 947 -> "947". */
fun formatCompact(n: Long): String = LocaleFormat.compact(n.coerceAtLeast(0))

private fun parseInstant(iso: String?): Instant? {
    if (iso.isNullOrBlank()) return null
    return runCatching { Instant.parse(iso) }.getOrNull()
}

/** Magnitude of account age for a tile value: "13 years", "1 year", "4 months", "New". "" if unparseable. */
fun accountAgeLabel(createdAtIso: String, now: Instant = Instant.now()): String {
    val created = parseInstant(createdAtIso) ?: return ""
    val days = ChronoUnit.DAYS.between(created, now)
    return when {
        days < 0 -> ""
        days < 30 -> tr(Str.AccountAgeNew)
        days < 365 -> trn(Str.CountMonths, (days / 30).toInt().coerceAtMost(11))
        else -> trn(Str.CountYears, (days / 365).toInt())
    }
}

/** 4-digit join year ("2012"), or null if unparseable. */
fun joinedYearLabel(createdAtIso: String): String? {
    val created = parseInstant(createdAtIso) ?: return null
    return created.atZone(java.time.ZoneOffset.UTC).year.toString()
}

/** Stream uptime: "2h 30m" / "15m". null if no start time or unparseable. */
fun uptimeLabel(startedAtIso: String?, now: Instant = Instant.now()): String? {
    val started = parseInstant(startedAtIso) ?: return null
    val secs = Duration.between(started, now).seconds
    if (secs < 0) return null
    val h = secs / 3600
    val m = (secs % 3600) / 60
    return if (h > 0) tr(Str.UptimeHoursMinutes, "h" to h.toString(), "m" to m.toString()) else tr(Str.UptimeMinutes, "m" to m.toString())
}

/**
 * A date with how long ago it was, for the chat user card: "12 Mar 2019 · 7 years".
 * The date is the viewer's local one, in their locale's medium style. Null if [iso]
 * does not parse.
 */
fun dateWithAgeLabel(
    iso: String,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
    // The UI language, not the JVM's: the date sits in a sentence in that language.
    locale: Locale = Locale.forLanguageTag(L10n.language.tag),
): String? {
    val date = parseInstant(iso)?.atZone(zone)?.toLocalDate() ?: return null
    val formatted = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    val age = Period.between(date, today)
    val ageText = when {
        age.isNegative -> tr(Str.TodayLower)
        age.years >= 1 -> trn(Str.CountYears, age.years)
        age.months >= 1 -> trn(Str.CountMonths, age.months)
        age.days >= 1 -> trn(Str.DurationDays, age.days)
        else -> tr(Str.TodayLower)
    }
    return "$formatted · $ageText"
}
