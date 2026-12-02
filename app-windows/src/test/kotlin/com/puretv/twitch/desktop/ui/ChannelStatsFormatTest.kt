package com.puretv.twitch.desktop.ui

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChannelStatsFormatTest {
    private val now = Instant.parse("2026-06-15T12:00:00Z")

    @Test fun formatCompactBuckets() {
        assertEquals("947", formatCompact(947))
        assertEquals("1K", formatCompact(1_000))
        assertEquals("12.4K", formatCompact(12_400))
        assertEquals("11.3M", formatCompact(11_301_990))
        assertEquals("2M", formatCompact(2_000_000))
        assertEquals("0", formatCompact(0))
    }

    @Test fun accountAgeLabelBuckets() {
        assertEquals("13 years", accountAgeLabel("2012-11-03T15:50:32Z", now))
        assertEquals("4 months", accountAgeLabel("2026-02-01T00:00:00Z", now))
        // ~360 days: capped at "11 months" so it never reads "12 months" before rolling to "1 year".
        assertEquals("11 months", accountAgeLabel("2025-06-20T12:00:00Z", now))
        assertEquals("New", accountAgeLabel("2026-06-12T00:00:00Z", now))
        assertEquals("", accountAgeLabel("garbage", now))
    }

    @Test fun joinedYearLabelParses() {
        assertEquals("2012", joinedYearLabel("2012-11-03T15:50:32Z"))
        assertNull(joinedYearLabel("nope"))
    }

    @Test fun uptimeLabelFormats() {
        assertEquals("2h 30m", uptimeLabel("2026-06-15T09:30:00Z", now))
        assertEquals("15m", uptimeLabel("2026-06-15T11:45:00Z", now))
        assertNull(uptimeLabel(null, now))
    }

    @Test fun dateWithAgeLabelGivesTheLocalDateAndHowLongAgo() {
        val zone = java.time.ZoneOffset.UTC
        val today = java.time.LocalDate.of(2026, 12, 2)
        val uk = java.util.Locale.UK
        assertEquals("12 Mar 2019 · 7 years", dateWithAgeLabel("2019-03-12T10:00:00Z", zone, today, uk))
        assertEquals("1 Dec 2025 · 1 year", dateWithAgeLabel("2025-12-01T10:00:00Z", zone, today, uk))
        assertEquals("2 Oct 2026 · 2 months", dateWithAgeLabel("2026-10-02T10:00:00Z", zone, today, uk))
        // Helix created_at carries fractional seconds.
        assertEquals("1 Dec 2026 · 1 day", dateWithAgeLabel("2026-12-01T23:00:00.123456Z", zone, today, uk))
        assertEquals("2 Dec 2026 · today", dateWithAgeLabel("2026-12-02T08:00:00Z", zone, today, uk))
        assertNull(dateWithAgeLabel("", zone, today, uk))
        assertNull(dateWithAgeLabel("not a date", zone, today, uk))
    }
}
