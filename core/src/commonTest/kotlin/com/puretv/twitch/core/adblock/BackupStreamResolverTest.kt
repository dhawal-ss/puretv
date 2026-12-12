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
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The backup swap under slow and failing mints, on virtual time: the mock
 * engine runs on the test scheduler, so a 5 s mint really takes 5 s against
 * the cleaner's 4 s budget.
 */
class BackupStreamResolverTest {

    private class Backend {
        val mints = mutableMapOf<String, Int>()
        val mintDelayMs = mutableMapOf<String, Long>()
        val failingMints = mutableSetOf<String>()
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
                    "/media-" in url -> respond(CLEAN_MEDIA, HttpStatusCode.OK)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }
        }
        return HttpClient(MockEngine(config))
    }

    private fun TestScope.resolver(http: HttpClient) = BackupStreamResolver(
        http,
        StreamResolver(http, TwitchGqlClient(http)),
        backupPlayerTypes = listOf("slow", "quick"),
        scope = backgroundScope,
    )

    private suspend fun BackupStreamResolver.resolve(nowMs: Long) =
        resolveAdFreeMediaPlaylist("somechannel", "1280x720", 60.0, nowMs)

    @Test
    fun aMintThatOutlastsTheRefreshIsNotRecordedAsAFailure() = runTest {
        val backend = Backend().apply { mintDelayMs["slow"] = 5_000 }
        val resolver = resolver(client(backend))

        // The refresh's budget runs out while "slow" is still minting.
        assertNull(withTimeoutOrNull(4_000) { resolver.resolve(nowMs = 0) })

        // Two seconds later the same mint is still the one in flight (no second
        // GQL call) and it lands: the next refresh gets its clean playlist,
        // where the old code had put "slow" and "quick" in a 15 s backoff.
        val next = withTimeoutOrNull(4_000) { resolver.resolve(nowMs = 6_000) }
        assertNotNull(next)
        assertEquals("slow", next.playerType)
        assertEquals(1, backend.mints["slow"])
        assertNull(backend.mints["quick"], "the cancelled refresh must not go on to the next type")
    }

    @Test
    fun aCancelledWaitLeavesTheOtherBackupsUsable() = runTest {
        val backend = Backend().apply {
            mintDelayMs["slow"] = 5_000
            failingMints += "slow"
        }
        val resolver = resolver(client(backend))

        assertNull(withTimeoutOrNull(4_000) { resolver.resolve(nowMs = 0) })
        delay(2_000)
        // "slow" has now really failed and is in backoff; "quick" was never
        // touched by the timeout and resolves at once.
        val next = withTimeoutOrNull(4_000) { resolver.resolve(nowMs = 6_000) }
        assertEquals("quick", next?.playerType)
        assertEquals(1, backend.mints["slow"])
        assertEquals(1, backend.mints["quick"])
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
