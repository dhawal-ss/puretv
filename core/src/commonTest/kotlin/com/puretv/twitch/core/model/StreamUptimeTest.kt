package com.puretv.twitch.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StreamUptimeTest {
    private val start = StreamUptime.startedAtMs("2026-06-15T10:00:00Z")!!
    private fun at(minutes: Long) = start + minutes * 60_000

    @Test
    fun underAnHourShowsMinutesOnly() {
        assertEquals("0m", StreamUptime.label(start, at(0)))
        assertEquals("42m", StreamUptime.label(start, at(42) + 59_000))
    }

    @Test
    fun fromAnHourOnShowsHoursAndMinutes() {
        assertEquals("1h 0m", StreamUptime.label(start, at(60)))
        assertEquals("2h 14m", StreamUptime.label(start, at(134)))
        // A subathon running past a day keeps counting hours.
        assertEquals("26h 5m", StreamUptime.label(start, at(26 * 60 + 5)))
    }

    @Test
    fun aClockSlightlyBehindReadsAsJustStarted() {
        assertEquals("0m", StreamUptime.label(start, at(-2)))
        assertNull(StreamUptime.label(start, at(-30)))
    }

    @Test
    fun noStartTimeShowsNothing() {
        assertNull(StreamUptime.label(null, at(10)))
        assertNull(StreamUptime.startedAtMs(""))
        assertNull(StreamUptime.startedAtMs("yesterday"))
    }

    @Test
    fun fractionalSecondsParseToTheWholeSecond() {
        assertEquals(start, StreamUptime.startedAtMs("2026-06-15T10:00:00.123Z"))
    }
}
