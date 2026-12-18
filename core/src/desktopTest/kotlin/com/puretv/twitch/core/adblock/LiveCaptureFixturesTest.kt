package com.puretv.twitch.core.adblock

import com.puretv.twitch.core.adblock.soak.LiveSoakTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Real ad playlists, captured by the live soak (LiveSoakTest) on 2026-12-18 with every
 * URL and token cut down: a pre-roll window (all ad) and the first window of a mid-roll
 * (one ad segment after fifteen of content), each with the backup playlist PureTV
 * served in its place. They pin the detector to what Twitch sends today, not to
 * hand-written shapes. Also two consecutive plain windows whose prefetch hint is listed
 * under a different address.
 */
class LiveCaptureFixturesTest {
    private fun fixture(name: String): String =
        this::class.java.classLoader.getResourceAsStream("adblock/live/$name")!!.bufferedReader().readText()

    private val engine = AdBlockEngine(AdBlockConfig(), HttpClient(MockEngine { respond("", HttpStatusCode.OK) }))

    private fun segments(playlist: String) = MediaPlaylistCleaner.segmentCount(playlist)

    @Test fun aRealPreRollIsAllAd() {
        val raw = fixture("preroll-upstream.m3u8")
        assertTrue(AdMarkers.containsAds(raw))
        assertEquals(AdVerdict.FULL, engine.classify(raw))
        val stripped = engine.filterPlaylist(raw).content
        assertEquals(0, segments(stripped), "nothing of a pre-roll window may reach the player")
        assertFalse("Amazon" in stripped)
    }

    /**
     * The first window of a real mid-roll: fifteen content segments, then the ad's date
     * range and a discontinuity, with the ad's first segment only announced as a prefetch
     * hint. Nothing listed is ad yet, but the window counts as ad, so the blocker looks for a
     * backup at once, and what it would strip to keeps all the content and none of the hints.
     */
    @Test fun aRealMidRollIsCaughtWhileTheAdIsOnlyAnnounced() {
        val raw = fixture("midroll-upstream.m3u8")
        assertTrue(AdMarkers.containsAds(raw), "the date range alone marks the window")
        assertEquals(AdVerdict.CLEAN, engine.classify(raw), "segment by segment, nothing listed is ad yet")
        assertTrue("#EXT-X-TWITCH-PREFETCH" in raw)
        val stripped = TwitchPrefetch.strip(engine.filterPlaylist(raw).content)
        assertEquals(segments(raw), segments(stripped), "every content segment stays")
        assertFalse("#EXT-X-TWITCH-PREFETCH" in stripped, "the announced ad segment is never offered")
        assertFalse(AdMarkers.containsAds(stripped))
    }


    @Test fun theBackupsServedInTheirPlaceAreClean() {
        for (name in listOf("preroll-served-backup.m3u8", "midroll-served-backup.m3u8")) {
            val served = fixture(name)
            assertFalse(AdMarkers.containsAds(served), name)
            assertTrue(segments(served) > 0, name)
            assertTrue(LiveSoakTest.Oracle.adSegmentUris(served).isEmpty(), "$name: the soak's own oracle agrees")
        }
    }

    @Test fun theSoakOracleAndTheDetectorAgreeOnTheAds() {
        for (name in listOf("preroll-upstream.m3u8", "midroll-upstream.m3u8")) {
            val raw = fixture(name)
            assertTrue(LiveSoakTest.Oracle.windowHasAd(raw), name)
            val flagged = engine.adSegmentFlags(raw).count { it }
            // URLs are cut down in the fixture, so count by title rather than by address.
            assertEquals(raw.lines().count { it.startsWith("#EXTINF") && it.contains(",Amazon") }, flagged, name)
            // The oracle counts listed segments too: none yet in the mid-roll's first window.
            assertEquals(flagged > 0, LiveSoakTest.Oracle.adSegmentUris(raw).isNotEmpty(), name)
        }
    }

    /**
     * The end of a real pre-roll whose ads are titled with a bare creative id (no `Amazon|`),
     * followed by a discontinuity and content. Stripping keeps exactly the content; the
     * first content segment starts a millisecond before the ad's rounded range ends, which
     * once fooled the soak's own checker into calling it an ad.
     */
    @Test fun aRealPreRollWithNumericTitlesIsCutExactlyAtTheContent() {
        val raw = fixture("preroll-ending-numeric-titles-upstream.m3u8")
        val adTitles = raw.lines().count { it.startsWith("#EXTINF") && it.substringAfter(',').all(Char::isDigit) }
        assertTrue(adTitles > 0, "the capture has numeric-titled ad segments")
        assertEquals(adTitles, engine.adSegmentFlags(raw).count { it })
        val stripped = TwitchPrefetch.strip(engine.filterPlaylist(raw).content)
        assertEquals(segments(raw) - adTitles, segments(stripped))
        assertTrue(stripped.lines().filter { it.startsWith("#EXTINF") }.all { it.endsWith(",live") })
        assertTrue(LiveSoakTest.Oracle.servedAdSegments(stripped, raw).isEmpty(), "the checker agrees nothing ad was served")
        val served = fixture("preroll-ending-numeric-titles-stripped.m3u8")
        assertTrue(LiveSoakTest.Oracle.servedAdSegments(served, raw).isEmpty(), "what was actually served in the soak was clean")
    }

    /**
     * A real fMP4 stream (init segments declared with #EXT-X-MAP) at the start of a
     * mid-roll: the ad is announced with its own init segment. What the player gets keeps
     * the content's init ahead of the content, and never the ad's.
     */
    @Test fun aRealFmp4MidRollNeverHandsThePlayerTheAdsInitSegment() {
        val raw = fixture("midroll-fmp4-upstream.m3u8")
        val maps = raw.lines().filter { it.startsWith("#EXT-X-MAP") }
        assertEquals(2, maps.size, "the capture has the content's init and the ad's")
        val (contentInit, adInit) = maps
        val stripped = TwitchPrefetch.strip(engine.filterPlaylist(raw).content)
        assertFalse(adInit in stripped, "the ad's init segment stays out:\n$stripped")
        val lines = stripped.lines()
        assertTrue(lines.indexOf(contentInit) in 0 until lines.indexOfFirst { it.isNotBlank() && !it.startsWith("#") })
        assertEquals(segments(raw), segments(stripped), "all content kept")
    }

    @Test fun aRealFmp4BreakEndingKeepsTheContentsInitBeforeTheContent() {
        val raw = fixture("midroll-fmp4-ending-upstream.m3u8")
        val stripped = TwitchPrefetch.strip(engine.filterPlaylist(raw).content)
        val lines = stripped.lines()
        val firstSegment = lines.indexOfFirst { it.isNotBlank() && !it.startsWith("#") }
        assertTrue(firstSegment >= 0)
        val mapBefore = lines.take(firstSegment).lastOrNull { it.startsWith("#EXT-X-MAP") }
        assertTrue(mapBefore != null, "an init segment precedes the first content segment:\n$stripped")
        assertFalse(AdMarkers.containsAds(stripped))
        assertTrue(lines.filter { it.startsWith("#EXTINF") }.all { it.endsWith(",live") })
    }

    @Test fun aRealPrefetchHintRelistedUnderAnotherAddressIsDecidedByItsPlace() {
        // Two consecutive coopertv playlists (2026-12-18, 1080p60): the first's prefetch hint is
        // listed by the second under a different URL, the same bytes (checked live by hash).
        val before = fixture("prefetch-relisted-before.m3u8")
        val after = fixture("prefetch-relisted-after.m3u8")
        val hint = TwitchPrefetch.hints(before).first()
        assertFalse(hint in after.lines(), "Twitch lists it under another address")
        val gate = PrefetchGate("http://127.0.0.1:7979/prefetch")
        val variant = "https://example.invalid/v1/playlist/x.m3u8"
        gate.observe(variant, before, engine.adSegmentFlags(before), nowMs = 0)
        assertEquals(null, gate.verdict(hint))
        gate.observe(variant, after, engine.adSegmentFlags(after), nowMs = 2_000)
        assertEquals(true, gate.verdict(hint), "content at its place, so the player gets it")
    }
}
