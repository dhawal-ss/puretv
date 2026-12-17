package com.puretv.twitch.core.repository

import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.di.buildKtorClient
import com.puretv.twitch.core.model.ClipPeriod
import com.puretv.twitch.core.notify.GoLiveDetector
import com.puretv.twitch.core.stream.TwitchClipClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipRepositoryTest {
    private val now = GoLiveDetector.parseStartedAtMs("2026-12-16T12:00:00Z")!!
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private val helixClips = """
        {"data":[
          {"id":"TopSlug","broadcaster_id":"7","broadcaster_name":"Forsen","creator_name":"Clipper","video_id":"55",
           "game_id":"33","title":"big play","view_count":900,"created_at":"2026-12-15T10:00:00Z",
           "thumbnail_url":"https://t/1.jpg","duration":29.9,"vod_offset":120},
          {"id":"NoVod","broadcaster_id":"7","broadcaster_name":"Forsen","video_id":"","game_id":"",
           "title":"old","view_count":5,"duration":12,"vod_offset":null}
        ],"pagination":{"cursor":"next-page"}}
    """.trimIndent()

    private fun repo(token: String?, requests: MutableList<HttpRequestData>, gamesStatus: HttpStatusCode = HttpStatusCode.OK): ClipRepository {
        val engine = MockEngine { request ->
            requests += request
            when {
                request.url.host == "gql.twitch.tv" -> respond(
                    """{"data":{"user":{"clips":{"edges":[{"node":{"slug":"Anon","broadcaster":{"login":"forsen"}}}]}}}}""",
                    HttpStatusCode.OK, jsonHeaders,
                )
                request.url.encodedPath.endsWith("/games") ->
                    respond("""{"data":[{"id":"33","name":"Chess"}]}""", gamesStatus, jsonHeaders)
                else -> respond(helixClips, HttpStatusCode.OK, jsonHeaders)
            }
        }
        val client = buildKtorClient(engine)
        return ClipRepository(TwitchApiClient(client) { token }, TwitchClipClient(client), nowMs = { now })
    }

    @Test fun signedInAsksHelixForTheWholeWindow() = runTest {
        val seen = mutableListOf<HttpRequestData>()
        repo("t", seen).clipsFor("7", "Forsen", ClipPeriod.LAST_30_DAYS, first = 24)
        val clips = seen.first { it.url.encodedPath.endsWith("/clips") }.url.parameters
        assertEquals("7", clips["broadcaster_id"])
        assertEquals("24", clips["first"])
        assertEquals("2026-11-16T12:00:00Z", clips["started_at"])
        // Without ended_at Helix ends the window a week after started_at.
        assertEquals("2026-12-16T12:00:00Z", clips["ended_at"])
        assertNull(clips["after"])
    }

    @Test fun allTimeSendsNoWindowAndPagingPassesTheCursor() = runTest {
        val seen = mutableListOf<HttpRequestData>()
        val page = repo("t", seen).clipsFor("7", "forsen", ClipPeriod.ALL_TIME, after = "cur")
        val params = seen.first { it.url.encodedPath.endsWith("/clips") }.url.parameters
        assertNull(params["started_at"])
        assertNull(params["ended_at"])
        assertEquals("cur", params["after"])
        assertEquals("next-page", page.cursor)
    }

    @Test fun laterPagesKeepTheFirstPagesWindow() = runTest {
        val seen = mutableListOf<HttpRequestData>()
        var clock = now
        val engine = MockEngine { request ->
            seen += request
            if (request.url.encodedPath.endsWith("/games")) respond("""{"data":[]}""", HttpStatusCode.OK, jsonHeaders)
            else respond(helixClips, HttpStatusCode.OK, jsonHeaders)
        }
        val client = buildKtorClient(engine)
        val r = ClipRepository(TwitchApiClient(client) { "t" }, TwitchClipClient(client), nowMs = { clock })

        val first = r.clipsFor("7", "forsen", ClipPeriod.LAST_7_DAYS)
        clock += 10 * 60_000L // the viewer scrolls for ten minutes before the next page
        r.clipsFor("7", "forsen", ClipPeriod.LAST_7_DAYS, after = first.cursor)

        val pages = seen.filter { it.url.encodedPath.endsWith("/clips") }.map { it.url.parameters }
        assertEquals(2, pages.size)
        assertEquals(pages[0]["started_at"], pages[1]["started_at"])
        assertEquals(pages[0]["ended_at"], pages[1]["ended_at"])
        // Helix still gets its own cursor back, untouched.
        assertEquals("next-page", pages[1]["after"])
    }

    @Test fun helixClipsAreFilledInWithLoginAndGameNames() = runTest {
        val seen = mutableListOf<HttpRequestData>()
        val clips = repo("t", seen).clipsFor("7", "Forsen", ClipPeriod.LAST_7_DAYS).clips
        val top = clips.first()
        assertEquals("TopSlug", top.slug)
        assertEquals("forsen", top.broadcasterLogin)
        assertEquals("Chess", top.gameName)
        assertEquals(29.9, top.durationSeconds)
        assertEquals("55", top.vodId)
        assertEquals(120L, top.vodOffsetSeconds)
        assertTrue(!clips[1].hasVodMoment)
        // One /games call for the whole page, only for ids that are there.
        val games = seen.single { it.url.encodedPath.endsWith("/games") }
        assertEquals(listOf("33"), games.url.parameters.getAll("id"))
    }

    @Test fun aFailedGameLookupKeepsTheList() = runTest {
        val clips = repo("t", mutableListOf(), gamesStatus = HttpStatusCode.InternalServerError)
            .clipsFor("7", "forsen", ClipPeriod.LAST_7_DAYS).clips
        assertEquals(2, clips.size)
        assertEquals("", clips.first().gameName)
    }

    @Test fun signedOutUsesOneAnonymousPage() = runTest {
        val seen = mutableListOf<HttpRequestData>()
        val r = repo(null, seen)
        val page = r.clipsFor("7", "forsen", ClipPeriod.LAST_7_DAYS)
        assertEquals(listOf("Anon"), page.clips.map { it.slug })
        assertNull(page.cursor)
        assertTrue(seen.none { it.url.host == "api.twitch.tv" }, "signed out, nothing reaches Helix")
        // A cursor can only be a Helix one; signed out there is no next page to fetch.
        assertTrue(r.clipsFor("7", "forsen", ClipPeriod.LAST_7_DAYS, after = "x").clips.isEmpty())
        assertEquals(1, seen.size)
    }

    @Test fun aBlankChannelOrSlugAsksNothing() = runTest {
        val seen = mutableListOf<HttpRequestData>()
        val r = repo("t", seen)
        assertTrue(r.clipsFor("", "x", ClipPeriod.ALL_TIME).clips.isEmpty())
        assertNull(r.playableClip(""))
        assertTrue(seen.isEmpty())
    }
}
