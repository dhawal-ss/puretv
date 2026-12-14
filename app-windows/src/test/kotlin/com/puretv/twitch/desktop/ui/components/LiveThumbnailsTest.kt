package com.puretv.twitch.desktop.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class LiveThumbnailsTest {
    private val template = "https://static-cdn.jtvnw.net/previews-ttv/live_user_abc-{width}x{height}.jpg"

    @Test fun fillsTheTemplateAndCarriesTheFiveMinuteBucket() {
        val at = 1_700_000_000_000L
        assertEquals(
            "https://static-cdn.jtvnw.net/previews-ttv/live_user_abc-440x248.jpg?t=${at / 300_000}",
            liveThumbnailUrl(template, 440, 248, at),
        )
    }

    @Test fun theUrlHoldsWithinFiveMinutesAndChangesAfter() {
        val start = 300_000L * 5_000_000L // the start of a bucket
        val first = liveThumbnailUrl(template, 440, 248, start)
        // Same image for the whole window: no reload on every recomposition.
        assertEquals(first, liveThumbnailUrl(template, 440, 248, start + 299_999))
        // A new preview, so a new cache entry.
        assertNotEquals(first, liveThumbnailUrl(template, 440, 248, start + 300_000))
    }

    @Test fun anExistingQueryIsKept() {
        assertEquals("https://x/a-1x2.jpg?v=1&t=0", liveThumbnailUrl("https://x/a-{width}x{height}.jpg?v=1", 1, 2, 0))
    }

    @Test fun anOfflineChannelHasNoPreview() {
        assertNull(liveThumbnailUrl("", 440, 248))
        assertNull(liveThumbnailUrl("  ", 440, 248))
    }
}
