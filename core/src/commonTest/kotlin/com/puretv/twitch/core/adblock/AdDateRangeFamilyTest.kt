package com.puretv.twitch.core.adblock

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pods that no longer say `stitched`. These playlists are written by hand to the shape
 * the rules are meant to catch, not recorded from a live break: the class is renamed
 * inside Twitch's ad family and the segment titles are blank, so only the DATERANGE
 * gives the pod away.
 */
class AdDateRangeFamilyTest {
    private val rewriter = ManifestRewriter()

    private fun pod(daterange: String) =
        "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:100\n" +
            "#EXTINF:2.000,live\ncontent-1.ts\n" +
            daterange + "\n" +
            "#EXT-X-DISCONTINUITY\n" +
            "#EXTINF:2.000,\nad-0.ts\n#EXTINF:2.000,\nad-1.ts\n" +
            "#EXT-X-DISCONTINUITY\n" +
            "#EXTINF:2.000,live\ncontent-2.ts\n#EXTINF:2.000,live\ncontent-3.ts"

    private val renamedClass =
        "#EXT-X-DATERANGE:ID=\"ad-100\",CLASS=\"twitch-ad-break\",START-DATE=\"2026-06-08T00:00:00Z\",DURATION=4.0"

    private val attributesOnly =
        "#EXT-X-DATERANGE:ID=\"x\",CLASS=\"break\",START-DATE=\"2026-06-08T00:00:00Z\",DURATION=4.0,X-TV-TWITCH-AD-ROLL-TYPE=\"MIDROLL\""

    @Test fun aRenamedAdClassIsStillAnAdMarker() {
        assertTrue(AdMarkers.hasMarkers(pod(renamedClass)))
        val result = rewriter.filter(pod(renamedClass))
        assertTrue(result.containedAds)
        assertEquals(2, result.adSegmentsRemoved)
        assertFalse(result.content.contains("ad-0.ts"))
        assertTrue(result.content.contains("content-2.ts") && result.content.contains("content-3.ts"))
    }

    @Test fun theAdAttributesAloneAreEnough() {
        assertTrue(AdMarkers.isAdDateRange(attributesOnly))
        val result = rewriter.filter(pod(attributesOnly))
        assertEquals(2, result.adSegmentsRemoved)
    }

    @Test fun aRangeOfAnotherKindOnContentIsLeftAlone() {
        val other = "#EXT-X-DATERANGE:ID=\"trigger-1\",CLASS=\"twitch-trigger\",START-DATE=\"2026-06-08T00:00:00Z\""
        val playlist = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:100\n" +
            other + "\n#EXTINF:2.000,live\ncontent-1.ts\n#EXTINF:2.000,live\ncontent-2.ts"
        assertFalse(AdMarkers.hasMarkers(playlist))
        assertFalse(AdMarkers.isAdDateRange(other))
        val result = rewriter.filter(playlist)
        assertFalse(result.containedAds)
        assertEquals(0, result.adSegmentsRemoved)
    }

    @Test fun onlyDaterangeLinesCount() {
        // A segment path that happens to say twitch-ad is not a marker.
        val playlist = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2.000,live\nhttps://cdn.example/twitch-ad-free/1.ts"
        assertFalse(AdMarkers.hasMarkers(playlist))
    }
}
