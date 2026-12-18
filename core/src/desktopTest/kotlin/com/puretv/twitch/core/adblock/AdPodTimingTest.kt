package com.puretv.twitch.core.adblock

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The held-break countdown, read from real captured ad playlists (see LiveCaptureFixturesTest). */
class AdPodTimingTest {
    private fun fixture(name: String): String =
        this::class.java.classLoader.getResourceAsStream("adblock/live/$name")!!.bufferedReader().readText()

    private val now = 1_000_000L

    @Test fun aRealPreRollEndsWhenItsAdDoes() {
        // Live edge 10:19:22.222; the one 30.235 s ad started at 10:19:14.222.
        assertEquals(now + 22_235, AdPodTiming.endsAtMs(fixture("preroll-upstream.m3u8"), now))
    }

    @Test fun aRealThreeMinuteMidRollCountsFromItsAnnouncedStart() {
        // Live edge 10:36:50.640; the break of six ads (Twitch declares 180 s) starts 2 s later.
        assertEquals(now + 182_000, AdPodTiming.endsAtMs(fixture("midroll-upstream.m3u8"), now))
    }

    @Test fun aCleanPlaylistHasNoBreakToCountDown() {
        assertNull(AdPodTiming.endsAtMs(fixture("preroll-served-backup.m3u8"), now))
    }

    @Test fun adsOfTheBreakNotListedYetAreAllowedFor() {
        val playlist = """
            #EXTM3U
            #EXT-X-DATERANGE:ID="stitched-ad-1",CLASS="twitch-stitched-ad",START-DATE="2026-12-18T10:00:00.000Z",DURATION=15.000,X-TV-TWITCH-AD-POD-POSITION="0",X-TV-TWITCH-AD-POD-LENGTH="3"
            #EXT-X-PROGRAM-DATE-TIME:2026-12-18T10:00:00.000Z
            #EXTINF:2.000,Amazon|1
            https://example/a.ts
        """.trimIndent()
        // Edge 10:00:02; three ads of 15 s from 10:00:00 end at 10:00:45.
        assertEquals(now + 43_000, AdPodTiming.endsAtMs(playlist, now))
    }

    @Test fun anImplausibleBreakIsNotBelieved() {
        val playlist = """
            #EXTM3U
            #EXT-X-DATERANGE:ID="stitched-ad-1",CLASS="twitch-stitched-ad",START-DATE="2026-12-18T10:00:00.000Z",DURATION=3600.000
            #EXT-X-PROGRAM-DATE-TIME:2026-12-18T10:00:00.000Z
            #EXTINF:2.000,Amazon|1
            https://example/a.ts
        """.trimIndent()
        assertNull(AdPodTiming.endsAtMs(playlist, now))
    }

    @Test fun theLabelCountsDownInMinutesAndSeconds() {
        assertTrue(AdPodTiming.heldLabel(now + 22_235, now).contains("0:23"))
        assertTrue(AdPodTiming.heldLabel(now + 75_000, now).contains("1:15"))
        assertEquals(AdPodTiming.heldLabel(null, now), AdPodTiming.heldLabel(now - 1, now), "past the end: the plain label")
    }
}
