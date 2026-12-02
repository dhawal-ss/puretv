package com.puretv.twitch.core.follows

import com.puretv.twitch.core.api.TwitchApiClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** PureTV follows merged into the followed list by [FollowedChannelsService]. */
class LocalFollowsServiceTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private class Seen {
        val streamUserIds = mutableListOf<String>()
        val streamLogins = mutableListOf<String>()
        var followListCalls = 0
    }

    /** Twitch follows: tw1 (live) and tw2. Live: tw1, local1 and legacy. */
    private fun api(seen: Seen, twitchFollows: List<String> = listOf("tw1", "tw2")): TwitchApiClient {
        val live = setOf("tw1", "local1", "legacy")
        fun stream(login: String) =
            """{"id":"s_$login","user_id":"id_$login","user_login":"$login","user_name":"$login","viewer_count":10}"""
        val engine = MockEngine { request ->
            val url = request.url
            when {
                url.encodedPath.endsWith("/channels/followed") -> {
                    seen.followListCalls++
                    val data = twitchFollows.joinToString(",") {
                        """{"broadcaster_id":"id_$it","broadcaster_login":"$it","broadcaster_name":"$it"}"""
                    }
                    respond("""{"data":[$data],"pagination":{}}""", HttpStatusCode.OK, jsonHeaders)
                }
                url.encodedPath.endsWith("/streams/followed") ->
                    respond("""{"data":[${stream("tw1")}],"pagination":{}}""", HttpStatusCode.OK, jsonHeaders)
                url.encodedPath.endsWith("/streams") -> {
                    val ids = url.parameters.getAll("user_id").orEmpty()
                    val logins = url.parameters.getAll("user_login").orEmpty()
                    seen.streamUserIds += ids
                    seen.streamLogins += logins
                    val asked = ids.map { it.removePrefix("id_") } + logins
                    respond("""{"data":[${asked.filter { it in live }.joinToString(",") { stream(it) }}]}""", HttpStatusCode.OK, jsonHeaders)
                }
                url.encodedPath.endsWith("/users") -> respond("""{"data":[]}""", HttpStatusCode.OK, jsonHeaders)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        return TwitchApiClient(HttpClient(engine) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }) { "token" }
    }

    private fun lf(login: String, id: String = "id_$login") = LocalFollow(id, login, login)

    @Test fun pureTvFollowsJoinTheListWithLiveStatusByIdAndAMarker() = runTest {
        val seen = Seen()
        val store = InMemoryLocalFollowStore(listOf(lf("local1"), lf("local2"), lf("tw2"), lf("legacy", id = "")))
        val service = FollowedChannelsService(api(seen), localFollows = store)

        val result = service.load("me", emptyList()) {}

        assertEquals(listOf("legacy", "local1", "tw1"), result.live.map { it.login }.sorted())
        assertEquals(listOf("local2", "tw2"), result.offline.map { it.login })
        val rows = (result.live + result.offline).associateBy { it.login }
        assertTrue(rows.getValue("local1").pureTvOnly)
        assertTrue(rows.getValue("legacy").pureTvOnly)
        assertEquals(false, rows.getValue("tw2").pureTvOnly, "also followed on Twitch: no marker")
        assertEquals(false, rows.getValue("tw1").pureTvOnly)
        assertEquals(listOf("id_local1", "id_local2"), seen.streamUserIds.sorted(), "by user_id, only PureTV-only follows")
        assertEquals(listOf("legacy"), seen.streamLogins, "by login only for an entry without an id")
    }

    @Test fun aTwitchRefreshNeverDropsAPureTvFollow() = runTest {
        val seen = Seen()
        val store = InMemoryLocalFollowStore(listOf(lf("local2")))
        val service = FollowedChannelsService(api(seen), localFollows = store)
        service.load("me", emptyList()) {}
        service.forgetFollows()
        val again = service.load("me", emptyList()) {}
        assertEquals(2, seen.followListCalls)
        assertTrue(again.offline.any { it.login == "local2" })
    }

    @Test fun aFollowAddedLaterShowsOnTheNextLoadEvenWithTheTwitchListCached() = runTest {
        val seen = Seen()
        val store = InMemoryLocalFollowStore()
        val service = FollowedChannelsService(api(seen), localFollows = store)
        service.load("me", emptyList()) {}
        store.add(lf("local2"))
        val again = service.load("me", emptyList()) {}
        assertEquals(1, seen.followListCalls, "the Twitch list is still cached")
        assertTrue(again.offline.any { it.login == "local2" && it.pureTvOnly })
    }

    @Test fun duplicatesAcrossTwitchPinsAndPureTvCollapse() = runTest {
        val seen = Seen()
        val store = InMemoryLocalFollowStore(listOf(lf("tw2"), lf("local2")))
        val service = FollowedChannelsService(api(seen), localFollows = store)
        val result = service.load("me", listOf(FollowedRef("id_local2", "LOCAL2", "Local2"), FollowedRef("", "tw1", "tw1"))) {}
        val logins = (result.live + result.offline).map { it.login.lowercase() }
        assertEquals(logins.toSet().size, logins.size)
        assertEquals(setOf("tw1", "tw2", "local2"), logins.toSet())
    }
}
