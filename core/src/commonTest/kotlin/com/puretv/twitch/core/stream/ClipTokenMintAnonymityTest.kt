package com.puretv.twitch.core.stream

import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.api.TwitchConfig
import com.puretv.twitch.core.di.buildKtorClient
import com.puretv.twitch.core.model.ClipPeriod
import com.puretv.twitch.core.repository.ClipRepository
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The clip counterpart of [PlaybackTokenMintAnonymityTest]: minting a clip's
 * playback token is anonymous even while a viewer is signed in. The user's
 * token may go to Helix (the clip list) and nowhere else, so what someone
 * watches is never tied to their account through the web client's GQL.
 */
class ClipTokenMintAnonymityTest {
    private class Seen(val host: String, val auth: String?, val clientId: String?)

    private fun repository(seen: MutableList<Seen>, token: String?): ClipRepository {
        val engine = MockEngine { request ->
            seen += Seen(request.url.host, request.headers[HttpHeaders.Authorization], request.headers["Client-ID"])
            val body = if (request.url.host == "gql.twitch.tv") {
                """{"data":{"clip":{"slug":"S","playbackAccessToken":{"signature":"s","value":"{}"},
                    "videoQualities":[{"frameRate":30,"quality":"720","sourceURL":"https://cdn/720.mp4"}]}}}"""
            } else {
                """{"data":[],"pagination":{}}"""
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = buildKtorClient(engine)
        return ClipRepository(TwitchApiClient(client) { token }, TwitchClipClient(client), nowMs = { 0L })
    }

    @Test fun signedInClipPlaybackStillSendsNoAuthorization() = runTest {
        val seen = mutableListOf<Seen>()
        val clip = repository(seen, token = "user-token").playableClip("S")
        assertEquals("https://cdn/720.mp4?sig=s&token=%7B%7D", clip?.qualities?.single()?.url)
        val mint = seen.single { it.host == "gql.twitch.tv" }
        assertNull(mint.auth, "the clip token mint must not carry the user's token")
        assertEquals(TwitchConfig.GQL_CLIENT_ID, mint.clientId)
    }

    @Test fun onlyHelixSeesTheUserTokenWhenListing() = runTest {
        val seen = mutableListOf<Seen>()
        val repo = repository(seen, token = "user-token")
        repo.clipsFor("7", "forsen", ClipPeriod.ALL_TIME)
        repo.playableClip("S")
        assertTrue(seen.filter { it.host == "api.twitch.tv" }.all { it.auth == "Bearer user-token" })
        assertTrue(seen.filter { it.host == "gql.twitch.tv" }.all { it.auth == null })
    }
}
