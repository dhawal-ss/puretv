package com.puretv.twitch.desktop.ui.emotes

import androidx.compose.ui.graphics.asComposeImageBitmap
import io.ktor.client.HttpClient
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies the native-memory safety contract of [EmoteFrameCache] (audit P0-5): an evicted
 * entry's off-heap skia frames are freed via [AnimatedEmoteFrames.close], but ONLY once no
 * composable is still rendering them — otherwise closing mid-draw would be a use-after-free.
 */
class EmoteFrameCacheTest {
    private val http = HttpClient() // never used: these tests seed entries via putForTest()
    @AfterTest fun cleanup() { http.close() }

    private fun frames() = AnimatedEmoteFrames(emptyList(), emptyList(), emptyList())

    @Test fun evictsAndClosesUnreferencedEntry() {
        val cache = EmoteFrameCache(http, maxEntries = 2)
        val a = frames(); val b = frames(); val c = frames()
        cache.putForTest("a", a)
        cache.putForTest("b", b)
        cache.putForTest("c", c) // size 3 > 2 -> eldest "a" evicted
        assertTrue(a.isClosed, "an evicted entry with no live renderers must be freed")
        assertFalse(b.isClosed)
        assertFalse(c.isClosed)
    }

    @Test fun defersCloseOfReferencedEntryUntilReleased() {
        val cache = EmoteFrameCache(http, maxEntries = 2)
        val a = frames(); val b = frames(); val c = frames()
        cache.retain("a") // a composable is rendering "a"
        cache.putForTest("a", a)
        cache.putForTest("b", b)
        cache.putForTest("c", c) // evicts "a", but it is still on screen
        assertFalse(a.isClosed, "must NOT free native frames while still rendered (use-after-free)")
        cache.release("a")
        assertTrue(a.isClosed, "freed once the last renderer releases")
    }

    @Test fun closesOnlyAfterLastReferenceReleased() {
        val cache = EmoteFrameCache(http, maxEntries = 1)
        val a = frames(); val b = frames()
        cache.retain("a"); cache.retain("a") // two renderers of the same emote
        cache.putForTest("a", a)
        cache.putForTest("b", b) // evicts "a"; referenced x2 -> deferred
        cache.release("a")
        assertFalse(a.isClosed, "still one renderer left")
        cache.release("a")
        assertTrue(a.isClosed, "closed after the final release")
    }

    // One 8x8 frame: 256 bytes of pixels.
    private fun sizedFrames(): AnimatedEmoteFrames {
        val bitmap = Bitmap()
        bitmap.allocPixels(ImageInfo.makeN32Premul(8, 8))
        return AnimatedEmoteFrames(listOf(bitmap.asComposeImageBitmap()), listOf(100))
    }

    @Test fun evictsByPixelBytesNotJustCount() {
        val cache = EmoteFrameCache(http, maxEntries = 100, maxBytes = 3 * 256)
        val a = sizedFrames(); val b = sizedFrames(); val c = sizedFrames(); val d = sizedFrames()
        cache.putForTest("a", a)
        cache.putForTest("b", b)
        cache.putForTest("c", c)
        assertFalse(a.isClosed, "three frames fit the budget")
        cache.putForTest("d", d)
        assertTrue(a.isClosed, "the fourth goes over it, so the eldest is freed")
        assertNull(cache.peek("a"))
        assertNotNull(cache.peek("d"))
    }

    @Test fun anEntryOverTheWholeBudgetStillStays() {
        val cache = EmoteFrameCache(http, maxBytes = 10)
        val a = sizedFrames()
        cache.putForTest("a", a)
        assertFalse(a.isClosed)
        assertNotNull(cache.peek("a"))
    }

    @Test fun staticImagesNeverPushOutAnimatedOnes() {
        val cache = EmoteFrameCache(http, maxEntries = 1)
        val a = frames()
        cache.putForTest("a", a)
        repeat(50) { cache.putForTest("static$it", null) }
        assertFalse(a.isClosed)
        assertNotNull(cache.peek("a"))
        assertTrue(cache.isStatic("static0"))
        assertFalse(cache.isStatic("a"))
    }
}
