package com.puretv.twitch.core.follows

import com.puretv.twitch.core.CallCounter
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

class FollowedChannelsServiceTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    // 120 follows -> forces follow pagination (100 + 20) AND >100 chunking for streams/users.
    private val followLogins = (0 until 120).map { "c$it" }
    private val liveLogins = setOf("c0", "c1", "c2") // 3 of them live

    private fun followsPage(logins: List<String>, cursor: String?): String {
        val data = logins.joinToString(",") {
            """{"broadcaster_id":"id_$it","broadcaster_login":"$it","broadcaster_name":"Name_$it"}"""
        }
        return """{"data":[$data],"pagination":${if (cursor == null) "{}" else """{"cursor":"$cursor"}"""}}"""
    }

    /** Logins a /streams request asks about, by `user_login` or by `user_id` (ids here are "id_<login>"). */
    private fun askedLogins(url: io.ktor.http.Url): List<String> =
        url.parameters.getAll("user_login").orEmpty() + url.parameters.getAll("user_id").orEmpty().map { it.removePrefix("id_") }

    private fun streamsFor(logins: List<String>): String {
        val live = logins.filter { it in liveLogins }
        val data = live.joinToString(",") {
            """{"id":"s_$it","user_id":"id_$it","user_login":"$it","user_name":"Name_$it","game_name":"Chess","viewer_count":${100 + it.removePrefix("c").toInt()}}"""
        }
        return """{"data":[$data]}"""
    }

    private fun usersFor(ids: List<String>): String {
        val data = ids.joinToString(",") {
            val login = it.removePrefix("id_")
            """{"id":"$it","login":"$login","display_name":"Name_$login","profile_image_url":"http://a/$login.png"}"""
        }
        return """{"data":[$data]}"""
    }

    @Test fun paginatesFollowsChunksLiveAndProfilesThenMerges() = runTest {
        // Counted under a lock: the service fetches these chunks with async, so
        // the handler below runs on more than one thread.
        val streamCalls = CallCounter()
        val userCalls = CallCounter()
        val engine = MockEngine { request ->
            val url = request.url
            when {
                url.encodedPath.endsWith("/channels/followed") -> {
                    val after = url.parameters["after"]
                    if (after == null) respond(followsPage(followLogins.take(100), "P2"), HttpStatusCode.OK, jsonHeaders)
                    else respond(followsPage(followLogins.drop(100), null), HttpStatusCode.OK, jsonHeaders)
                }
                url.encodedPath.endsWith("/streams") -> {
                    streamCalls.incrementAndGet()
                    respond(streamsFor(askedLogins(url)), HttpStatusCode.OK, jsonHeaders)
                }
                url.encodedPath.endsWith("/users") -> {
                    userCalls.incrementAndGet()
                    respond(usersFor(url.parameters.getAll("id").orEmpty()), HttpStatusCode.OK, jsonHeaders)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val service = FollowedChannelsService(TwitchApiClient(client) { "token" })

        val result = service.load("user123", localPins = emptyList()) {}

        assertEquals(3, result.live.size, "3 followed channels are live")
        assertEquals(117, result.offline.size, "the rest are offline")
        assertEquals(2, streamCalls.get(), "120 logins must be chunked into 2 /streams calls (100 + 20)")
        assertEquals(2, userCalls.get(), "120 ids must be chunked into 2 /users calls (100 + 20)")
        // Live sorted by viewers desc: c2 (102) > c1 (101) > c0 (100)
        assertEquals(listOf("c2", "c1", "c0"), result.live.map { it.login })
        assertEquals("http://a/c2.png", result.live.first().avatarUrl)
    }

    @Test fun oneFailedStreamsChunkDoesNotWipeLiveFromTheOtherChunks() = runTest {
        // 120 follows -> 2 /streams chunks (100 + 20). The live logins (c0/c1/c2) sit in
        // the FIRST chunk; fail the SECOND (no-live) chunk with a 500. A single failed
        // chunk must NOT discard the successful sibling's live channels (audit: unguarded
        // awaitAll() turns one transient blip into a fully empty "Live now" rail).
        val engine = MockEngine { request ->
            val url = request.url
            when {
                url.encodedPath.endsWith("/channels/followed") -> {
                    val after = url.parameters["after"]
                    if (after == null) respond(followsPage(followLogins.take(100), "P2"), HttpStatusCode.OK, jsonHeaders)
                    else respond(followsPage(followLogins.drop(100), null), HttpStatusCode.OK, jsonHeaders)
                }
                url.encodedPath.endsWith("/streams") -> {
                    val logins = askedLogins(url)
                    if (logins.none { it in liveLogins }) respond("boom", HttpStatusCode.InternalServerError, jsonHeaders)
                    else respond(streamsFor(logins), HttpStatusCode.OK, jsonHeaders)
                }
                url.encodedPath.endsWith("/users") -> respond(usersFor(url.parameters.getAll("id").orEmpty()), HttpStatusCode.OK, jsonHeaders)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val service = FollowedChannelsService(TwitchApiClient(client) { "token" })

        val result = service.load("user123", localPins = emptyList()) {}

        assertEquals(3, result.live.size, "live channels from the OK chunk must survive a sibling chunk's failure")
        assertEquals(setOf("c0", "c1", "c2"), result.live.map { it.login }.toSet())
    }

    @Test fun oneFailedUsersChunkStillEnrichesAvatarsFromTheOtherChunks() = runTest {
        // 120 follows -> 2 /users chunks. The live logins (and their avatars) are in the
        // first chunk; fail the second /users chunk. Enrichment of the successful chunk
        // must still apply, and load() must not throw.
        val engine = MockEngine { request ->
            val url = request.url
            when {
                url.encodedPath.endsWith("/channels/followed") -> {
                    val after = url.parameters["after"]
                    if (after == null) respond(followsPage(followLogins.take(100), "P2"), HttpStatusCode.OK, jsonHeaders)
                    else respond(followsPage(followLogins.drop(100), null), HttpStatusCode.OK, jsonHeaders)
                }
                url.encodedPath.endsWith("/streams") -> respond(streamsFor(askedLogins(url)), HttpStatusCode.OK, jsonHeaders)
                url.encodedPath.endsWith("/users") -> {
                    val ids = url.parameters.getAll("id").orEmpty()
                    // The first chunk holds id_c0..id_c99; fail the second (id_c100..).
                    if (ids.any { it == "id_c100" }) respond("boom", HttpStatusCode.InternalServerError, jsonHeaders)
                    else respond(usersFor(ids), HttpStatusCode.OK, jsonHeaders)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val service = FollowedChannelsService(TwitchApiClient(client) { "token" })

        val result = service.load("user123", localPins = emptyList()) {}

        assertEquals(3, result.live.size, "live status is unaffected by a /users failure")
        assertEquals("http://a/c2.png", result.live.first().avatarUrl, "avatars from the OK /users chunk still enrich")
    }

    @Test fun localPinsAreUnionedAndDedupedByLogin() = runTest {
        val engine = MockEngine { request ->
            val url = request.url
            when {
                url.encodedPath.endsWith("/channels/followed") -> respond(followsPage(listOf("c0"), null), HttpStatusCode.OK, jsonHeaders)
                url.encodedPath.endsWith("/streams") -> respond(streamsFor(askedLogins(url)), HttpStatusCode.OK, jsonHeaders)
                url.encodedPath.endsWith("/users") -> respond(usersFor(url.parameters.getAll("id").orEmpty()), HttpStatusCode.OK, jsonHeaders)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val service = FollowedChannelsService(TwitchApiClient(client) { "token" })

        // "C0" duplicates the remote follow (case-insensitive); "pinonly" is new.
        val pins = listOf(FollowedRef("id_C0", "C0", "C0"), FollowedRef("id_pinonly", "pinonly", "PinOnly"))
        val result = service.load("user123", localPins = pins) {}

        val allLogins = (result.live + result.offline).map { it.login.lowercase() }
        assertEquals(2, allLogins.size, "c0 deduped; pinonly added")
        assertEquals(setOf("c0", "pinonly"), allLogins.toSet())
    }

    @Test fun secondLoadReusesCachedProfilesAndSkipsUsersCall() = runTest {
        val userCalls = CallCounter()
        val engine = MockEngine { request ->
            val url = request.url
            when {
                url.encodedPath.endsWith("/channels/followed") -> respond(followsPage(listOf("c0", "c1"), null), HttpStatusCode.OK, jsonHeaders)
                url.encodedPath.endsWith("/streams") -> respond(streamsFor(askedLogins(url)), HttpStatusCode.OK, jsonHeaders)
                url.encodedPath.endsWith("/users") -> {
                    userCalls.incrementAndGet()
                    respond(usersFor(url.parameters.getAll("id").orEmpty()), HttpStatusCode.OK, jsonHeaders)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val service = FollowedChannelsService(TwitchApiClient(client) { "token" })

        service.load("user123", localPins = emptyList()) {}          // first load populates the profile cache
        val second = service.load("user123", localPins = emptyList()) {}

        assertEquals(1, userCalls.get(), "profiles are cached: the second load must not re-fetch /users")
        // The cached profile is still applied on the second pass.
        assertEquals("http://a/c0.png", (second.live + second.offline).first { it.login == "c0" }.avatarUrl)
    }

    @Test fun clearDropsCacheSoNextLoadReFetchesProfiles() = runTest {
        var userCalls = 0
        val engine = MockEngine { request ->
            val url = request.url
            when {
                url.encodedPath.endsWith("/channels/followed") -> respond(followsPage(listOf("c0"), null), HttpStatusCode.OK, jsonHeaders)
                url.encodedPath.endsWith("/streams") -> respond(streamsFor(askedLogins(url)), HttpStatusCode.OK, jsonHeaders)
                url.encodedPath.endsWith("/users") -> {
                    userCalls++
                    respond(usersFor(url.parameters.getAll("id").orEmpty()), HttpStatusCode.OK, jsonHeaders)
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val service = FollowedChannelsService(TwitchApiClient(client) { "token" })

        service.load("user123", localPins = emptyList()) {}   // caches c0's profile
        service.clear()                                     // sign-out drops the cache
        service.load("user123", localPins = emptyList()) {}    // must re-fetch

        assertEquals(2, userCalls, "clear() must drop the cache so the next load re-fetches /users")
    }

    @Test fun emitsLiveBeforeAvatarsThenEnriches() = runTest {
        val engine = MockEngine { request ->
            val url = request.url
            when {
                url.encodedPath.endsWith("/channels/followed") -> respond(followsPage(listOf("c0"), null), HttpStatusCode.OK, jsonHeaders)
                url.encodedPath.endsWith("/streams") -> respond(streamsFor(askedLogins(url)), HttpStatusCode.OK, jsonHeaders)
                url.encodedPath.endsWith("/users") -> respond(usersFor(url.parameters.getAll("id").orEmpty()), HttpStatusCode.OK, jsonHeaders)
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val service = FollowedChannelsService(TwitchApiClient(client) { "token" })

        var partial: FollowedList? = null
        val full = service.load("user123", localPins = emptyList()) { partial = it }

        // The fast partial has the live channel but no avatar yet (profiles not resolved).
        assertEquals(listOf("c0"), partial?.live?.map { it.login })
        assertEquals(null, partial?.live?.first()?.avatarUrl)
        // The final result has the avatar enriched.
        assertEquals("http://a/c0.png", full.live.first().avatarUrl)
    }

    private class Counts {
        val follows = CallCounter()
        val followed = CallCounter()
        val streams = CallCounter()
    }

    /** Helix with /streams/followed available; [extraLive] is live and followed but not in the follow pages yet. */
    private fun followedStreamsClient(counts: Counts, extraLive: String? = null) = HttpClient(MockEngine { request ->
        val url = request.url
        when {
            url.encodedPath.endsWith("/channels/followed") -> {
                counts.follows.incrementAndGet()
                val after = url.parameters["after"]
                if (after == null) respond(followsPage(followLogins.take(100), "P2"), HttpStatusCode.OK, jsonHeaders)
                else respond(followsPage(followLogins.drop(100), null), HttpStatusCode.OK, jsonHeaders)
            }
            url.encodedPath.endsWith("/streams/followed") -> {
                counts.followed.incrementAndGet()
                val live = liveLogins + listOfNotNull(extraLive)
                val data = live.joinToString(",") {
                    """{"id":"s_$it","user_id":"id_$it","user_login":"$it","user_name":"Name_$it","viewer_count":50}"""
                }
                respond("""{"data":[$data],"pagination":{}}""", HttpStatusCode.OK, jsonHeaders)
            }
            url.encodedPath.endsWith("/streams") -> {
                counts.streams.incrementAndGet()
                respond(streamsFor(askedLogins(url)), HttpStatusCode.OK, jsonHeaders)
            }
            url.encodedPath.endsWith("/users") -> respond(usersFor(url.parameters.getAll("id").orEmpty()), HttpStatusCode.OK, jsonHeaders)
            else -> respond("", HttpStatusCode.NotFound)
        }
    }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

    @Test fun liveStatusComesFromOneFollowedStreamsCall() = runTest {
        val counts = Counts()
        val service = FollowedChannelsService(TwitchApiClient(followedStreamsClient(counts)) { "token" })

        val result = service.load("user123", localPins = emptyList()) {}

        assertEquals(setOf("c0", "c1", "c2"), result.live.map { it.login }.toSet())
        assertEquals(117, result.offline.size)
        assertEquals(1, counts.followed.get())
        assertEquals(0, counts.streams.get(), "no per-channel /streams calls when /streams/followed answers")
    }

    @Test fun onlyLocalPinsTheUserDoesNotFollowAreCheckedOneByOne() = runTest {
        val counts = Counts()
        val service = FollowedChannelsService(TwitchApiClient(followedStreamsClient(counts)) { "token" })

        service.load("user123", localPins = listOf(FollowedRef("id_pinned", "pinned", "Pinned"), FollowedRef("id_c5", "c5", "Name_c5"))) {}

        assertEquals(1, counts.streams.get(), "one /streams call for the single pin not followed on Twitch")
    }

    @Test fun theFollowListIsReusedWhileFresh() = runTest {
        val counts = Counts()
        val clock = kotlin.time.TestTimeSource()
        val service = FollowedChannelsService(TwitchApiClient(followedStreamsClient(counts)) { "token" }, timeSource = clock)

        service.load("user123", localPins = emptyList()) {}
        service.load("user123", localPins = emptyList()) {}
        assertEquals(2, counts.follows.get(), "two follow pages, fetched once")
        assertEquals(2, counts.followed.get(), "live status is still checked every time")

        clock += kotlin.time.Duration.parse("11m")
        service.load("user123", localPins = emptyList()) {}
        assertEquals(4, counts.follows.get(), "an old list is fetched again")
    }

    @Test fun liveStatusCanComeFromTheSharedMonitor() = runTest {
        val counts = Counts()
        val api = TwitchApiClient(followedStreamsClient(counts)) { "token" }
        val monitor = com.puretv.twitch.core.notify.LiveFollowsMonitor(
            fetchLive = { api.getFollowedStreams(it) },
            fetchWatched = { emptyList() },
            store = com.puretv.twitch.core.notify.InMemoryLiveNotifyStateStore(),
            settings = { com.puretv.twitch.core.model.AppSettings() },
            clock = { testScheduler.currentTime },
            onGoLive = {},
        )
        val service = FollowedChannelsService(api, followedLive = { monitor.followedLive(it) })

        monitor.followedLive("user123")
        val result = service.load("user123", localPins = emptyList()) {}

        assertEquals(setOf("c0", "c1", "c2"), result.live.map { it.login }.toSet())
        assertEquals(1, counts.followed.get(), "the rail reused the monitor's fresh answer")
    }

    @Test fun aChannelFollowedSinceTheListWasCachedShowsUpWhenLive() = runTest {
        val service = FollowedChannelsService(TwitchApiClient(followedStreamsClient(Counts(), extraLive = "newfave")) { "token" })

        val result = service.load("user123", localPins = emptyList()) {}

        assertEquals(true, result.live.any { it.login == "newfave" })
    }
}
