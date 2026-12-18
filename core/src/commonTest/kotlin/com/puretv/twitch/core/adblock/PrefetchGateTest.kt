package com.puretv.twitch.core.adblock

import com.puretv.twitch.core.stream.StreamResolver
import com.puretv.twitch.core.stream.TwitchGqlClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.decodeURLQueryComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The refresh just before a mid-roll: the window is all content, and its two
 * prefetch hints are the pod's first segments. Nothing in that window says so;
 * only the next one, which lists them, does.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PrefetchGateTest {

    private val variantUrl = "https://video-weaver.example.hls.ttvnw.net/v1/playlist/primary.m3u8"
    private val route = "http://127.0.0.1:7979/prefetch"

    @Test
    fun onlyHintsAnObservedPlaylistNamedAreKnown() {
        val gate = PrefetchGate(route)
        assertFalse(gate.knownHint(AD_0), "nothing observed yet")
        gate.observe(variantUrl, BEFORE_POD, flags(BEFORE_POD), nowMs = 0)
        assertTrue(gate.knownHint(AD_0))
        assertFalse(gate.knownHint("https://video-edge.example.hls.ttvnw.net/v1/segment/somethingelse.ts"))
        // A backup's hints count too: the player is handed those as well.
        val backup = PrefetchGate(route)
        backup.observe(null, BEFORE_POD, flags(BEFORE_POD), nowMs = 0)
        assertTrue(backup.knownHint(AD_0))
    }

    @Test
    fun aHintIsDecidedByTheListingThatFollowsIt() {
        val gate = PrefetchGate(route)
        gate.observe(variantUrl, BEFORE_POD, flags(BEFORE_POD), nowMs = 0)
        assertNull(gate.verdict(AD_0), "nothing before the pod says what its hints are")

        gate.observe(variantUrl, POD_STARTS, flags(POD_STARTS), nowMs = 2_000)
        assertEquals(false, gate.verdict(AD_0), "listed with an ad title")
        // The window ends in an ad, so its own hints are the rest of the pod.
        assertEquals(false, gate.verdict(AD_1))
        assertEquals(true, gate.verdict("$CDN/content-103"))
    }

    @Test
    fun aHintListedAsContentPasses() {
        val gate = PrefetchGate(route)
        val next = window(101, adFrom = null, hints = listOf("$CDN/content-105"))
        gate.observe(variantUrl, window(100, adFrom = null, hints = listOf("$CDN/content-104")), flags(BEFORE_POD), nowMs = 0)
        gate.observe(variantUrl, next, flags(next), nowMs = 2_000)
        assertEquals(true, gate.verdict("$CDN/content-104"))
        assertNull(gate.verdict("$CDN/content-105"), "a clean window says nothing of its own hints")
    }

    @Test
    fun anAdStaysAnAd() {
        val gate = PrefetchGate(route)
        gate.observe(variantUrl, POD_STARTS, flags(POD_STARTS), nowMs = 0)
        // A later window that reads the same URI differently does not undo it.
        gate.observe(variantUrl, "#EXTM3U\n#EXTINF:2.000,live\n$AD_0\n", listOf(false), nowMs = 2_000)
        assertEquals(false, gate.verdict(AD_0))
    }

    @Test
    fun theRouteCarriesTheHintAndItsVariant() {
        val wrapped = PrefetchGate(route).wrap(AD_0, variantUrl)
        assertTrue(wrapped.startsWith("$route?url="), wrapped)
        assertEquals(AD_0, wrapped.substringAfter("url=").substringBefore('&').decodeURLQueryComponent())
        assertEquals(variantUrl, wrapped.substringAfter("variant=").decodeURLQueryComponent())
    }

    @Test
    fun hintsOfAVariantThatWentAwayAreLetThrough() {
        val gate = PrefetchGate(route)
        gate.observe(variantUrl, BEFORE_POD, flags(BEFORE_POD), nowMs = 0)
        assertFalse(gate.sourceGone(AD_0))
        gate.markGone(variantUrl)
        assertTrue(gate.sourceGone(AD_0))
        // A hint from a backup's playlist is not the gone variant's to answer for.
        assertFalse(gate.sourceGone("$CDN/backup-9"))
        // The variant came back: its hints wait for a listing again.
        gate.observe(variantUrl, BEFORE_POD, flags(BEFORE_POD), nowMs = 2_000)
        assertFalse(gate.sourceGone(AD_0))
    }

    @Test
    fun theCleanerRoutesPromotedHintsThroughTheGate() = runTest {
        val cleaner = cleaner(this) { BEFORE_POD }
        val served = cleaner.clean(variantUrl, BEFORE_POD, channelLogin = null, quality = null, singleRendition = true)
        val uris = served.content.lines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(6, uris.size, served.content)
        assertTrue(uris.takeLast(2).all { it.startsWith("$route?url=") }, served.content)
        assertTrue(uris.take(4).none { it.startsWith(route) }, served.content)
    }

    @Test
    fun aPromotedAdIsRefusedOnTheNextRefresh() = runTest {
        val cleaner = cleaner(this) { BEFORE_POD }
        cleaner.clean(variantUrl, BEFORE_POD, channelLogin = null, quality = null, singleRendition = true)
        val first = async { cleaner.awaitPromoted(AD_0, variantUrl) }
        val second = async { cleaner.awaitPromoted(AD_1, variantUrl) }
        advanceTimeBy(1_000)
        runCurrent()
        assertFalse(first.isCompleted, "waits for a listing")

        // The player's next refresh lists the pod: both answers come at once.
        cleaner.clean(variantUrl, POD_STARTS, channelLogin = null, quality = null, singleRendition = true)
        runCurrent()
        assertFalse(first.await())
        assertFalse(second.await())
    }

    @Test
    fun aPromotedContentSegmentIsServedOnceListed() = runTest {
        val next = window(101, adFrom = null, hints = emptyList())
        val cleaner = cleaner(this) { BEFORE_POD }
        cleaner.clean(variantUrl, window(100, adFrom = null, hints = listOf("$CDN/content-104")), null, null, singleRendition = true)
        val answer = async { cleaner.awaitPromoted("$CDN/content-104", variantUrl) }
        runCurrent()
        cleaner.clean(variantUrl, next, null, null, singleRendition = true)
        runCurrent()
        assertTrue(answer.await())
    }

    @Test
    fun aLateRefreshIsFetchedByTheGateItself() = runTest {
        var fetches = 0
        val cleaner = cleaner(this) { fetches++; POD_STARTS }
        cleaner.clean(variantUrl, BEFORE_POD, null, null, singleRendition = true)
        val answer = async { cleaner.awaitPromoted(AD_0, variantUrl) }
        advanceTimeBy(MediaPlaylistCleaner.DEFAULT_PROMOTED_POLL_MS - 100)
        runCurrent()
        assertEquals(0, fetches, "the player's own refresh is expected first")
        advanceTimeBy(200)
        assertFalse(answer.await())
        assertEquals(1, fetches)
    }


    @Test
    fun aBackupsHintIsNotLookedForInThePrimary() = runTest {
        var fetches = 0
        val cleaner = cleaner(this) { fetches++; BEFORE_POD }
        cleaner.clean(variantUrl, BEFORE_POD, null, null, singleRendition = true)
        // A hint the primary never gave (it came from a backup's playlist).
        assertFalse(cleaner.awaitPromoted("$CDN/backup-9", variantUrl))
        assertEquals(0, fetches, "the primary cannot list a backup's segment")
    }
    @Test
    fun aHintNeverListedIsRefusedAtTheDeadline() = runTest {
        // The variant keeps answering with the window before the pod.
        val cleaner = cleaner(this) { BEFORE_POD }
        cleaner.clean(variantUrl, BEFORE_POD, null, null, singleRendition = true)
        val startedAt = testScheduler.currentTime
        assertFalse(cleaner.awaitPromoted(AD_0, variantUrl))
        assertEquals(MediaPlaylistCleaner.DEFAULT_PROMOTED_WAIT_MS, testScheduler.currentTime - startedAt)
    }

    @Test
    fun withoutAGateEveryHintMayPlay() = runTest {
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.OK) })
        val cleaner = MediaPlaylistCleaner(
            adBlockEngine = AdBlockEngine(AdBlockConfig(), http),
            backupStreamResolver = BackupStreamResolver(http, StreamResolver(http, TwitchGqlClient(http))),
            httpClient = http,
            nowMs = { testScheduler.currentTime },
            holdEmptyWindows = false,
            lowLatency = { true },
        )
        assertTrue(cleaner.awaitPromoted(AD_0, variantUrl))
    }


    // Twitch announces a segment under one URL and, on some channels, lists it under another
    // (every hint on coopertv, 2026-12-18). Matched by URL alone, each such hint waited out the
    // deadline and was refused: the picture froze on any fixed quality with low latency on.

    @Test
    fun aHintListedUnderAnotherAddressIsDecidedByItsPlace() {
        val gate = PrefetchGate(route)
        gate.observe(variantUrl, window(100, adFrom = null, hints = listOf("$CDN/hint-104", "$CDN/hint-105")), flags(BEFORE_POD), nowMs = 0)
        assertNull(gate.verdict("$CDN/hint-104"))
        val next = window(101, adFrom = null, hints = emptyList())
        gate.observe(variantUrl, next, flags(next), nowMs = 2_000)
        assertEquals(true, gate.verdict("$CDN/hint-104"), "listed as content-104 at the hint's place")
        assertNull(gate.verdict("$CDN/hint-105"), "its place is not listed yet")
    }

    @Test
    fun anAdAtTheHintsPlaceRefusesIt() {
        val gate = PrefetchGate(route)
        val before = window(100, adFrom = null, hints = listOf("$CDN/hint-104", "$CDN/hint-105"))
        gate.observe(variantUrl, before, flags(before), nowMs = 0)
        gate.observe(variantUrl, POD_STARTS, flags(POD_STARTS), nowMs = 2_000)
        assertEquals(false, gate.verdict("$CDN/hint-104"), "ad-104 is listed where it stands")
        // An ad once is an ad: a later listing of that place as content does not undo it.
        val later = window(102, adFrom = null, hints = emptyList())
        gate.observe(variantUrl, later, flags(later), nowMs = 4_000)
        assertEquals(false, gate.verdict("$CDN/hint-104"))
    }

    @Test
    fun anotherStreamsPlaceDoesNotDecideAHint() {
        val gate = PrefetchGate(route)
        val other = "https://video-weaver.example.hls.ttvnw.net/v1/playlist/other.m3u8"
        gate.observe(variantUrl, window(100, adFrom = null, hints = listOf("$CDN/hint-104")), flags(BEFORE_POD), nowMs = 0)
        val next = window(101, adFrom = null, hints = emptyList())
        gate.observe(other, next, flags(next), nowMs = 2_000)
        assertNull(gate.verdict("$CDN/hint-104"), "media sequences of two streams are not comparable")
        // Backups are kept apart by their session the same way.
        val backups = PrefetchGate(route)
        backups.observe(null, window(100, adFrom = null, hints = listOf("$CDN/hint-104")), flags(BEFORE_POD), nowMs = 0, streamKey = "backup:a")
        backups.observe(null, next, flags(next), nowMs = 2_000, streamKey = "backup:b")
        assertNull(backups.verdict("$CDN/hint-104"))
        backups.observe(null, next, flags(next), nowMs = 2_000, streamKey = "backup:a")
        assertEquals(true, backups.verdict("$CDN/hint-104"))
    }

    @Test
    fun aPlaylistWithoutAMediaSequenceMatchesByAddressOnly() {
        val gate = PrefetchGate(route)
        gate.observe(variantUrl, "#EXTM3U\n#EXTINF:2.000,live\n$CDN/a\n#EXT-X-TWITCH-PREFETCH:$CDN/hint\n", listOf(false), nowMs = 0)
        gate.observe(variantUrl, "#EXTM3U\n#EXTINF:2.000,live\n$CDN/b\n", listOf(false), nowMs = 2_000)
        assertNull(gate.verdict("$CDN/hint"))
    }

    @Test
    fun aPromotedHintRelistedUnderAnotherAddressIsServed() = runTest {
        val cleaner = cleaner(this) { BEFORE_POD }
        cleaner.clean(variantUrl, window(100, adFrom = null, hints = listOf("$CDN/hint-104")), null, null, singleRendition = true)
        val answer = async { cleaner.awaitPromoted("$CDN/hint-104", variantUrl) }
        runCurrent()
        assertFalse(answer.isCompleted)
        cleaner.clean(variantUrl, window(101, adFrom = null, hints = emptyList()), null, null, singleRendition = true)
        runCurrent()
        assertTrue(answer.isCompleted, "answered by the next refresh, not the deadline")
        assertTrue(answer.await())
    }
    private fun cleaner(scope: TestScope, upstream: () -> String): MediaPlaylistCleaner {
        val http = HttpClient(
            MockEngine(
                MockEngineConfig().apply {
                    dispatcher = Dispatchers.Unconfined
                    addHandler { respond(upstream(), HttpStatusCode.OK) }
                },
            ),
        )
        return MediaPlaylistCleaner(
            adBlockEngine = AdBlockEngine(AdBlockConfig(), http),
            backupStreamResolver = BackupStreamResolver(http, StreamResolver(http, TwitchGqlClient(http))),
            httpClient = http,
            nowMs = { scope.testScheduler.currentTime },
            holdEmptyWindows = false,
            lowLatency = { true },
            prefetchGate = PrefetchGate(route),
        )
    }

    private fun flags(playlist: String) = AdBlockEngine(AdBlockConfig(), HttpClient(MockEngine { respond("") })).adSegmentFlags(playlist)

    private companion object {
        const val CDN = "https://video-edge.example.hls.ttvnw.net/v1/segment"
        const val AD_0 = "$CDN/ad-104"
        const val AD_1 = "$CDN/ad-105"

        /** Four segments from [first]; ads (with the pod's DATERANGE) from [adFrom]; then [hints]. */
        fun window(first: Long, adFrom: Long?, hints: List<String>): String = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:3")
            appendLine("#EXT-X-TARGETDURATION:6")
            appendLine("#EXT-X-MEDIA-SEQUENCE:$first")
            if (adFrom != null) {
                appendLine("#EXT-X-DATERANGE:ID=\"stitched-ad-$adFrom\",CLASS=\"twitch-stitched-ad\",START-DATE=\"2026-12-01T00:00:00.000Z\",DURATION=30.235")
            }
            for (seq in first until first + 4) {
                val ad = adFrom != null && seq >= adFrom
                if (seq == adFrom) appendLine("#EXT-X-DISCONTINUITY")
                appendLine(if (ad) "#EXTINF:2.000,Amazon|2474283100494" else "#EXTINF:2.000,live")
                appendLine(if (ad) "$CDN/ad-$seq" else "$CDN/content-$seq")
            }
            for (hint in hints) appendLine("#EXT-X-TWITCH-PREFETCH:$hint")
        }

        val BEFORE_POD = window(100, adFrom = null, hints = listOf(AD_0, AD_1))
        val POD_STARTS = window(101, adFrom = 104, hints = listOf(AD_1, "$CDN/ad-106"))
    }
}
