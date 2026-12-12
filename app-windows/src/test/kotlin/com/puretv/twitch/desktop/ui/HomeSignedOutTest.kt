package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.di.TokenHolder
import com.puretv.twitch.core.di.buildKtorClient
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.repository.ChannelRepository
import com.puretv.twitch.core.repository.StreamRepository
import com.puretv.twitch.core.stream.StreamResolver
import com.puretv.twitch.core.stream.TwitchGqlClient
import com.puretv.twitch.core.stream.TwitchGqlDirectoryClient
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.data.FollowStore
import com.puretv.twitch.desktop.data.FollowedChannel
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Wave 4, Feature 5: Home works without signing in. Signed out it fills from
 * the anonymous GQL directory (live streams plus a category shelf) and never
 * touches Helix; signed in it stays on Helix and skips the category call.
 */
class HomeSignedOutTest {
    private val tmp: File = Files.createTempDirectory("home-signed-out-test").toFile()
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    @AfterTest fun cleanup() { tmp.deleteRecursively() }

    private val gqlStreams =
        """{"data":{"streams":{"edges":[{"cursor":"c1","node":{"id":"1","type":"live","viewersCount":5,""" +
            """"broadcaster":{"id":"10","login":"caseoh_","displayName":"caseoh_"}}}],"pageInfo":{"hasNextPage":false}}}}"""
    private val gqlGames =
        """{"data":{"games":{"edges":[{"node":{"id":"509658","name":"Just Chatting","displayName":"Just Chatting"}}]}}}"""
    private val helixStreams =
        """{"data":[{"id":"2","user_id":"20","user_login":"helixer","user_name":"Helixer","viewer_count":7}]}"""

    private fun <T> StateFlow<T>.awaitMatching(predicate: (T) -> Boolean): T =
        runBlocking { withTimeout(5_000) { first(predicate) } }

    private class Setup(val vm: HomeViewModel, val requests: List<String>, val settings: DesktopSettingsStore)

    private fun setup(
        signedIn: Boolean,
        followStore: FollowStore = FollowStore(File(tmp, "follows").apply { mkdirs() }),
        followedLiveFor: (suspend (String) -> List<StreamInfo>)? = null,
        followChanges: Flow<Int> = emptyFlow(),
    ): Setup {
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val engine = MockEngine { request ->
            val host = request.url.host
            requests += host + request.url.encodedPath
            when {
                host == "gql.twitch.tv" -> {
                    val body = (request.body as io.ktor.http.content.TextContent).text
                    respond(if (body.contains("games(")) gqlGames else gqlStreams, HttpStatusCode.OK, jsonHeaders)
                }
                request.url.encodedPath.endsWith("/streams") -> respond(helixStreams, HttpStatusCode.OK, jsonHeaders)
                else -> respond("""{"data":[]}""", HttpStatusCode.OK, jsonHeaders)
            }
        }
        val client = buildKtorClient(engine)
        val tokenHolder = TokenHolder()
        val settings = DesktopSettingsStore(tokenHolder, File(tmp, "settings").apply { mkdirs() })
        if (signedIn) {
            settings.saveTokens("access-tok", "refresh-tok", expiresAtEpochSeconds = 9_999_999_999L, userId = "u1", login = "me")
        }
        val api = TwitchApiClient(client) { tokenHolder.current() }
        val directory = TwitchGqlDirectoryClient(client)
        val vm = HomeViewModel(
            streamRepository = StreamRepository(api, StreamResolver(client, TwitchGqlClient(client)), directory),
            channelRepository = ChannelRepository(api, directory),
            followStore = followStore,
            settingsStore = settings,
            followedLiveFor = followedLiveFor,
            followChanges = followChanges,
        )
        return Setup(vm, requests, settings)
    }

    @Test fun signedOutHomeShowsLiveStreamsAndCategoriesFromGql() {
        val s = setup(signedIn = false)
        val state = s.vm.state.awaitMatching { !it.isLoading && it.topStreams.isNotEmpty() && it.topGames.isNotEmpty() }

        assertFalse(state.isLoggedIn)
        assertEquals(listOf("caseoh_"), state.topStreams.map { it.userLogin })
        assertEquals(listOf("Just Chatting"), state.topGames.map { it.name })
        assertFalse(state.loadFailed)
        assertTrue(s.requests.none { it.startsWith("api.twitch.tv") }, "signed out must not call Helix: ${s.requests}")
        s.vm.dispose()
    }

    @Test fun signedInHomeStaysOnHelixAndSkipsTheCategoryShelf() {
        val s = setup(signedIn = true)
        val state = s.vm.state.awaitMatching { !it.isLoading && it.topStreams.isNotEmpty() }

        assertTrue(state.isLoggedIn)
        assertEquals(listOf("helixer"), state.topStreams.map { it.userLogin })
        assertTrue(state.topGames.isEmpty())
        assertTrue(s.requests.none { it.startsWith("gql.twitch.tv") }, "signed in must not add GQL calls: ${s.requests}")
        assertTrue(s.requests.none { it.endsWith("/games/top") }, "signed in Home must not fetch categories: ${s.requests}")
        s.vm.dispose()
    }

    @Test fun aSignedInColdStartNeverStartsSignedOut() {
        val s = setup(signedIn = true)
        assertTrue(s.vm.state.value.isLoggedIn, "the first state must already be signed in, or Home flashes the signed-out layout")
        s.vm.dispose()
    }

    @Test fun signingOutWhileHomeIsOpenLoadsTheCategoryShelf() {
        val s = setup(signedIn = true)
        s.vm.state.awaitMatching { !it.isLoading && it.topStreams.isNotEmpty() }
        s.settings.clearTokens()
        val state = s.vm.state.awaitMatching { !it.isLoggedIn && it.topGames.isNotEmpty() }
        assertEquals(listOf("Just Chatting"), state.topGames.map { it.name })
        assertEquals(listOf("caseoh_"), s.vm.state.awaitMatching { it.topStreams.firstOrNull()?.userLogin == "caseoh_" }.topStreams.map { it.userLogin })
        s.vm.dispose()
    }

    @Test fun signingInWhileHomeIsOpenDropsThePrompt() {
        val s = setup(signedIn = false)
        s.vm.state.awaitMatching { !it.isLoading }
        s.settings.saveTokens("access-tok", "refresh-tok", expiresAtEpochSeconds = 9_999_999_999L, userId = "u1", login = "me")
        val state = s.vm.state.awaitMatching { it.isLoggedIn }
        assertTrue(state.isLoggedIn)
        s.vm.dispose()
    }

    @Test fun signedInFollowingCardsJoinLiveTwitchFollowsToPureTvFollows() {
        val store = FollowStore(File(tmp, "follows").apply { mkdirs() })
        store.follow(FollowedChannel(id = "30", login = "pinned", displayName = "Pinned"))
        val live = MutableStateFlow(listOf(StreamInfo(id = "s1", userId = "40", userLogin = "twitchonly", userName = "TwitchOnly", viewerCount = 9)))
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val changes = MutableStateFlow(0)
        val s = setup(
            signedIn = true,
            followStore = store,
            followedLiveFor = { userId -> asked += userId; live.value },
            followChanges = changes,
        )

        val state = s.vm.state.awaitMatching { home -> home.following.any { it.isLive } }
        assertEquals(listOf("twitchonly" to true, "pinned" to false), state.following.map { it.login to it.isLive })
        assertEquals("40", state.following.first().userId)
        assertTrue(asked.all { it == "u1" })

        // A follow change noticed elsewhere (twitch.tv, another screen) asks again.
        live.value = emptyList()
        changes.value = 1
        val after = s.vm.state.awaitMatching { home -> home.following.none { it.isLive } }
        assertEquals(listOf("pinned"), after.following.map { it.login })
        s.vm.dispose()
    }
}

/** Coming back to Home: cached cards at once, and a quiet refresh only once they are stale. */
class HomeReturnTest {
    private val tmp: File = Files.createTempDirectory("home-return-test").toFile()

    @AfterTest fun cleanup() { tmp.deleteRecursively() }

    private val gqlStreams =
        """{"data":{"streams":{"edges":[{"cursor":"c1","node":{"id":"1","type":"live","viewersCount":5,""" +
            """"broadcaster":{"id":"10","login":"caseoh_","displayName":"caseoh_"}}}],"pageInfo":{"hasNextPage":false}}}}"""

    private class Built(val vm: HomeViewModel, val streamCalls: () -> Int)

    private fun build(now: () -> Long, preload: Boolean): Built {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val engine = MockEngine { request ->
            val body = (request.body as? io.ktor.http.content.TextContent)?.text.orEmpty()
            if (request.url.host == "gql.twitch.tv" && !body.contains("games(")) calls.incrementAndGet()
            respond(if (request.url.host == "gql.twitch.tv" && !body.contains("games(")) gqlStreams else """{"data":{}}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = buildKtorClient(engine)
        val tokenHolder = TokenHolder()
        val settings = DesktopSettingsStore(tokenHolder, File(tmp, "settings").apply { mkdirs() })
        val api = TwitchApiClient(client) { tokenHolder.current() }
        val directory = TwitchGqlDirectoryClient(client)
        val streams = StreamRepository(api, StreamResolver(client, TwitchGqlClient(client)), directory)
        if (preload) runBlocking { streams.refreshTopStreams() }
        val vm = HomeViewModel(
            streamRepository = streams,
            channelRepository = ChannelRepository(api, directory),
            followStore = FollowStore(File(tmp, "follows").apply { mkdirs() }),
            settingsStore = settings,
            now = now,
        )
        return Built(vm, calls::get)
    }

    private fun <T> StateFlow<T>.awaitMatching(predicate: (T) -> Boolean): T =
        runBlocking { withTimeout(5_000) { first(predicate) } }

    @Test fun aCachedDirectoryShowsAtOnceWithNoSkeleton() {
        val b = build(now = { 0L }, preload = true)
        val first = b.vm.state.value
        assertFalse(first.isLoading, "skeletons over cards it already has")
        assertEquals(listOf("caseoh_"), first.topStreams.map { it.userLogin })
        b.vm.dispose()
    }

    @Test fun anEmptyCacheStartsOnTheSkeleton() {
        val b = build(now = { 0L }, preload = false)
        assertTrue(b.vm.state.value.isLoading)
        b.vm.state.awaitMatching { !it.isLoading && it.topStreams.isNotEmpty() }
        b.vm.dispose()
    }

    @Test fun returningRefreshesOnlyOnceStale() {
        var clock = 1_000_000L
        val b = build(now = { clock }, preload = false)
        b.vm.state.awaitMatching { !it.isLoading && it.topStreams.isNotEmpty() }
        val loads = b.streamCalls()

        clock += 30_000
        b.vm.refreshIfStale()
        Thread.sleep(200)
        assertEquals(loads, b.streamCalls(), "half a minute old: nothing to do")

        clock += 31_000
        b.vm.refreshIfStale()
        runBlocking { withTimeout(5_000) { while (b.streamCalls() == loads) kotlinx.coroutines.delay(10) } }
        // Quietly: the cards stay up, no skeleton.
        assertFalse(b.vm.state.value.isLoading)
        b.vm.dispose()
    }
}
