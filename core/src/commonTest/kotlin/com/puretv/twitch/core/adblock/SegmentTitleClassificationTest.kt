package com.puretv.twitch.core.adblock

import com.puretv.twitch.core.stream.StreamResolver
import com.puretv.twitch.core.stream.TwitchGqlClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Ads decided per segment by `#EXTINF` title (content is titled `live`), with
 * the DATERANGE and its duration as the fallback for untitled segments.
 */
class SegmentTitleClassificationTest {

    private val engine = AdBlockEngine(AdBlockConfig(), HttpClient(MockEngine { respond("", HttpStatusCode.OK) }))

    @Test
    fun aPodWhoseDateRangeScrolledOutIsStillStrippedByItsTitles() {
        // Bare-id titles, no DATERANGE left in the window, and no closing
        // discontinuity yet: nothing for the marker pass to go on.
        val window = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:300
            #EXTINF:2.000,live
            https://cdn.invalid/content-300.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:2.000,2474283100494
            https://cdn.invalid/ad-301.ts
            #EXTINF:2.000,2474283100494
            https://cdn.invalid/ad-302.ts
        """.trimIndent()

        assertTrue(AdMarkers.containsAds(window))
        val result = engine.filterPlaylist(window)
        assertFalse("ad-301" in result.content || "ad-302" in result.content, result.content)
        assertTrue("content-300.ts" in result.content, result.content)
        assertEquals(2, result.adSegmentsRemoved)
        assertEquals(AdVerdict.PARTIAL, engine.classify(window))
    }

    @Test
    fun aTitleOnlyPodIsStrippedAndTheSequenceRepaired() {
        val window = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:500
            #EXTINF:2.000,3232306441
            https://cdn.invalid/ad-500.ts
            #EXTINF:2.000,3232306441
            https://cdn.invalid/ad-501.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:2.000,live
            https://cdn.invalid/content-502.ts
            #EXTINF:2.000,live
            https://cdn.invalid/content-503.ts
        """.trimIndent()

        val result = engine.filterPlaylist(window)
        assertFalse("ad-50" in result.content, result.content)
        assertTrue("#EXT-X-MEDIA-SEQUENCE:502" in result.content, result.content)
        assertTrue("#EXT-X-DISCONTINUITY-SEQUENCE:1" in result.content, result.content)
        assertEquals("https://cdn.invalid/content-502.ts", result.content.lines().first { !it.startsWith("#") })
    }

    @Test
    fun liveTitledContentSurvivesAPodDurationThatOverstatesThePod() {
        // The DATERANGE claims 30 s but only two ad segments are left before
        // Twitch returns to content: the duration bookkeeping alone would keep
        // stripping past the discontinuity and eat the content.
        val window = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:700
            #EXT-X-DATERANGE:ID="stitched-ad-1",CLASS="twitch-stitched-ad",START-DATE="2026-12-01T00:00:00Z",DURATION=30.000
            #EXT-X-DISCONTINUITY
            #EXTINF:2.000,Amazon|1
            https://cdn.invalid/ad-700.ts
            #EXTINF:2.000,Amazon|1
            https://cdn.invalid/ad-701.ts
            #EXT-X-DISCONTINUITY
            #EXTINF:2.000,live
            https://cdn.invalid/content-702.ts
        """.trimIndent()

        val result = engine.filterPlaylist(window)
        assertTrue("content-702.ts" in result.content, result.content)
        assertFalse("ad-70" in result.content, result.content)
        assertFalse("stitched" in result.content, result.content)
    }

    @Test
    fun verdictsCoverAllAdPartlyAdAndClean() {
        assertEquals(AdVerdict.FULL, engine.classify(PrerollWindowTest.REAL_PREROLL_WINDOW))
        assertEquals(AdVerdict.CLEAN, engine.classify("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:1\n#EXTINF:2.000,live\nc.ts\n"))
        // A DATERANGE with nothing but content under it: flagged (so it is
        // still cleaned of markers and hints) but no segment of it is an ad.
        val staleMarker = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:1\n" +
            "#EXT-X-DATERANGE:ID=\"x\",CLASS=\"twitch-stitched-ad\",DURATION=2.0\n#EXTINF:2.000,live\nc.ts\n"
        assertTrue(AdMarkers.containsAds(staleMarker))
        assertEquals(AdVerdict.CLEAN, engine.classify(staleMarker))
    }

    @Test
    fun ourOwnPromotedHintsAreNeitherContentNorAd() {
        val promoted = TwitchPrefetch.promote(
            "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:1\n#EXTINF:2.000,live\nc1.ts\n#EXT-X-TWITCH-PREFETCH:c2.ts\n",
        )
        assertEquals(listOf(AdMarkers.Title.CONTENT, AdMarkers.Title.UNKNOWN), AdMarkers.segmentTitles(promoted))
        assertFalse(AdMarkers.containsAds(promoted))
    }

    @Test
    fun onlyKnownAdTitleShapesCountAsAds() {
        fun title(name: String) = AdMarkers.titleOf("#EXTINF:2.000,$name")
        assertEquals(AdMarkers.Title.AD, title("Amazon"))
        assertEquals(AdMarkers.Title.AD, title("Amazon|2474283100494"))
        assertEquals(AdMarkers.Title.AD, title("2474283100494"))
        assertEquals(AdMarkers.Title.AD, title("other|42"))
        assertEquals(AdMarkers.Title.CONTENT, title("LIVE"))
        assertEquals(AdMarkers.Title.UNKNOWN, title("foo"))
        assertEquals(AdMarkers.Title.UNKNOWN, title("live-1080p"))
    }

    @Test
    fun anUnmarkedWindowWithUnfamiliarTitlesPassesThroughUntouched() = runTest {
        // Were Twitch to start titling content something other than `live`,
        // the window must not read as all ad (stripped or held, and every
        // backup refused by the same check).
        val window = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:900
            #EXTINF:2.000,foo
            https://cdn.invalid/content-900.ts
            #EXTINF:2.000,foo
            https://cdn.invalid/content-901.ts
            #EXTINF:2.000,foo
            https://cdn.invalid/content-902.ts
        """.trimIndent()

        assertFalse(AdMarkers.containsAds(window))
        assertEquals(AdVerdict.CLEAN, engine.classify(window))
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.OK) })
        val cleaner = MediaPlaylistCleaner(
            adBlockEngine = engine,
            backupStreamResolver = BackupStreamResolver(http, StreamResolver(http, TwitchGqlClient(http))),
            httpClient = http,
            nowMs = { 0L },
            holdEmptyWindows = true,
        )
        val result = cleaner.clean("https://cdn.invalid/v.m3u8", window, channelLogin = null, quality = null)
        assertEquals(MediaPlaylistCleaner.Strategy.CLEAN, result.strategy)
        assertEquals(window, result.content)
    }

    @Test
    fun unfamiliarTitlesUnderAMarkerStillGoByTheMarker() {
        val scte = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:9\n#EXT-X-CUE-OUT:4.000\n#EXTINF:2.000,foo\nad-0.ts\n" +
            "#EXTINF:2.000,foo\nad-1.ts\n#EXT-X-CUE-IN\n#EXTINF:2.000,live\ncontent-11.ts\n"
        val result = engine.filterPlaylist(scte)
        assertFalse("ad-" in result.content, result.content)
        assertTrue("content-11.ts" in result.content, result.content)
    }

    @Test
    fun untitledSegmentsStillGoByTheMarkers() {
        val scte = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:9\n#EXT-X-CUE-OUT:4.000\n#EXTINF:2.000,\nad-0.ts\n" +
            "#EXTINF:2.000,\nad-1.ts\n#EXT-X-CUE-IN\n#EXTINF:2.000,\ncontent-11.ts\n"
        val result = engine.filterPlaylist(scte)
        assertFalse("ad-" in result.content, result.content)
        assertTrue("content-11.ts" in result.content, result.content)
    }
}
