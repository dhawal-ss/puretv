package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.CallCounter
import com.puretv.twitch.core.model.EmoteProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class EmoteRetryTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val sevenTvGlobal = """{"emotes":[{"id":"1","name":"catJAM","flags":0,"data":{"animated":true,"flags":0}}]}"""
    private val bttvGlobal = """[{"id":"b1","code":"FeelsGood","imageType":"png"}]"""
    private val userPayload = """{"emote_set":{"id":"set1","emotes":[{"id":"9","name":"peepoHey","flags":0,"data":{"animated":false,"flags":0}}]}}"""
    private val setPayload = """{"id":"set1","emotes":[{"id":"9","name":"peepoHey","flags":0,"data":{"animated":false,"flags":0}},{"id":"10","name":"Clap","flags":0,"data":{"animated":false,"flags":0}}]}"""

    // ---- the retry helper ----

    @Test
    fun aMomentaryFailureIsRetriedAndTheLoadSucceeds() = runTest {
        val calls = CallCounter()
        val result = retryingProvider {
            if (calls.incrementAndGet() < 3) throw EmoteProviderException(503, "https://x.example/e") else "ok"
        }
        assertEquals("ok", result)
        assertEquals(3, calls.get())
    }

    @Test
    fun rateLimitAndServerErrorsAreRetriedButAForbiddenIsNot() = runTest {
        for (status in listOf(429, 500, 502, 503, 408)) {
            val calls = CallCounter()
            runCatching { retryingProvider { calls.incrementAndGet(); throw EmoteProviderException(status, "u") } }
            assertEquals(3, calls.get(), "$status is worth three tries")
        }
        for (status in listOf(400, 401, 403, 410)) {
            val calls = CallCounter()
            runCatching { retryingProvider { calls.incrementAndGet(); throw EmoteProviderException(status, "u") } }
            assertEquals(1, calls.get(), "$status will not change by asking again")
        }
    }

    @Test
    fun aDroppedConnectionIsRetried() = runTest {
        val calls = CallCounter()
        val result = retryingProvider { if (calls.incrementAndGet() == 1) throw RuntimeException("connection reset") else 7 }
        assertEquals(7, result)
    }

    @Test
    fun cancellationIsNeverRetried() = runTest {
        val calls = CallCounter()
        assertFailsWith<CancellationException> {
            retryingProvider { calls.incrementAndGet(); throw CancellationException("left the channel") }
        }
        assertEquals(1, calls.get())
    }

    // ---- through the repository ----

    @Test
    fun aSevenTvHiccupInTheMiddleOfAChannelLoadStillGivesTheEmotes() = runTest {
        val sevenTvCalls = CallCounter()
        val repo = EmoteRepository(
            HttpClient(MockEngine { request ->
                val url = request.url.toString()
                when {
                    "7tv.io/v3/users/twitch" in url ->
                        if (sevenTvCalls.incrementAndGet() == 1) respond("{}", HttpStatusCode.TooManyRequests, jsonHeaders)
                        else respond(userPayload, HttpStatusCode.OK, jsonHeaders)
                    "betterttv" in url || "frankerfacez" in url -> respond("""{"channelEmotes":[],"sharedEmotes":[],"sets":{}}""", HttpStatusCode.OK, jsonHeaders)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }),
            InMemoryEmoteCache(),
        )

        assertEquals(listOf("peepoHey"), repo.loadChannelEmotes("123", "chan").map { it.name })
        assertTrue(repo.degradedProviders.value.isEmpty(), "it recovered, so nothing is reported as down")
    }

    @Test
    fun whenTheUserPayloadKeepsFailingTheKnownSetIsFetchedDirectly() = runTest {
        var userUp = true
        val setCalls = CallCounter()
        val repo = EmoteRepository(
            HttpClient(MockEngine { request ->
                val url = request.url.toString()
                when {
                    "7tv.io/v3/users/twitch" in url ->
                        if (userUp) respond(userPayload, HttpStatusCode.OK, jsonHeaders)
                        else respond("{}", HttpStatusCode.ServiceUnavailable, jsonHeaders)
                    "7tv.io/v3/emote-sets/set1" in url -> { setCalls.incrementAndGet(); respond(setPayload, HttpStatusCode.OK, jsonHeaders) }
                    "betterttv" in url || "frankerfacez" in url -> respond("""{"channelEmotes":[],"sharedEmotes":[],"sets":{}}""", HttpStatusCode.OK, jsonHeaders)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }),
            InMemoryEmoteCache(),
        )
        repo.loadChannelEmotes("123", "chan") // learns that the channel uses set1

        userUp = false
        val loaded = repo.refreshChannelEmotes("123", "chan")

        assertEquals(setOf("peepoHey", "Clap"), loaded.map { it.name }.toSet(), "the set answered when the user payload did not")
        assertEquals(1, setCalls.get())
        assertTrue(repo.degradedProviders.value.isEmpty())
    }

    @Test
    fun theKnownSetSurvivesARestartSoTheFirstLoadAfterItCanFallBack() = runTest {
        val files = HashMap<String, String>()
        val store = object : com.puretv.twitch.core.storage.TextStore {
            override suspend fun read(name: String): String? = files[name]
            override suspend fun write(name: String, text: String) { files[name] = text }
        }
        fun engine(userUp: Boolean) = HttpClient(MockEngine { request ->
            val url = request.url.toString()
            when {
                "7tv.io/v3/users/twitch" in url ->
                    if (userUp) respond(userPayload, HttpStatusCode.OK, jsonHeaders) else respond("{}", HttpStatusCode.ServiceUnavailable, jsonHeaders)
                "7tv.io/v3/emote-sets/set1" in url -> respond(setPayload, HttpStatusCode.OK, jsonHeaders)
                "betterttv" in url || "frankerfacez" in url -> respond("""{"channelEmotes":[],"sharedEmotes":[],"sets":{}}""", HttpStatusCode.OK, jsonHeaders)
                else -> respond("", HttpStatusCode.NotFound)
            }
        })
        EmoteRepository(engine(userUp = true), PersistentEmoteCache(store)).loadChannelEmotes("123", "chan")
        assertEquals("set1", files["emotes-7tv-set-123"])

        // A new run (nothing in memory) whose 7TV user payload is down at once.
        val afterRestart = EmoteRepository(engine(userUp = false), PersistentEmoteCache(store))
        val loaded = afterRestart.refreshChannelEmotes("123", "chan")
        assertEquals(setOf("peepoHey", "Clap"), loaded.map { it.name }.toSet())
    }

    @Test
    fun withNoKnownSetAFailingUserPayloadIsReportedAsDownAndCacheKeepsServing() = runTest {
        val cache = InMemoryEmoteCache()
        val cached = com.puretv.twitch.core.model.ChannelEmote("9", "peepoHey", "https://cdn.7tv.app/emote/9/3x.webp", EmoteProvider.SEVENTV, animated = false)
        cache.putChannelEmotes("123", listOf(cached))
        val repo = EmoteRepository(
            HttpClient(MockEngine { request ->
                val url = request.url.toString()
                when {
                    "7tv.io" in url -> respond("{}", HttpStatusCode.BadGateway, jsonHeaders)
                    "betterttv" in url || "frankerfacez" in url -> respond("""{"channelEmotes":[],"sharedEmotes":[],"sets":{}}""", HttpStatusCode.OK, jsonHeaders)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }),
            cache,
        )

        val loaded = repo.loadChannelEmotes("123", "chan")

        assertEquals(listOf("peepoHey"), loaded.map { it.name })
        assertEquals(setOf(EmoteProvider.SEVENTV), repo.degradedProviders.value)
    }

    @Test
    fun aLaterSuccessClearsTheDownMark() = runTest {
        var up = false
        val repo = EmoteRepository(
            HttpClient(MockEngine { request ->
                val url = request.url.toString()
                when {
                    "emote-sets/global" in url -> if (up) respond(sevenTvGlobal, HttpStatusCode.OK, jsonHeaders) else respond("{}", HttpStatusCode.ServiceUnavailable, jsonHeaders)
                    "betterttv" in url -> respond(bttvGlobal, HttpStatusCode.OK, jsonHeaders)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }),
            InMemoryEmoteCache(),
        )
        repo.loadGlobalEmotes()
        assertEquals(setOf(EmoteProvider.SEVENTV), repo.degradedProviders.value)

        up = true
        repo.loadGlobalEmotes()
        assertTrue(repo.degradedProviders.value.isEmpty())
    }

    @Test
    fun refreshIgnoresTheRecentlyFetchedShortcut() = runTest {
        val calls = CallCounter()
        val repo = EmoteRepository(
            HttpClient(MockEngine { request ->
                val url = request.url.toString()
                when {
                    "7tv.io/v3/users/twitch" in url -> { calls.incrementAndGet(); respond(userPayload, HttpStatusCode.OK, jsonHeaders) }
                    "betterttv" in url || "frankerfacez" in url -> respond("""{"channelEmotes":[],"sharedEmotes":[],"sets":{}}""", HttpStatusCode.OK, jsonHeaders)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }),
            InMemoryEmoteCache(),
        )
        repo.loadChannelEmotes("123", "chan")
        repo.loadChannelEmotes("123", "chan")
        assertEquals(1, calls.get(), "an ordinary re-join within ten minutes reuses the cache")
        repo.refreshChannelEmotes("123", "chan")
        assertEquals(2, calls.get(), "the refresh button asks again")
    }
}
