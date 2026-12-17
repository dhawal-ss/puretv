package com.puretv.twitch.core.adblock

import com.puretv.twitch.core.CallCounter
import com.puretv.twitch.core.stream.PlayerTypeOrder
import com.puretv.twitch.core.stream.StreamResolver
import com.puretv.twitch.core.stream.TwitchGqlClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MediaPlaylistCleanerTest {

    private val variantUrl = "https://video-weaver.example.hls.ttvnw.net/v1/playlist/primary.m3u8"

    /** A clock the hold loop can advance without real waiting. */
    private class FakeClock {
        var now = 1_000_000L
        val pause: suspend (Long) -> Unit = { now += it }
    }

    // Answered on the calling thread: on a pool thread, runTest's virtual clock
    // would jump straight past the hold's fetch timeout while the answer is
    // on its way, and every poll would read as a hung fetch.
    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(MockEngine(MockEngineConfig().apply { dispatcher = Dispatchers.Unconfined; addHandler(handler) }))

    private fun cleaner(
        http: HttpClient,
        engine: AdBlockEngine,
        clock: FakeClock = FakeClock(),
        hold: Boolean = true,
        lowLatency: Boolean = false,
        onHold: (String?, Boolean) -> Unit = { _, _ -> },
        capture: AdBreakCapture? = null,
    ) = MediaPlaylistCleaner(
        adBlockEngine = engine,
        backupStreamResolver = BackupStreamResolver(http, StreamResolver(http, TwitchGqlClient(http))),
        httpClient = http,
        nowMs = { clock.now },
        holdEmptyWindows = hold,
        pause = clock.pause,
        lowLatency = { lowLatency },
        onHold = onHold,
        capture = capture,
    )

    private fun engine() = AdBlockEngine(AdBlockConfig(), client { respond("", HttpStatusCode.OK) })

    @Test
    fun cleanPlaylistPassesThroughAndTurnsThePillGreen() = runTest {
        val engine = engine()
        val result = cleaner(client { respond("", HttpStatusCode.OK) }, engine)
            .clean(variantUrl, contentWindow(firstSequence = 100), channelLogin = null, quality = null)

        assertEquals(MediaPlaylistCleaner.Strategy.CLEAN, result.strategy)
        assertEquals(4, MediaPlaylistCleaner.segmentCount(result.content))
        assertEquals(AdBlockStatus.AD_BLOCKED, engine.status.value)
    }

    @Test
    fun allAdWindowIsHeldUntilContentAppearsInsteadOfReachingThePlayerEmpty() = runTest {
        val polls = CallCounter()
        val http = client {
            // First re-fetch: still all ad. Second: the stream is back.
            val n = polls.incrementAndGet()
            val body = if (n == 1) PrerollWindowTest.REAL_PREROLL_WINDOW else contentWindow(firstSequence = 2_963)
            respond(body, HttpStatusCode.OK)
        }
        val engine = engine()
        val clock = FakeClock()
        val result = cleaner(http, engine, clock)
            .clean(variantUrl, PrerollWindowTest.REAL_PREROLL_WINDOW, channelLogin = null, quality = null)

        assertTrue(MediaPlaylistCleaner.segmentCount(result.content) > 0, "the player must never get an empty window:\n${result.content}")
        assertFalse(AdMarkers.containsAds(result.content), "holding must never hand over an ad")
        assertEquals(2, polls.get())
        assertEquals(4_000, result.heldMs, "two 2s polls")
    }

    @Test
    fun withoutHoldingTheLegacyEmptyWindowIsReturned() = runTest {
        val result = cleaner(client { respond("", HttpStatusCode.OK) }, engine(), hold = false)
            .clean(variantUrl, PrerollWindowTest.REAL_PREROLL_WINDOW, channelLogin = null, quality = null)

        assertEquals(MediaPlaylistCleaner.Strategy.STRIP, result.strategy)
        assertEquals(0, MediaPlaylistCleaner.segmentCount(result.content))
        assertEquals(0, result.heldMs)
    }

    @Test
    fun holdGivesUpAfterItsLimitSoAStuckAdCannotHangTheLoaderForever() = runTest {
        val polls = CallCounter()
        val http = client {
            polls.incrementAndGet()
            respond(PrerollWindowTest.REAL_PREROLL_WINDOW, HttpStatusCode.OK)
        }
        val engine = engine()
        val result = cleaner(http, engine).clean(variantUrl, PrerollWindowTest.REAL_PREROLL_WINDOW, null, null)

        assertEquals(0, MediaPlaylistCleaner.segmentCount(result.content))
        assertEquals(20, polls.get(), "40s limit at one poll every 2s")
        assertEquals(AdBlockStatus.AD_BREAK_HELD, engine.status.value, "the pill says the break is being waited out, not that all is well")
    }

    @Test
    fun thePillSaysHeldWhileAnAllAdWindowIsHeldAndGreenOnlyOnceContentIsServed() = runTest {
        val engine = engine()
        val seenWhilePolling = mutableListOf<AdBlockStatus>()
        var polls = 0
        val http = client {
            seenWhilePolling += engine.status.value
            val body = if (++polls < 3) PrerollWindowTest.REAL_PREROLL_WINDOW else contentWindow(firstSequence = 2_963)
            respond(body, HttpStatusCode.OK)
        }
        val result = cleaner(http, engine).clean(variantUrl, PrerollWindowTest.REAL_PREROLL_WINDOW, null, null)

        assertTrue(MediaPlaylistCleaner.segmentCount(result.content) > 0)
        assertEquals(
            listOf(AdBlockStatus.AD_BREAK_HELD, AdBlockStatus.AD_BREAK_HELD, AdBlockStatus.AD_BREAK_HELD),
            seenWhilePolling,
            "never skipping or blocked over an empty picture",
        )
        assertEquals(AdBlockStatus.AD_BLOCKED, engine.status.value, "the served window is clean")
    }

    @Test
    fun aHoldThatEndsInStrippedContentSaysSkipping() = runTest {
        val engine = engine()
        var polls = 0
        val http = client {
            // Second poll: a window that is part ad, so stripping leaves content.
            respond(if (++polls < 2) PrerollWindowTest.REAL_PREROLL_WINDOW else partAdWindow(), HttpStatusCode.OK)
        }
        val result = cleaner(http, engine).clean(variantUrl, PrerollWindowTest.REAL_PREROLL_WINDOW, null, null)

        assertTrue(MediaPlaylistCleaner.segmentCount(result.content) > 0)
        assertEquals(AdBlockStatus.AD_FILTERED, engine.status.value)
    }

    @Test
    fun withoutHoldingAnEmptyStripStillSaysSkipping() = runTest {
        val engine = engine()
        cleaner(client { respond("", HttpStatusCode.OK) }, engine, hold = false)
            .clean(variantUrl, PrerollWindowTest.REAL_PREROLL_WINDOW, channelLogin = null, quality = null)

        assertEquals(AdBlockStatus.AD_FILTERED, engine.status.value)
    }

    @Test
    fun theCaptureRecordsWhatTwitchSentAndWhatThePlayerGot() = runTest {
        val clock = FakeClock()
        val capture = AdBreakCapture(nowMs = { clock.now }).also { it.enabled = true }
        val triggers = mutableListOf<String>()
        capture.onTrigger = { triggers += it }
        var polls = 0
        val http = client {
            respond(if (++polls < 8) PrerollWindowTest.REAL_PREROLL_WINDOW else contentWindow(firstSequence = 2_963), HttpStatusCode.OK)
        }
        cleaner(http, engine(), clock, capture = capture)
            .clean(variantUrl, PrerollWindowTest.REAL_PREROLL_WINDOW, channelLogin = null, quality = null)

        val (refreshes, _) = capture.snapshot()
        val last = refreshes.single()
        assertEquals("HOLD>CLEAN", last.outcome, "held 16 s, then clean content")
        assertEquals(16_000, last.heldMs)
        assertEquals(listOf("hold of 16 s"), triggers, "a hold past 15 s asks the host to save")
        assertTrue(AdMarkers.containsAds(last.upstream), "the upstream playlist is kept as received")
        assertFalse(AdMarkers.containsAds(last.served))
    }

    @Test
    fun aDisabledCaptureKeepsNothing() = runTest {
        val clock = FakeClock()
        val capture = AdBreakCapture(nowMs = { clock.now })
        cleaner(client { respond("", HttpStatusCode.OK) }, engine(), clock, hold = false, capture = capture)
            .clean(variantUrl, contentWindow(firstSequence = 100), channelLogin = null, quality = null)

        assertEquals(0, capture.snapshot().first.size)
    }

    @Test
    fun aHungRefetchCannotRunTheHoldPastItsLimit() = runTest {
        // On virtual time: every re-fetch hangs far longer than the hold. Each
        // poll is bounded, and the hold as a whole ends at its limit, rather
        // than at whatever the last poll that started inside it took.
        val config = MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                delay(60_000)
                respond(PrerollWindowTest.REAL_PREROLL_WINDOW, HttpStatusCode.OK)
            }
        }
        val http = HttpClient(MockEngine(config))
        val cleaner = MediaPlaylistCleaner(
            adBlockEngine = engine(),
            backupStreamResolver = BackupStreamResolver(http, StreamResolver(http, TwitchGqlClient(http))),
            httpClient = http,
            nowMs = { testScheduler.currentTime },
            holdEmptyWindows = true,
        )
        val result = cleaner.clean(variantUrl, PrerollWindowTest.REAL_PREROLL_WINDOW, null, null)

        assertEquals(0, MediaPlaylistCleaner.segmentCount(result.content))
        assertTrue(
            result.heldMs <= MediaPlaylistCleaner.DEFAULT_HOLD_MAX_MS + MediaPlaylistCleaner.DEFAULT_HOLD_FETCH_TIMEOUT_MS,
            "held ${result.heldMs} ms",
        )
        assertTrue(testScheduler.currentTime <= MediaPlaylistCleaner.MAX_HELD_REFRESH_MS, "${testScheduler.currentTime}")
    }

    @Test
    fun holdEndsAsSoonAsThePlayerCancelsTheRequest() = runTest {
        // Polls are strictly one after another, so a plain counter is safe here.
        var polls = 0
        val http = client {
            polls++
            respond(PrerollWindowTest.REAL_PREROLL_WINDOW, HttpStatusCode.OK)
        }
        val clock = FakeClock()
        val result = cleaner(http, engine(), clock).clean(
            variantUrl,
            PrerollWindowTest.REAL_PREROLL_WINDOW,
            channelLogin = null,
            quality = null,
            isCancelled = { polls >= 2 },
        )

        assertEquals(2, polls)
        assertEquals(0, MediaPlaylistCleaner.segmentCount(result.content))
    }

    @Test
    fun aHoldIsReportedWhileItLastsAndEndedWhenTheRequestIsDropped() = runTest {
        var polls = 0
        val http = client {
            polls++
            respond(PrerollWindowTest.REAL_PREROLL_WINDOW, HttpStatusCode.OK)
        }
        val reports = mutableListOf<Boolean>()
        var holdingDuringPoll = false
        val result = cleaner(http, engine(), onHold = { _, holding -> reports += holding }).clean(
            variantUrl,
            PrerollWindowTest.REAL_PREROLL_WINDOW,
            channelLogin = null,
            quality = null,
            isCancelled = { holdingDuringPoll = reports == listOf(true); polls >= 2 },
        )

        assertTrue(holdingDuringPoll, "the hold is reported before the first poll")
        assertEquals(listOf(true, false), reports, "a dropped request still ends the hold")
        assertEquals(0, MediaPlaylistCleaner.segmentCount(result.content))
    }

    @Test
    fun aRefreshThatIsNotHeldReportsNoHold() = runTest {
        val reports = mutableListOf<Boolean>()
        cleaner(client { respond("", HttpStatusCode.OK) }, engine(), onHold = { _, holding -> reports += holding })
            .clean(variantUrl, contentWindow(firstSequence = 100), channelLogin = null, quality = null)
        cleaner(client { respond("", HttpStatusCode.OK) }, engine(), hold = false, onHold = { _, holding -> reports += holding })
            .clean(variantUrl, PrerollWindowTest.REAL_PREROLL_WINDOW, channelLogin = null, quality = null)

        assertEquals(emptyList(), reports)
    }

    @Test
    fun holdStopsWhenTheVariantIsGone() = runTest {
        val http = client { respond("", HttpStatusCode.NotFound) }
        val result = cleaner(http, engine()).clean(variantUrl, PrerollWindowTest.REAL_PREROLL_WINDOW, null, null)

        assertEquals(2_000, result.heldMs, "one poll, then give the player its error")
    }

    @Test
    fun lowLatencyPromotesPrefetchHintsOnlyForASingleRendition() = runTest {
        val raw = contentWindow(firstSequence = 100) + "#EXT-X-TWITCH-PREFETCH:https://cdn.invalid/v1/segment/content-104\n"
        val http = client { respond("", HttpStatusCode.OK) }

        val single = cleaner(http, engine(), lowLatency = true)
            .clean(variantUrl, raw, channelLogin = null, quality = null, singleRendition = true)
        assertEquals(5, MediaPlaylistCleaner.segmentCount(single.content))
        assertFalse("#EXT-X-TWITCH-PREFETCH" in single.content)
        assertTrue("#EXT-X-TARGETDURATION:2" in single.content, single.content)

        // A player choosing quality by download speed would read a segment still
        // being written as a slow link, so it only gets the faster refresh.
        val auto = cleaner(http, engine(), lowLatency = true)
            .clean(variantUrl, raw, channelLogin = null, quality = null, singleRendition = false)
        assertEquals(4, MediaPlaylistCleaner.segmentCount(auto.content))
        assertTrue("#EXT-X-TARGETDURATION:2" in auto.content, auto.content)

        val off = cleaner(http, engine(), lowLatency = false)
            .clean(variantUrl, raw, channelLogin = null, quality = null, singleRendition = true)
        assertEquals(4, MediaPlaylistCleaner.segmentCount(off.content))
        assertTrue("#EXT-X-TARGETDURATION:5" in off.content, off.content)
    }

    @Test
    fun aStrippedAdWindowNeverKeepsPrefetchHints() = runTest {
        // Ads, no backup to swap to: the pod is stripped, and the hints (which can
        // be ad segments) go too, even with low latency on. Twitch's own target
        // duration stays, so the player's stuck-playlist timeout is unchanged.
        val raw = PrerollWindowTest.REAL_PREROLL_WINDOW + "\n#EXT-X-TWITCH-PREFETCH:https://cdn.invalid/v1/segment/next\n"
        val result = cleaner(client { respond("", HttpStatusCode.OK) }, engine(), hold = false, lowLatency = true)
            .clean(variantUrl, raw, channelLogin = null, quality = null, singleRendition = true)
        assertEquals(MediaPlaylistCleaner.Strategy.STRIP, result.strategy)
        assertFalse("#EXT-X-TWITCH-PREFETCH" in result.content)
        assertFalse("cdn.invalid/v1/segment/next" in result.content)
        val declared = raw.lines().first { it.startsWith("#EXT-X-TARGETDURATION:") }
        assertTrue(declared in result.content, result.content)
    }

    @Test
    fun adWindowSwapsToACleanBackupAtTheSameQuality() = runTest {
        // Real time: the backup timeout must not fire on runTest's virtual clock
        // while the mock engine answers on its own thread.
        withContext(Dispatchers.Default) {
            val http = client { request ->
                val url = request.url.toString()
                when {
                    request.url.host.contains("gql") ->
                        respond(TOKEN_JSON, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                    "usher" in url -> respond(BACKUP_MASTER, HttpStatusCode.OK)
                    "backup-720" in url -> respond(contentWindow(firstSequence = 7_000, liveSequence = 7_000), HttpStatusCode.OK)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }
            val engine = engine()
            val result = cleaner(http, engine).clean(
                variantUrl,
                PrerollWindowTest.REAL_PREROLL_WINDOW,
                channelLogin = "somechannel",
                quality = MediaPlaylistCleaner.VariantQuality("1280x720", 60.0),
            )

            assertEquals(MediaPlaylistCleaner.Strategy.BACKUP, result.strategy)
            assertEquals(PlayerTypeOrder.BACKUPS.first(), result.backupPlayerType)
            assertFalse(AdMarkers.containsAds(result.content))
            assertEquals(AdBlockStatus.AD_BLOCKED, engine.status.value)
        }
    }

    @Test
    fun aBackupThatAnswersWithAnErrorIsNotServedAsAdFree() = runTest {
        // An expired backup session answers 403 with a short error body: no ad markers,
        // but not a playlist either. The ad window is stripped instead of swapped for it.
        withContext(Dispatchers.Default) {
            val http = client { request ->
                val url = request.url.toString()
                when {
                    request.url.host.contains("gql") ->
                        respond(TOKEN_JSON, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                    "usher" in url -> respond(BACKUP_MASTER, HttpStatusCode.OK)
                    "backup-720" in url -> respond("""[{"error":"Forbidden"}]""", HttpStatusCode.Forbidden)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }
            val result = cleaner(http, engine()).clean(
                variantUrl,
                PrerollWindowTest.REAL_PREROLL_WINDOW,
                channelLogin = "somechannel",
                quality = MediaPlaylistCleaner.VariantQuality("1280x720", 60.0),
            )

            assertEquals(MediaPlaylistCleaner.Strategy.STRIP, result.strategy)
            assertTrue(result.content.trimStart().startsWith("#EXTM3U"), result.content)
        }
    }

    @Test
    fun backupSessionNumberingIsMappedOntoTheLiveSequence() = runTest {
        // Real time: the backup timeout must not fire on runTest's virtual clock
        // while the mock engine answers on its own thread.
        withContext(Dispatchers.Default) {
            val http = client { request ->
                val url = request.url.toString()
                when {
                    request.url.host.contains("gql") ->
                        respond(TOKEN_JSON, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                    "usher" in url -> respond(BACKUP_MASTER, HttpStatusCode.OK)
                    // A backup session counts from 3 while the broadcast is at 7,000.
                    "backup-720" in url -> respond(contentWindow(firstSequence = 3, liveSequence = 7_000), HttpStatusCode.OK)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }
            val result = cleaner(http, engine()).clean(
                variantUrl,
                PrerollWindowTest.REAL_PREROLL_WINDOW,
                channelLogin = "somechannel",
                quality = MediaPlaylistCleaner.VariantQuality("1280x720", 60.0),
            )

            assertTrue(result.sequenceNormalized)
            assertTrue("#EXT-X-MEDIA-SEQUENCE:7000" in result.content, result.content)
        }
    }

    private companion object {
        const val TOKEN_JSON = """{"data":{"streamPlaybackAccessToken":{"value":"{}","signature":"sig"}}}"""

        val BACKUP_MASTER = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=8000000,RESOLUTION=1920x1080,VIDEO="chunked",FRAME-RATE=60.000
            https://video-weaver.example.hls.ttvnw.net/v1/playlist/backup-1080.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720,VIDEO="720p60",FRAME-RATE=60.000
            https://video-weaver.example.hls.ttvnw.net/v1/playlist/backup-720.m3u8
        """.trimIndent()

        /** Two content segments, then two titled as ads: stripping leaves the content. */
        fun partAdWindow(firstSequence: Long = 2_963): String = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:3")
            appendLine("#EXT-X-TARGETDURATION:5")
            appendLine("#EXT-X-MEDIA-SEQUENCE:$firstSequence")
            for (i in 0 until 4) {
                appendLine("#EXTINF:2.000,${if (i < 2) "live" else "Amazon|4711"}")
                appendLine("https://cdn.invalid/v1/segment/${if (i < 2) "content" else "ad"}-${firstSequence + i}")
            }
        }

        fun contentWindow(firstSequence: Long, liveSequence: Long? = null): String = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:3")
            appendLine("#EXT-X-TARGETDURATION:5")
            appendLine("#EXT-X-MEDIA-SEQUENCE:$firstSequence")
            if (liveSequence != null) appendLine("#EXT-X-TWITCH-LIVE-SEQUENCE:$liveSequence")
            for (i in 0 until 4) {
                appendLine("#EXTINF:2.000,live")
                appendLine("https://cdn.invalid/v1/segment/content-${firstSequence + i}")
            }
        }
    }
}
