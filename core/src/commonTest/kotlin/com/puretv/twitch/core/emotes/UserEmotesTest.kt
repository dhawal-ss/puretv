package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.api.emoteSetChunks
import com.puretv.twitch.core.chat.buildSelfEcho
import com.puretv.twitch.core.di.buildKtorClient
import com.puretv.twitch.core.model.ChannelEmote
import com.puretv.twitch.core.model.EmoteProvider
import com.puretv.twitch.core.model.MessagePart
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UserEmotesTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    // Shaped like the GET /chat/emotes/user example on dev.twitch.tv.
    private fun userEmotesPage(names: List<Pair<String, String>>, cursor: String?): String {
        val data = names.joinToString(",") { (name, type) ->
            """{"id":"id_$name","name":"$name","emote_type":"$type","emote_set_id":"1","owner_id":"9",""" +
                """"format":["static"],"scale":["1.0","2.0","3.0"],"theme_mode":["light","dark"]}"""
        }
        val pagination = if (cursor == null) "{}" else """{"cursor":"$cursor"}"""
        return """{"data":[$data],"template":"https://static-cdn.jtvnw.net/emoticons/v2/{{id}}/{{format}}/{{theme_mode}}/{{scale}}","pagination":$pagination}"""
    }

    private fun validate(scopes: List<String>) =
        """{"client_id":"x","login":"me","scopes":${scopes.joinToString(",", "[", "]") { "\"$it\"" }},"user_id":"42","expires_in":5000}"""

    @Test fun emoteSetIdsGoOutInChunksOf25() {
        val ids = (1..60).map { it.toString() } + listOf("", " 3 ", "7")
        val chunks = emoteSetChunks(ids)
        assertEquals(listOf(25, 25, 10), chunks.map { it.size })
        assertEquals((1..60).map { it.toString() }, chunks.flatten(), "blanks and repeats dropped, order kept")
        assertTrue(emoteSetChunks(emptyList()).isEmpty())
    }

    @Test fun userEmotesFollowPagesAndSkipGlobals() = runTest {
        val seen = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            seen += request
            when {
                request.url.encodedPath.endsWith("/oauth2/validate") ->
                    respond(validate(listOf("chat:read", "user:read:emotes")), HttpStatusCode.OK, jsonHeaders)
                request.url.parameters["after"] == null ->
                    respond(userEmotesPage(listOf("subHype" to "subscriptions", "Kappa" to "globals"), "P2"), HttpStatusCode.OK, jsonHeaders)
                else ->
                    respond(userEmotesPage(listOf("bitsWow" to "bitstier", SMILEY_PATTERN_JSON to "smilies"), null), HttpStatusCode.OK, jsonHeaders)
            }
        }
        val repo = UserEmoteRepository(TwitchApiClient(buildKtorClient(engine)) { "token" })

        val emotes = repo.load("42", broadcasterId = "1000")

        assertEquals(listOf("subHype", "bitsWow"), emotes.map { it.name })
        assertTrue(emotes.all { it.provider == EmoteProvider.TWITCH })
        val first = seen.first { it.url.encodedPath.endsWith("/chat/emotes/user") }
        assertEquals("42", first.url.parameters["user_id"])
        assertEquals("1000", first.url.parameters["broadcaster_id"])

        // Cached for the session: asking again makes no request.
        val before = seen.size
        repo.load("42", broadcasterId = "1000")
        assertEquals(before, seen.size)
    }

    @Test fun anOldSignInFallsBackToChatsEmoteSets() = runTest {
        val setRequests = mutableListOf<List<String>>()
        var userEmoteCalls = 0
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            when {
                // validate is down, so the full list is tried and refused for the scope.
                path.endsWith("/oauth2/validate") -> respond("", HttpStatusCode.ServiceUnavailable)
                path.endsWith("/chat/emotes/user") -> {
                    userEmoteCalls++
                    respond(
                        """{"error":"Unauthorized","status":401,"message":"Missing scope: user:read:emotes"}""",
                        HttpStatusCode.Unauthorized,
                        jsonHeaders,
                    )
                }
                path.endsWith("/chat/emotes/set") -> {
                    setRequests += request.url.parameters.getAll("emote_set_id").orEmpty()
                    respond(userEmotesPage(listOf("subHype" to "subscriptions", "Kappa" to "globals"), null), HttpStatusCode.OK, jsonHeaders)
                }
                else -> error("unexpected $path")
            }
        }
        val repo = UserEmoteRepository(TwitchApiClient(buildKtorClient(engine)) { "token" })

        // Before chat has sent its emote sets there is nothing to fall back on.
        assertTrue(repo.load("42", "1000").isEmpty())

        val sets = listOf("0") + (1..30).map { "set$it" }
        val emotes = repo.load("42", "1000", sets)
        assertEquals(listOf("subHype"), emotes.map { it.name })
        assertEquals(listOf(25, 6), setRequests.map { it.size })
        assertEquals(2, userEmoteCalls)
    }

    @Test fun knownMissingScopeGoesStraightToEmoteSets() = runTest {
        var userEmoteCalls = 0
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/oauth2/validate") -> respond(validate(listOf("chat:read", "chat:edit")), HttpStatusCode.OK, jsonHeaders)
                path.endsWith("/chat/emotes/user") -> { userEmoteCalls++; error("must not be asked") }
                else -> respond(userEmotesPage(listOf("subHype" to "subscriptions"), null), HttpStatusCode.OK, jsonHeaders)
            }
        }
        val repo = UserEmoteRepository(TwitchApiClient(buildKtorClient(engine)) { "token" })
        assertEquals(listOf("subHype"), repo.load("42", null, listOf("123")).map { it.name })
        assertEquals(0, userEmoteCalls)
    }

    @Test fun signedOutLoadsNothing() = runTest {
        val engine = MockEngine { error("no request expected") }
        val repo = UserEmoteRepository(TwitchApiClient(buildKtorClient(engine)) { null })
        assertTrue(repo.load("42", "1000", listOf("1")).isEmpty())
    }

    private fun twitch(name: String) =
        ChannelEmote("id_$name", name, "https://static-cdn.jtvnw.net/emoticons/v2/id_$name/static/dark/2.0", EmoteProvider.TWITCH, false)

    @Test fun ownLinesRenderSubEmotesFromOtherChannels() {
        val channel = listOf(twitch("streamerHi"))
        val mine = listOf(twitch("otherSub"), twitch("streamerHi"))
        val own = ownTwitchEmotes(channel, mine)
        assertEquals(listOf("streamerHi", "otherSub"), own.map { it.name })

        val index = buildEmoteIndex(emptyList(), emptyList(), own, listOf(twitch("Kappa")))
        val echo = buildSelfEcho(
            id = "self-1", login = "me", displayName = null, color = null, badges = emptyList(),
            channel = "streamer", text = "otherSub hi Kappa streamerHi", timestamp = 0L, emoteIndex = index,
        )
        val emoteNames = echo.parsedParts.filterIsInstance<MessagePart.ThirdPartyEmote>().map { it.name }
        assertEquals(listOf("otherSub", "Kappa", "streamerHi"), emoteNames)
        assertTrue(echo.parsedParts.contains(MessagePart.Text(" hi ")))
    }

    @Test fun theirOwnEmotesAreOfferedInAutocompleteUnderTheirOwnHeading() {
        val picks = buildPickableEmotes(
            twitchChannel = listOf(twitch("streamerHi")),
            thirdPartyChannel = emptyList(),
            twitchGlobal = listOf(twitch("Kappa")),
            thirdPartyGlobal = emptyList(),
            twitchUser = listOf(twitch("otherSub"), twitch("streamerHi")),
        )
        assertEquals(listOf("streamerHi", "otherSub", "Kappa"), picks.map { it.code })
        assertEquals(EmoteSource.TWITCH_USER, picks.first { it.code == "otherSub" }.source)
        assertEquals(EmoteSource.TWITCH_CHANNEL, picks.first { it.code == "streamerHi" }.source)
        val suggestions = com.puretv.twitch.core.chat.matchEmotes("oth", picks)
        assertEquals(listOf("otherSub"), suggestions.map { it.code })
    }

    private companion object {
        /** An old regex smiley name, `\:-?\)`, as it appears escaped inside JSON. */
        const val SMILEY_PATTERN_JSON = "\\\\:-?\\\\)"
    }
}
