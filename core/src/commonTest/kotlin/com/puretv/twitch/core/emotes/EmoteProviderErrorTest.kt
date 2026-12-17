package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.CallCounter
import com.puretv.twitch.core.model.ChannelEmote
import com.puretv.twitch.core.model.EmoteProvider
import com.puretv.twitch.core.storage.TextStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class EmoteProviderErrorTest {
    private class MapStore : TextStore {
        val files = HashMap<String, String>()
        override suspend fun read(name: String): String? = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
    }

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val bttvGlobal = """[{"id":"b1","code":"FeelsGood","imageType":"png"}]"""
    private val sevenTvGlobal = """{"emotes":[{"id":"1","name":"catJAM","flags":0,"data":{"animated":true,"flags":0}}]}"""
    private val sevenTvChannel = """{"emote_set":{"id":"set1","emotes":[{"id":"9","name":"peepoHey","flags":0,"data":{"animated":false,"flags":0}}]}}"""
    private val bttvChannel = """{"channelEmotes":[],"sharedEmotes":[]}"""
    private val ffzChannel = """{"sets":{}}"""
    private val rateLimited = """{"status":"Too Many Requests","error":"rate limited","error_code":0}"""

    /** Every provider answers normally unless [sevenTvChannelReply] / [sevenTvGlobalReply] say otherwise. */
    private fun client(
        sevenTvChannelReply: (suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData)? = null,
        sevenTvGlobalReply: (suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData)? = null,
        otherChannelsMissing: Boolean = false,
        requestTimeoutMs: Long? = null,
    ) = HttpClient(MockEngine { request ->
        val url = request.url.toString()
        when {
            "7tv.io/v3/emote-sets/global" in url ->
                sevenTvGlobalReply?.invoke(this, request) ?: respond(sevenTvGlobal, HttpStatusCode.OK, jsonHeaders)
            "7tv.io/v3/users/twitch" in url ->
                sevenTvChannelReply?.invoke(this, request) ?: respond(sevenTvChannel, HttpStatusCode.OK, jsonHeaders)
            "betterttv.net/3/cached/emotes/global" in url -> respond(bttvGlobal, HttpStatusCode.OK, jsonHeaders)
            otherChannelsMissing -> respond("""{"message":"not found"}""", HttpStatusCode.NotFound, jsonHeaders)
            "betterttv.net/3/cached/users" in url -> respond(bttvChannel, HttpStatusCode.OK, jsonHeaders)
            "frankerfacez" in url -> respond(ffzChannel, HttpStatusCode.OK, jsonHeaders)
            else -> respond("", HttpStatusCode.NotFound)
        }
    }) {
        // The app's shared client runs with a 15 s request timeout; tests shrink it.
        if (requestTimeoutMs != null) install(HttpTimeout) { requestTimeoutMillis = requestTimeoutMs }
    }

    @Test
    fun sevenTvJsonErrorKeepsCachedChannelEmotes() = runTest {
        val store = MapStore()
        val cached = ChannelEmote("9", "peepoHey", "https://cdn.7tv.app/emote/9/3x.webp", EmoteProvider.SEVENTV, animated = false)
        PersistentEmoteCache(store).putChannelEmotes("123", listOf(cached))
        val persisted = store.files.getValue("emotes-channel-123")
        val sevenTvCalls = CallCounter()
        var sevenTvUp = false
        val repo = EmoteRepository(
            client(sevenTvChannelReply = {
                sevenTvCalls.incrementAndGet()
                if (sevenTvUp) respond(sevenTvChannel, HttpStatusCode.OK, jsonHeaders)
                else respond(rateLimited, HttpStatusCode.TooManyRequests, jsonHeaders)
            }),
            PersistentEmoteCache(store),
        )

        val loaded = repo.loadChannelEmotes("123", "somechannel")

        assertEquals(listOf("peepoHey"), loaded.map { it.name }, "a 429 JSON body is not an empty set")
        assertEquals(persisted, store.files["emotes-channel-123"], "the good cached set must not be overwritten")

        sevenTvUp = true
        repo.loadChannelEmotes("123", "somechannel")
        assertEquals(4, sevenTvCalls.get(), "three tries failed, and a failed fetch must not hold off the next one")
    }

    @Test
    fun sevenTvJsonErrorOnGlobalDoesNotEndTheSession() = runTest {
        val calls = CallCounter()
        val repo = EmoteRepository(
            client(sevenTvGlobalReply = {
                if (calls.incrementAndGet() <= 3) respond("""{"error":"unavailable"}""", HttpStatusCode.ServiceUnavailable, jsonHeaders)
                else respond(sevenTvGlobal, HttpStatusCode.OK, jsonHeaders)
            }),
            InMemoryEmoteCache(),
        )

        assertEquals(listOf("FeelsGood"), repo.loadGlobalEmotes().map { it.name })
        assertEquals(setOf("FeelsGood", "catJAM"), repo.loadGlobalEmotes().map { it.name }.toSet())
    }

    @Test
    fun unknownSevenTvUserIsAnEmptySet() = runTest {
        val store = MapStore()
        val calls = CallCounter()
        val repo = EmoteRepository(
            client(
                sevenTvChannelReply = {
                    calls.incrementAndGet()
                    respond("""{"status":"Not Found","error_code":12000}""", HttpStatusCode.NotFound, jsonHeaders)
                },
                otherChannelsMissing = true,
            ),
            PersistentEmoteCache(store),
        )

        assertEquals(emptyList(), repo.loadChannelEmotes("123", "somechannel"))
        assertEquals("[]", store.files["emotes-channel-123"], "a channel without emotes is a settled answer")
        repo.loadChannelEmotes("123", "somechannel")
        assertEquals(1, calls.get(), "and counts as fresh, like any successful fetch")
    }

    @Test
    fun nullEmoteSetIsAnEmptySet() = runTest {
        val store = MapStore()
        val repo = EmoteRepository(
            client(sevenTvChannelReply = { respond("""{"id":"u1","emote_set":null}""", HttpStatusCode.OK, jsonHeaders) }),
            PersistentEmoteCache(store),
        )

        assertEquals(emptyList(), repo.loadChannelEmotes("123", "somechannel"))
        assertEquals("[]", store.files["emotes-channel-123"])
        assertNull(parseEmoteSetLookup(200, """{"id":"u1","emote_set":null}""", Json { ignoreUnknownKeys = true }))
    }

    @Test
    fun slowChannelPayloadUsesLongerTimeout() = runTest {
        // The shared client gives up after 300 ms here; the 7TV channel payload takes 1 s.
        fun slowClient() = client(
            sevenTvChannelReply = {
                delay(1_000)
                respond(sevenTvChannel, HttpStatusCode.OK, jsonHeaders)
            },
            requestTimeoutMs = 300,
        )

        val patient = EmoteRepository(slowClient(), InMemoryEmoteCache(), sevenTvChannelTimeout = 10.seconds)
        assertEquals(listOf("peepoHey"), patient.loadChannelEmotes("123", "somechannel").map { it.name })

        val impatient = EmoteRepository(slowClient(), InMemoryEmoteCache(), sevenTvChannelTimeout = 200.milliseconds)
        assertEquals(emptyList(), impatient.loadChannelEmotes("123", "somechannel"), "the per-request timeout is what applies")
    }

    @Test
    fun cancellationIsNotSwallowed() = runTest {
        assertFailsWith<CancellationException> { providerResult { throw CancellationException("left the channel") } }
        assertTrue(providerResult { error("provider down") }.isFailure)

        val store = MapStore()
        val requested = CompletableDeferred<Unit>()
        var hang = true
        val calls = CallCounter()
        val repo = EmoteRepository(
            client(sevenTvChannelReply = {
                calls.incrementAndGet()
                if (hang) {
                    requested.complete(Unit)
                    awaitCancellation()
                }
                respond(sevenTvChannel, HttpStatusCode.OK, jsonHeaders)
            }),
            PersistentEmoteCache(store),
        )

        val load = CoroutineScope(Dispatchers.Default).launch { repo.loadChannelEmotes("123", "somechannel") }
        requested.await()
        load.cancelAndJoin()

        assertTrue(load.isCancelled)
        assertNull(store.files["emotes-channel-123"], "a cancelled load persists nothing")
        hang = false
        assertEquals(listOf("peepoHey"), repo.loadChannelEmotes("123", "somechannel").map { it.name })
        assertEquals(2, calls.get(), "and does not count as a fresh fetch")
    }
}
