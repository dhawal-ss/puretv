package com.puretv.twitch.core.adblock

import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.stream.PlayableStreamCache
import com.puretv.twitch.core.stream.StreamResolver
import com.puretv.twitch.core.stream.TwitchGqlClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The backup swap under slow and failing mints, on virtual time: the mock
 * engine runs on the test scheduler, so a 5 s mint really takes 5 s against
 * the cleaner's budget.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class BackupStreamResolverTest {

    private class Backend {
        val mints = mutableMapOf<String, Int>()
        val mintDelayMs = mutableMapOf<String, Long>()
        val failingMints = mutableSetOf<String>()
        val resolutions = mutableMapOf<String, String>()
        val extra1080 = mutableSetOf<String>()
        val mediaRequests = mutableListOf<String>()
        val frameRates = mutableMapOf<String, Double>()
        val emptyMedia = mutableSetOf<String>()
        var mediaStatus = HttpStatusCode.OK
        var mediaDelayMs = 100L
        /** Sessions of a type up to this mint number show an ad (a break every session is in). */
        val adUntilMint = mutableMapOf<String, Int>()
    }

    private fun TestScope.client(backend: Backend): HttpClient {
        val config = MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                val url = request.url.toString()
                when {
                    request.url.host.contains("gql") -> {
                        val type = Regex("\"playerType\":\"([^\"]+)\"").find((request.body as TextContent).text)!!.groupValues[1]
                        val n = (backend.mints[type] ?: 0) + 1
                        backend.mints[type] = n
                        delay(backend.mintDelayMs[type] ?: 100)
                        if (type in backend.failingMints) {
                            respond("""{"errors":[{"message":"boom"}]}""", HttpStatusCode.OK, JSON)
                        } else {
                            respond("""{"data":{"streamPlaybackAccessToken":{"value":"{\"t\":\"$type\",\"n\":$n}","signature":"s"}}}""", HttpStatusCode.OK, JSON)
                        }
                    }
                    "usher" in url -> {
                        val type = Regex("\"t\":\"([^\"]+)\"").find(request.url.parameters["token"].orEmpty())!!.groupValues[1]
                        val n = Regex("\"n\":(\\d+)").find(request.url.parameters["token"].orEmpty())?.groupValues?.get(1) ?: "1"
                        respond(
                            master(type, n)
                                .replace("1280x720", backend.resolutions[type] ?: "1280x720")
                                .replace("60.000", (backend.frameRates[type] ?: 60.0).toString()) +
                                if (type in backend.extra1080) {
                                    "\n#EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080,VIDEO=\"chunked\",FRAME-RATE=60.000\n" +
                                        "https://video-edge.example/media-$type-$n-hd.m3u8"
                                } else "",
                            HttpStatusCode.OK,
                        )
                    }
                    "/media-" in url -> {
                        backend.mediaRequests += url
                        delay(backend.mediaDelayMs)
                        val (type, n) = Regex("/media-([^-]+)-(\\d+)").find(url)!!.destructured
                        val ad = n.toInt() <= (backend.adUntilMint[type] ?: 0)
                        if (type in backend.emptyMedia) respond("#EXTM3U\n#EXT-X-TARGETDURATION:2")
                        else if (backend.mediaStatus == HttpStatusCode.OK) respond(if (ad) AD_MEDIA else CLEAN_MEDIA, HttpStatusCode.OK)
                        else respond("""[{"error":"x"}]""", backend.mediaStatus)
                    }
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }
        }
        return HttpClient(MockEngine(config))
    }

    private fun TestScope.resolver(http: HttpClient, types: List<String> = listOf("slow", "quick")) = BackupStreamResolver(
        http,
        StreamResolver(http, TwitchGqlClient(http)),
        backupPlayerTypes = types,
        scope = backgroundScope,
    )

    private suspend fun BackupStreamResolver.resolve(nowMs: Long, budgetMs: Long = Long.MAX_VALUE) =
        resolveAdFreeMediaPlaylist("somechannel", "1280x720", 60.0, nowMs, budgetMs = budgetMs)

    @Test
    fun onlyOpeningAtHighQualityChecksForAnUpgradeAndReusesTheWinningMaster() = runTest {
        val backend = Backend().apply { extra1080 += "quick" }
        val http = client(backend)
        val backups = resolver(http)
        val cache = PlayableStreamCache(StreamResolver(http, TwitchGqlClient(http)), scope = backgroundScope, backups = backups)
        cache.prewarm("SomeChannel")
        delay(200)
        val low = cache.get("somechannel", StreamQuality.P720P60)
        assertEquals(mapOf("embed" to 1), backend.mints)
        val first = async { cache.get("somechannel", StreamQuality.SOURCE) }
        val best = cache.get("SomeChannel", StreamQuality.P1080P60)
        assertEquals(best, first.await())
        assertEquals(best, cache.get("somechannel"))
        assertTrue(best.masterUrl != low.masterUrl)
        assertEquals(best.rawContent, cache.masterBody(best.masterUrl))
        assertEquals(setOf("1920x1080", "1280x720"), best.variants.map { it.resolution }.toSet())
        assertTrue(backend.mediaRequests.single().endsWith("quick-1-hd.m3u8"))
        // The next ad must have a separate backup session.
        backups.prewarm("somechannel", nowMs = 1_000)
        delay(200)
        assertEquals(mapOf("embed" to 1, "quick" to 2, "slow" to 1), backend.mints)
    }

    @Test
    fun aSlowAdBearingOrIncompleteUpgradeLeavesThePrimaryUsable() = runTest {
        val backend = Backend().apply {
            extra1080 += "slow"
            adUntilMint["slow"] = 1
            resolutions["quick"] = "1920x1080" // no 720p rendition
        }
        val http = client(backend)
        val cache = PlayableStreamCache(StreamResolver(http, TwitchGqlClient(http)), scope = backgroundScope, backups = resolver(http))
        val regular = cache.get("somechannel")
        assertEquals("1280x720", regular.variants.single().resolution)
        assertTrue(backend.mediaRequests.single().endsWith("slow-1-hd.m3u8"))
        backend.mediaDelayMs = 5_000
        val before = currentTime
        assertEquals("1280x720", cache.get("second").variants.single().resolution)
        assertTrue(currentTime - before <= 600, "startup adds at most 500 ms after the 100 ms primary")
    }

    @Test
    fun fullHdStartupDoesNotWaitForBackups() = runTest {
        val backend = Backend().apply { extra1080 += "embed" }
        val http = client(backend)
        val cache = PlayableStreamCache(StreamResolver(http, TwitchGqlClient(http)), scope = backgroundScope, backups = resolver(http))
        cache.get("somechannel")
        assertEquals(mapOf("embed" to 1), backend.mints)
        assertTrue(backend.mediaRequests.isEmpty())
    }

    @Test
    fun aClean1080p60BeatsAPreferred720pEvenIfItArrivesLater() = runTest {
        val backend = Backend().apply {
            resolutions["quick"] = "1920x1080"
            frameRates["quick"] = 59.94
            mintDelayMs["quick"] = 225
        }
        val result = resolver(client(backend)).resolveAdFreeMediaPlaylist("somechannel", "1920x1080", 60.0, 0)
        assertEquals("quick", result?.playerType)
        assertTrue(result!!.exactMatch)
    }

    @Test
    fun aClean60fpsBeats30fpsButAnAdOrEmptyWindowNeverWins() = runTest {
        val backend = Backend().apply { frameRates["slow"] = 30.0 }
        val resolver = resolver(client(backend))
        assertEquals("quick", resolver.resolve(0)?.playerType)
        backend.adUntilMint["quick"] = 1
        assertEquals("slow", resolver.resolve(2_000)?.playerType)
        backend.emptyMedia += "quick"
        assertEquals("slow", resolver.resolve(4_000)?.playerType)
    }

    @Test
    fun aSlowUpgradeDoesNotStallTheFallbackOrGetCancelled() = runTest {
        val backend = Backend().apply {
            resolutions["slow"] = "852x480"
            mintDelayMs["quick"] = 2_000
        }
        val resolver = resolver(client(backend))
        val first = resolver.resolve(0, budgetMs = 3_000)
        assertEquals("slow", first?.playerType)
        assertEquals(false, first?.exactMatch)
        assertTrue(currentTime < 700)
        delay(2_000)
        assertEquals("quick", resolver.resolve(2_500)?.playerType)
        assertEquals(1, backend.mints["quick"])
    }

    @Test
    fun bestAvailableCleanFallbackWinsAtTheDeadline() = runTest {
        val backend = Backend().apply {
            resolutions["slow"] = "640x360"
            mintDelayMs["late"] = 5_000
            resolutions["late"] = "1920x1080"
        }
        val resolver = resolver(client(backend), listOf("late", "slow", "quick"))
        val result = resolver.resolveAdFreeMediaPlaylist("somechannel", "1920x1080", 60.0, 0, budgetMs = 280)
        assertEquals("quick", result?.playerType)
        assertTrue(currentTime <= 280)
    }

    @Test
    fun aMintThatOutlastsTheRefreshIsNotRecordedAsAFailure() = runTest {
        val backend = Backend().apply { mintDelayMs["slow"] = 5_000 }
        val resolver = resolver(client(backend), types = listOf("slow"))

        // The refresh's wait runs out while "slow" is still minting.
        assertNull(withTimeoutOrNull(4_000) { resolver.resolve(nowMs = 0) })

        // The same mint is still the one in flight (no second GQL call) and it
        // lands: the next refresh gets its clean playlist, where the old code
        // had recorded the timeout as a failure and put the type in backoff.
        val next = withTimeoutOrNull(4_000) { resolver.resolve(nowMs = 4_000) }
        assertNotNull(next)
        assertEquals("slow", next.playerType)
        assertEquals(1, backend.mints["slow"])
    }

    @Test
    fun aQuickSecondChoiceIsUsedWhileTheFirstIsStillMinting() = runTest {
        val backend = Backend().apply { mintDelayMs["slow"] = 5_000 }
        val resolver = resolver(client(backend))

        // Both are asked at once; when the budget runs out the clean answer
        // already in is taken rather than thrown away.
        assertEquals("quick", resolver.resolve(nowMs = 0, budgetMs = 700)?.playerType)
        delay(6_000)
        // Once the preferred type has its master, it wins again.
        assertEquals("slow", resolver.resolve(nowMs = 6_000, budgetMs = 700)?.playerType)
        assertEquals(1, backend.mints["slow"])
    }

    @Test
    fun aFailedFirstChoiceLeavesTheOthersUsable() = runTest {
        val backend = Backend().apply {
            mintDelayMs["slow"] = 5_000
            failingMints += "slow"
        }
        val resolver = resolver(client(backend))

        assertNull(withTimeoutOrNull(300) { resolver.resolve(nowMs = 0) })
        delay(6_000)
        // "slow" has now really failed and is in backoff; "quick" was never
        // touched by the timeout and resolves at once.
        assertEquals("quick", withTimeoutOrNull(700) { resolver.resolve(nowMs = 6_000) }?.playerType)
        assertEquals(1, backend.mints["slow"])
    }

    @Test
    fun aRealFailureIsRememberedForTheBackoff() = runTest {
        val backend = Backend().apply { failingMints += setOf("slow", "quick") }
        val resolver = resolver(client(backend))

        assertNull(resolver.resolve(nowMs = 0))
        assertNull(resolver.resolve(nowMs = 2_000))
        assertEquals(1, backend.mints["slow"], "a failed mint is not retried on every refresh")
        assertEquals(1, backend.mints["quick"])
    }

    @Test
    fun aPrewarmedBackupAnswersTheFirstAdWithoutAMint() = runTest {
        val backend = Backend()
        val resolver = resolver(client(backend))

        resolver.prewarm("somechannel", nowMs = 0)
        resolver.prewarm("somechannel", nowMs = 0)
        delay(1_000)
        assertEquals(1, backend.mints["slow"], "prewarm is single-flight per channel and type")

        val before = currentTime
        assertEquals("slow", resolver.resolve(nowMs = 60_000, budgetMs = 700)?.playerType)
        assertTrue(currentTime - before <= backend.mediaDelayMs, "only the media fetch was waited on")
        assertEquals(1, backend.mints["slow"])
    }

    @Test
    fun aHungBackupEdgeIsBoundedPerRequest() = runTest {
        val backend = Backend().apply { mediaDelayMs = 20_000 }
        val resolver = resolver(client(backend), types = listOf("slow"))

        val before = currentTime
        assertNull(resolver.resolve(nowMs = 0))
        assertTrue(currentTime - before < 4_000, "waited ${currentTime - before} ms on a hung edge")
    }

    @Test
    fun onlyAClientErrorDropsTheCachedMaster() = runTest {
        val backend = Backend()
        val resolver = resolver(client(backend), types = listOf("slow"))

        backend.mediaStatus = HttpStatusCode.ServiceUnavailable
        assertNull(resolver.resolve(nowMs = 0))
        assertNull(resolver.resolve(nowMs = 2_000))
        assertEquals(1, backend.mints["slow"], "a 5xx says nothing about the token")

        backend.mediaStatus = HttpStatusCode.Forbidden
        assertNull(resolver.resolve(nowMs = 4_000))
        backend.mediaStatus = HttpStatusCode.OK
        assertEquals("slow", resolver.resolve(nowMs = 6_000)?.playerType)
        assertEquals(2, backend.mints["slow"], "a 403 means the session is gone: mint a fresh one")
    }


    // ---- Rescue: every cached session is in the break ---------------------------------

    private fun TestScope.rescuer(http: HttpClient, maxPerWindow: Int = 30) = BackupStreamResolver(
        http,
        StreamResolver(http, TwitchGqlClient(http)),
        backupPlayerTypes = listOf("slow", "quick"),
        scope = backgroundScope,
        rescuePlayerTypes = listOf("embed", "slow", "quick"),
        rescueMaxPerWindow = maxPerWindow,
    )

    @Test
    fun whenEveryBackupShowsTheAdAFreshPrimarySessionFillsTheNextRefresh() = runTest {
        val backend = Backend().apply { adUntilMint["slow"] = 1; adUntilMint["quick"] = 1 }
        val resolver = rescuer(client(backend))

        // Both cached sessions are in the break: nothing now, and the refresh does not wait on a rescue.
        val before = currentTime
        assertNull(resolver.resolve(nowMs = 0, budgetMs = 3_000))
        assertTrue(currentTime - before < 1_000, "the refresh is not held up by the rescue")
        delay(1_000)
        // A fresh session of the primary type was opened in the background, and it is clean.
        assertEquals("embed*", resolver.resolve(nowMs = 2_000, budgetMs = 3_000)?.playerType)
        assertEquals(1, backend.mints["embed"])
        assertEquals(1, backend.mints["slow"], "one fresh session per rescue, not one of every type")
        assertEquals(1, backend.mints["quick"])
    }

    @Test
    fun aRescuedSessionStaysServableOnItsOwn() = runTest {
        val backend = Backend().apply { adUntilMint["slow"] = 1; adUntilMint["quick"] = 1 }
        val resolver = rescuer(client(backend))
        assertNull(resolver.resolve(nowMs = 0))
        delay(1_000)
        // The cleaner keeps serving a backup by asking for that one type (the sticky backup).
        val sticky = resolver.resolveAdFreeMediaPlaylist("somechannel", "1280x720", 60.0, 2_000, onlyPlayerType = "embed*")
        assertEquals("embed*", sticky?.playerType)
        assertEquals(1, backend.mints["embed"], "served from the rescue's cached master")
    }

    @Test
    fun whenTheFreshPrimaryIsInTheBreakTooTheNextRescueTriesTheNextType() = runTest {
        val backend = Backend().apply {
            adUntilMint["slow"] = 1; adUntilMint["quick"] = 1
            adUntilMint["embed"] = 1 // the first fresh primary session is in the break as well
        }
        val resolver = rescuer(client(backend))
        var now = 0L
        var found: BackupStreamResolver.BackupResult? = null
        while (found == null && now <= 30_000) {
            found = resolver.resolve(nowMs = now)
            delay(2_000)
            now += 2_000
        }
        // 0 s: fresh embed (ad); 10 s: fresh slow (its second session, clean).
        assertEquals("slow*", found?.playerType)
        assertTrue(now in 10_000..14_000, "filled ${now / 1000} s into the break")
        assertEquals(1, backend.mints["embed"])
    }

    @Test
    fun errorsAloneDoNotStartARescue() = runTest {
        val backend = Backend().apply { failingMints += setOf("slow", "quick") }
        val resolver = rescuer(client(backend))
        assertNull(resolver.resolve(nowMs = 0))
        delay(1_000)
        assertNull(backend.mints["embed"], "a failure is not a break: no fresh sessions")
    }

    @Test
    fun rescuesAreSpacedAndCapped() = runTest {
        val backend = Backend().apply {
            // Every session of every type is in the break, fresh ones included.
            adUntilMint["slow"] = 99; adUntilMint["quick"] = 99; adUntilMint["embed"] = 99
        }
        val resolver = rescuer(client(backend))
        var now = 0L
        repeat(60) { // two minutes of refreshes, two seconds apart
            resolver.resolve(nowMs = now)
            delay(2_000)
            now += 2_000
        }
        // One fresh session every 10 s, in turn: 12 in two minutes, 4 of each type.
        assertEquals(4, backend.mints["embed"])
        assertEquals(1 + 4, backend.mints["slow"])
        assertEquals(1 + 4, backend.mints["quick"])

        val capped = Backend().apply { adUntilMint["slow"] = 99; adUntilMint["quick"] = 99; adUntilMint["embed"] = 99 }
        val limited = rescuer(client(capped), maxPerWindow = 2)
        now = 0L
        repeat(60) { limited.resolve(nowMs = now); delay(2_000); now += 2_000 }
        assertEquals(1, capped.mints["embed"])
        assertEquals(1 + 1, capped.mints["slow"], "no more than the cap in the window")
    }

    @Test
    fun aLaterBreakStartsAgainFromThePrimaryType() = runTest {
        val backend = Backend().apply { adUntilMint["slow"] = 99; adUntilMint["quick"] = 99; adUntilMint["embed"] = 99 }
        val resolver = rescuer(client(backend))
        resolver.resolve(nowMs = 0)        // rescue: embed
        delay(12_000)
        resolver.resolve(nowMs = 12_000)   // same break: slow
        delay(120_000)
        resolver.resolve(nowMs = 132_000)  // a new break: embed again
        delay(1_000)
        assertEquals(2, backend.mints["embed"])
    }

    private companion object {
        val JSON = headersOf(HttpHeaders.ContentType, "application/json")

        fun master(type: String, n: String = "1") = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720,VIDEO="720p60",FRAME-RATE=60.000
            https://video-weaver.example.hls.ttvnw.net/v1/playlist/media-$type-$n.m3u8
        """.trimIndent()

        val AD_MEDIA = """
            #EXTM3U
            #EXT-X-TARGETDURATION:2
            #EXT-X-MEDIA-SEQUENCE:10
            #EXT-X-DATERANGE:ID="stitched-ad-1",CLASS="twitch-stitched-ad",START-DATE="2026-01-01T00:00:00Z",DURATION=30.0
            #EXTINF:2.000,Amazon|123
            https://video-edge.example.hls.ttvnw.net/v1/segment/a10.ts
        """.trimIndent()

        val CLEAN_MEDIA = """
            #EXTM3U
            #EXT-X-TARGETDURATION:2
            #EXT-X-MEDIA-SEQUENCE:10
            #EXTINF:2.000,live
            https://video-edge.example.hls.ttvnw.net/v1/segment/c10.ts
        """.trimIndent()
    }
}
