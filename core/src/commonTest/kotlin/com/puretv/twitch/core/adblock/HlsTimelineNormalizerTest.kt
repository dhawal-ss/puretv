package com.puretv.twitch.core.adblock

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HlsTimelineNormalizerTest {
    @Test
    fun replacesSessionLocalSequenceWithTwitchLiveSequence() {
        val result = HlsTimelineNormalizer().normalize(
            "variant-a",
            playlist(mediaSequence = 42, liveSequence = 7_638, elapsed = 15_275.924, firstSegment = 7_638),
        )

        assertTrue(result.sequenceNormalized)
        assertEquals(7_638, result.mediaSequence)
        assertTrue(result.content.contains("#EXT-X-MEDIA-SEQUENCE:7638"))
        assertFalse(result.content.contains("#EXT-X-MEDIA-SEQUENCE:42\n"))
    }

    @Test
    fun derivesCanonicalSequenceForAdPlaylistWithoutLiveSequence() {
        val adPlaylist = """
            #EXTM3U
            #EXT-X-TARGETDURATION:5
            #EXT-X-MEDIA-SEQUENCE:0
            #EXT-X-TWITCH-ELAPSED-SECS:15441.483
            #EXT-X-TWITCH-TOTAL-SECS:15447.489
        """.trimIndent()

        val result = HlsTimelineNormalizer().normalize("variant-a", adPlaylist)

        assertEquals(7_721, result.mediaSequence)
        assertTrue(result.content.contains("#EXT-X-MEDIA-SEQUENCE:7721"))
    }

    @Test
    fun backupSessionCannotMoveStableLocalTimelineBackward() {
        val normalizer = HlsTimelineNormalizer()
        normalizer.normalize(
            "variant-a",
            playlist(mediaSequence = 42, liveSequence = 100, elapsed = 200.0, firstSegment = 100, count = 4),
        )
        // An ad-only primary window moves the canonical floor to the current edge.
        normalizer.normalize(
            "variant-a",
            "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-TWITCH-ELAPSED-SECS:210.0",
        )

        val backup = normalizer.normalize(
            "variant-a",
            playlist(mediaSequence = 98, liveSequence = 98, elapsed = 196.0, firstSegment = 98, count = 11),
        )

        assertEquals(105, backup.mediaSequence)
        assertEquals(7, backup.segmentsTrimmed)
        assertFalse(backup.content.contains("segment-104.ts"))
        assertTrue(backup.content.contains("segment-105.ts"))
        assertEquals(1, backup.content.lineSequence().count { it == "#EXTM3U" })
        assertEquals(1, backup.content.lineSequence().count { it.startsWith("#EXT-X-MEDIA-SEQUENCE:") })
    }

    @Test
    fun aSessionSwitchIsMarkedOnceAndStaysMarkedAsTheWindowSlides() {
        val normalizer = HlsTimelineNormalizer()
        normalizer.normalize("v", playlist(10, 100, 200.0, 100, count = 3), source = "primary")

        // The backup session numbers its own discontinuities from 7.
        val backup = { first: Long ->
            playlist(50, first, first * 2.0, first, count = 3)
                .replace("#EXT-X-MEDIA-SEQUENCE:50", "#EXT-X-MEDIA-SEQUENCE:50\n#EXT-X-DISCONTINUITY-SEQUENCE:7")
        }
        val switched = normalizer.normalize("v", backup(101), source = "frontpage").content
        // 101 and 102 were already served from the primary; 103 is the first
        // backup segment the player takes, and the switch is marked before it.
        val lines = switched.lines()
        assertEquals(1, lines.count { it == "#EXT-X-DISCONTINUITY" }, switched)
        assertEquals("#EXT-X-DISCONTINUITY", lines[lines.indexOfFirst { it.endsWith("segment-103.ts") } - 3], switched)
        assertFalse("DISCONTINUITY-SEQUENCE:7" in switched, "the backup's own count must not leak through:\n$switched")

        // Once the boundary slides out of the window, the count carries it.
        val later = normalizer.normalize("v", backup(103), source = "frontpage").content
        assertTrue("#EXT-X-DISCONTINUITY-SEQUENCE:1" in later, later)
        assertFalse(later.lines().any { it == "#EXT-X-DISCONTINUITY" }, later)
    }

    @Test
    fun aCleanSingleSessionStreamIsLeftAlone() {
        val normalizer = HlsTimelineNormalizer()
        val first = normalizer.normalize("v", playlist(100, 100, 200.0, 100)).content
        val second = normalizer.normalize("v", playlist(101, 101, 202.0, 101)).content
        assertFalse("DISCONTINUITY" in first + second)
    }

    @Test
    fun aNewUpstreamVariantGetsAnIndependentTimeline() {
        val normalizer = HlsTimelineNormalizer()
        normalizer.normalize("old-url", playlist(900, 900, 1_800.0, 900))

        val restarted = normalizer.normalize("new-url", playlist(2, 2, 4.0, 2))

        assertEquals(2, restarted.mediaSequence)
        assertEquals(0, restarted.segmentsTrimmed)
    }

    private fun playlist(
        mediaSequence: Long,
        liveSequence: Long,
        elapsed: Double,
        firstSegment: Long,
        count: Int = 3,
    ): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        appendLine("#EXT-X-TARGETDURATION:2")
        appendLine("#EXT-X-MEDIA-SEQUENCE:$mediaSequence")
        appendLine("#EXT-X-TWITCH-LIVE-SEQUENCE:$liveSequence")
        appendLine("#EXT-X-TWITCH-ELAPSED-SECS:$elapsed")
        repeat(count) { offset ->
            appendLine("#EXT-X-PROGRAM-DATE-TIME:2026-07-22T16:00:${offset.toString().padStart(2, '0')}.000Z")
            appendLine("#EXTINF:2.000,live")
            appendLine("https://video-edge.ttvnw.net/segment-${firstSegment + offset}.ts")
        }
    }.trimEnd()
}
