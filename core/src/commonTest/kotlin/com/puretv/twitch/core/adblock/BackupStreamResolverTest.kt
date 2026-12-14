package com.puretv.twitch.core.adblock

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
class BackupStreamResolverTest {

    private class Backend {
        val mints = mutableMapOf<String, Int>()
        val mintDelayMs = mutableMapOf<String, Long>()
        val failingMints = mutableSetOf<String>()
        var mediaStatus = HttpStatusCode.OK
        var mediaDelayMs = 100L
    }

    private fun TestScope.client(backend: Backend): HttpClient {
        val config = MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                val url = request.url.toString()
                when {
                    request.url.host.contains("gql") -> {
                        val type = Regex("\"playerType\":\"([^\"]+)\"").find((request.body as TextContent).text)!!.groupValues[1]
                        backend.mints[type] = (backend.mints[type] ?: 0) + 1
                        delay(backend.mintDelayMs[type] ?: 100)
                        if (type in backend.failingMints) {
                            respond("""{"errors":[{"message":"boom"}]}""", HttpStatusCode.OK, JSON)
                        } else {
                            respond("""{"data":{"streamPlaybackAccessToken":{"value":"{\"t\":\"$type\"}","signature":"s"}}}""", HttpStatusCode.OK, JSON)
                        }
                    }
                    "usher" in url -> {
                        val type = Regex("\"t\":\"([^\"]+)\"").find(request.url.parameters["token"].orEmpty())!!.groupValues[1]
                        respond(master(type), HttpStatusCode.OK)
                    }
                    "/media-" in url -> {
                        delay(backend.mediaDelayMs)
                        if (backend.mediaStatus == HttpStatusCode.OK) respond(CLEAN_MEDIA, HttpStatusCode.OK)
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

    private companion object {
        val JSON = headersOf(HttpHeaders.ContentType, "application/json")

        fun master(type: String) = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720,VIDEO="720p60",FRAME-RATE=60.000
            https://video-weaver.example.hls.ttvnw.net/v1/playlist/media-$type.m3u8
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
