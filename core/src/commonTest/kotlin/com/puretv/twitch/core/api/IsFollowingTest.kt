package com.puretv.twitch.core.api

import com.puretv.twitch.core.follows.FollowedChannelsService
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IsFollowingTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun client(handler: (userId: String?, broadcasterId: String?) -> String): Pair<TwitchApiClient, MutableList<String>> {
        val paths = mutableListOf<String>()
        val engine = MockEngine { request ->
            paths += request.url.encodedPath
            val body = handler(request.url.parameters["user_id"], request.url.parameters["broadcaster_id"])
            respond(body, HttpStatusCode.OK, jsonHeaders)
        }
        val http = HttpClient(engine) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        return TwitchApiClient(http) { "token" } to paths
    }

    private fun row(id: String) =
        """{"broadcaster_id":"$id","broadcaster_login":"l$id","broadcaster_name":"N$id","followed_at":"2026-01-01T00:00:00Z"}"""

    @Test fun followedChannelComesBackAsOneRow() = runTest {
        var asked: Pair<String?, String?>? = null
        val (api, paths) = client { user, broadcaster ->
            asked = user to broadcaster
            """{"total":250,"data":[${row("42")}],"pagination":{}}"""
        }
        assertTrue(api.isFollowing("me", "42"))
        assertEquals("me" to "42", asked)
        assertTrue(paths.single().endsWith("/channels/followed"))
    }

    @Test fun notFollowedIsAnEmptyList() = runTest {
        val (api, _) = client { _, _ -> """{"total":250,"data":[],"pagination":{}}""" }
        assertFalse(api.isFollowing("me", "42"))
    }

    @Test fun aRowForAnotherChannelDoesNotCount() = runTest {
        val (api, _) = client { _, _ -> """{"data":[${row("7")}]}""" }
        assertFalse(api.isFollowing("me", "42"))
    }

    @Test fun followedIdsReusesTheCachedListUntilForgotten() = runTest {
        var listCalls = 0
        val (api, _) = client { _, _ ->
            listCalls++
            """{"data":[${row("1")},${row("2")}],"pagination":{}}"""
        }
        val service = FollowedChannelsService(api)
        assertEquals(setOf("1", "2"), service.followedIds("me"))
        service.followedIds("me")
        assertEquals(1, listCalls, "a fresh list is reused")
        service.forgetFollows()
        service.followedIds("me")
        assertEquals(2, listCalls, "a noticed follow change refetches it")
    }
}
