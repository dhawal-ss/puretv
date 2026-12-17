package com.puretv.twitch.core.model

import com.puretv.twitch.core.notify.GoLiveDetector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ClipModelsTest {
    private fun q(height: Int, fps: Double = 30.0) = ClipQualityOption(height, fps, "u$height")
    private val ladder = listOf(q(480), q(1080, 60.0), q(360), q(720, 60.0))

    @Test fun sourceAndAutoPlayTheBest() {
        assertEquals(1080, ClipQualityPicker.pick(ladder, StreamQuality.SOURCE)?.height)
        assertEquals(1080, ClipQualityPicker.pick(ladder, StreamQuality.AUTO)?.height)
    }

    @Test fun aFixedQualityPlaysThatHeight() {
        assertEquals(720, ClipQualityPicker.pick(ladder, StreamQuality.P720P60)?.height)
        assertEquals(360, ClipQualityPicker.pick(ladder, StreamQuality.P360P)?.height)
    }

    @Test fun aMissingHeightStepsDownThenFallsBackToTheBest() {
        val gappy = listOf(q(1080), q(480))
        // No 720: the next one down keeps the data saving the viewer asked for.
        assertEquals(480, ClipQualityPicker.pick(gappy, StreamQuality.P720P60)?.height)
        // Nothing at or below 360: play what there is, best first.
        assertEquals(1080, ClipQualityPicker.pick(gappy, StreamQuality.P360P)?.height)
    }

    @Test fun audioOnlyPlaysTheSmallestPictureAndNoOptionsIsNull() {
        assertEquals(360, ClipQualityPicker.pick(ladder, StreamQuality.AUDIO_ONLY)?.height)
        assertNull(ClipQualityPicker.pick(emptyList(), StreamQuality.AUTO))
    }

    @Test fun labelsReadLikeTheStreamMenu() {
        assertEquals("1080p60", q(1080, 60.0).label)
        assertEquals("480p", q(480, 30.03).label)
    }

    @Test fun rfc3339RoundTripsWithTheParser() {
        assertEquals("1970-01-01T00:00:00Z", formatRfc3339Utc(0))
        assertEquals("2026-12-09T19:18:10Z", formatRfc3339Utc(GoLiveDetector.parseStartedAtMs("2026-12-09T19:18:10Z")!!))
        // A leap day, and milliseconds are dropped rather than rounded up.
        assertEquals("2024-02-29T23:59:59Z", formatRfc3339Utc(GoLiveDetector.parseStartedAtMs("2024-02-29T23:59:59Z")!! + 999))
    }

    @Test fun periodsOpenTheirWindowBackFromNow() {
        val now = 100L * 24 * 60 * 60_000
        assertEquals(now - 7L * 24 * 60 * 60_000, ClipPeriod.LAST_7_DAYS.startMs(now))
        assertEquals(now - 30L * 24 * 60 * 60_000, ClipPeriod.LAST_30_DAYS.startMs(now))
        assertNull(ClipPeriod.ALL_TIME.startMs(now))
        assertEquals(ClipPeriod.ALL_TIME, ClipPeriod.fromName("all_time"))
        assertEquals(ClipPeriod.LAST_7_DAYS, ClipPeriod.fromName("nonsense"))
    }

    @Test fun durationsRoundToWholeSeconds() {
        assertEquals("0:30", formatClipDuration(29.9))
        assertEquals("1:05", formatClipDuration(65.0))
        assertEquals("0:00", formatClipDuration(-1.0))
    }

    @Test fun aVodMomentNeedsBothTheVideoAndTheOffset() {
        val base = ClipInfo("s", "t", "1", "a", "A", "c", "g", 0, 10.0, "", "")
        assertEquals(false, base.hasVodMoment)
        assertEquals(false, base.copy(vodId = "9").hasVodMoment)
        assertEquals(true, base.copy(vodId = "9", vodOffsetSeconds = 0).hasVodMoment)
    }
}
