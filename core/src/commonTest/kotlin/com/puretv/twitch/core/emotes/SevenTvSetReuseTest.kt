package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.CallCounter
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SevenTvSetReuseTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun client(sevenTvUser: String?, sevenTvUserCalls: CallCounter) = HttpClient(MockEngine { request ->
        val url = request.url.toString()
        when {
            "7tv.io/v3/users/twitch" in url -> {
                sevenTvUserCalls.incrementAndGet()
                if (sevenTvUser == null) respond("""{"error":"user not found"}""", HttpStatusCode.NotFound, jsonHeaders)
                else respond(sevenTvUser, HttpStatusCode.OK, jsonHeaders)
            }
            "betterttv.net/3/cached/users" in url -> respond("""{"channelEmotes":[],"sharedEmotes":[]}""", HttpStatusCode.OK, jsonHeaders)
            "frankerfacez" in url -> respond("""{"sets":{}}""", HttpStatusCode.OK, jsonHeaders)
            else -> respond("", HttpStatusCode.NotFound)
        }
    })

    @Test
    fun theChannelFetchRemembersItsSet() = runTest {
        val calls = CallCounter()
        val withSet = EmoteRepository(client("""{"emote_set":{"id":"set1","emotes":[]}}""", calls), InMemoryEmoteCache())
        assertNull(withSet.sevenTvEmoteSet("123"), "nothing is known before a fetch")
        withSet.loadChannelEmotes("123", "somechannel")
        assertEquals(SevenTvEmoteSetRef("set1"), withSet.sevenTvEmoteSet("123"))

        val noSet = EmoteRepository(client("""{"emote_set":null}""", calls), InMemoryEmoteCache())
        noSet.loadChannelEmotes("123", "somechannel")
        assertEquals(SevenTvEmoteSetRef(null), noSet.sevenTvEmoteSet("123"))

        val noAccount = EmoteRepository(client(null, calls), InMemoryEmoteCache())
        noAccount.loadChannelEmotes("123", "somechannel")
        assertEquals(SevenTvEmoteSetRef(null), noAccount.sevenTvEmoteSet("123"))
    }

    @Test
    fun aKnownSetSkipsTheLookup() = runTest {
        val calls = CallCounter()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // A known "no set" and no cosmetics leaves nothing to subscribe to: no request at all.
            val known = SevenTvEventClient(client(null, calls), scope)
            known.connect("123", knownSet = SevenTvEmoteSetRef(null))
            known.connectionForTest?.join()
            assertEquals(0, calls.get())

            // Without one, the client still looks the set up itself.
            val unknown = SevenTvEventClient(client(null, calls), scope)
            unknown.connect("123")
            unknown.connectionForTest?.join()
            assertEquals(1, calls.get())
        } finally {
            scope.cancel()
        }
    }
}
