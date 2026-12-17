package com.puretv.twitch.core.stream

import com.puretv.twitch.core.model.ClipPeriod
import com.puretv.twitch.core.model.StreamQuality
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TwitchClipClientTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun client(body: String, status: HttpStatusCode = HttpStatusCode.OK, sink: (String) -> Unit = {}) =
        TwitchClipClient(HttpClient(MockEngine { request ->
            sink(request.body.toByteArray().decodeToString())
            respond(body, status, jsonHeaders)
        }))

    // Trimmed from a live anonymous answer (2026-12-16).
    private val playbackBody = """
        {"data":{"clip":{"slug":"BadHelpfulThymeKlappa-eEK5zh","title":"132465","viewCount":123528,"durationSeconds":32,
        "createdAt":"2026-12-11T02:25:24Z","videoOffsetSeconds":8397,"thumbnailURL":"https://thumb/1.jpg",
        "video":{"id":"2955176565"},"broadcaster":{"id":"71092938","login":"xQc","displayName":"xQc"},
        "curator":{"login":"someone","displayName":"Someone"},"game":{"id":"1","name":"The Game Awards","displayName":"The Game Awards"},
        "playbackAccessToken":{"signature":"9cc2","value":"{\"clip_slug\":\"BadHelpfulThymeKlappa-eEK5zh\",\"user_id\":\"\"}"},
        "videoQualities":[
          {"frameRate":60,"quality":"1080","sourceURL":"https://cdn/landscape/1080/index.mp4"},
          {"frameRate":60.03,"quality":"720","sourceURL":"https://cdn/landscape/720/index.mp4"},
          {"frameRate":30.03,"quality":"480","sourceURL":"https://cdn/landscape/480/index.mp4"},
          {"frameRate":30,"quality":"bogus","sourceURL":"https://cdn/x.mp4"}
        ]}}}
    """.trimIndent()

    @Test fun mintsTheWebPlayersClipTokenWithTheSlugAsAVariable() = runTest {
        var sent = ""
        client(playbackBody) { sent = it }.playableClip("BadHelpfulThymeKlappa-eEK5zh")
        val body = Json.parseToJsonElement(sent).jsonObject
        assertEquals("VideoAccessToken_Clip", body["operationName"]?.jsonPrimitive?.content)
        assertEquals("BadHelpfulThymeKlappa-eEK5zh", body["variables"]!!.jsonObject["slug"]?.jsonPrimitive?.content)
        val query = body["query"]!!.jsonPrimitive.content
        assertTrue("playbackAccessToken(params: {platform: \"web\"" in query)
        assertTrue("videoQualities { frameRate quality sourceURL }" in query)
        // The slug never goes into the query text, so a crafted one can't change the query.
        assertTrue("BadHelpful" !in query)
    }

    @Test fun buildsSignedMp4sAndReadsTheDetails() = runTest {
        val clip = client(playbackBody).playableClip("BadHelpfulThymeKlappa-eEK5zh")!!
        assertEquals(listOf(1080, 720, 480), clip.qualities.map { it.height }, "an unreadable quality is skipped")
        val url = clip.urlFor(StreamQuality.P720P60)!!
        assertEquals(
            "https://cdn/landscape/720/index.mp4?sig=9cc2&token=" +
                "%7B%22clip_slug%22%3A%22BadHelpfulThymeKlappa-eEK5zh%22%2C%22user_id%22%3A%22%22%7D",
            url,
        )
        assertEquals("https://cdn/landscape/1080/index.mp4?sig=9cc2", clip.urlFor(StreamQuality.AUTO)!!.substringBefore("&token"))
        with(clip.info) {
            assertEquals("BadHelpfulThymeKlappa-eEK5zh", slug)
            assertEquals("xqc", broadcasterLogin)
            assertEquals("xQc", broadcasterName)
            assertEquals("Someone", creatorName)
            assertEquals("The Game Awards", gameName)
            assertEquals(123528, viewCount)
            assertEquals(32.0, durationSeconds)
            assertEquals("2955176565", vodId)
            assertEquals(8397L, vodOffsetSeconds)
            assertTrue(hasVodMoment)
        }
    }

    @Test fun signingKeepsAnExistingQuery() {
        assertEquals("https://c/a.mp4?x=1&sig=s&token=%7B%7D", TwitchClipClient.signedClipUrl("https://c/a.mp4?x=1", "s", "{}"))
    }

    @Test fun aClipWithNoVideoHasNoMoment() = runTest {
        val body = """{"data":{"clip":{"slug":"Old","videoOffsetSeconds":120,"video":null,
            "playbackAccessToken":{"signature":"s","value":"{}"},"videoQualities":[]}}}"""
        val info = client(body).playableClip("Old")!!.info
        assertEquals("", info.vodId)
        assertNull(info.vodOffsetSeconds)
    }

    @Test fun aDeletedClipIsNullAndErrorsAreFailures() = runTest {
        assertNull(client("""{"data":{"clip":null}}""").playableClip("Gone"))
        assertFailsWith<GqlDirectoryException> {
            client("""{"errors":[{"message":"failed integrity check"}],"data":{"clip":null}}""").playableClip("X")
        }
        assertFailsWith<GqlDirectoryException> { client("oops", HttpStatusCode.ServiceUnavailable).playableClip("X") }
    }

    @Test fun listsAChannelsClipsForThePeriod() = runTest {
        var sent = ""
        val body = """{"data":{"user":{"clips":{"edges":[
            {"node":{"slug":"A","title":"one","viewCount":10,"durationSeconds":20.5,"broadcaster":{"id":"7","login":"forsen","displayName":"forsen"},"curator":{"displayName":"Clipper"}}},
            {"node":{"slug":null}},
            null
        ]}}}}"""
        val clips = client(body) { sent = it }.clipsForUser("7", ClipPeriod.LAST_30_DAYS, first = 500)
        assertEquals(listOf("A"), clips.map { it.slug })
        assertEquals("Clipper", clips.single().creatorName)
        val vars = Json.parseToJsonElement(sent).jsonObject["variables"]!!.jsonObject
        assertEquals("LAST_MONTH", vars["period"]?.jsonPrimitive?.content)
        assertEquals("7", vars["id"]?.jsonPrimitive?.content)
        assertEquals("100", vars["first"]?.jsonPrimitive?.content, "anonymous pages top out at 100")
    }
}
