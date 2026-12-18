package com.puretv.twitch.core.chat

import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.di.buildKtorClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The command layer against a mock Twitch, through the app's real HttpClient
 * (so Helix errors go through the same validator as in the apps). Response
 * bodies follow the examples on dev.twitch.tv/docs/api/reference.
 */
class ChatCommandHandlerTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val room = ChatCommandRoom(channelLogin = "streamer", broadcasterId = "1000", selfUserId = "42")

    private class Harness(
        val requests: MutableList<HttpRequestData>,
        val handler: ChatCommandHandler,
    )

    /** [helix] answers every Helix request except GET /users, which knows "bob" as 77. */
    private fun harness(
        scopes: List<String>? = ALL_SCOPES,
        helix: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): Harness {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            val path = request.url.encodedPath
            when {
                path.endsWith("/oauth2/validate") ->
                    if (scopes == null) respond("""{"status":500,"message":"down"}""", HttpStatusCode.InternalServerError, jsonHeaders)
                    else respond(validateBody(scopes), HttpStatusCode.OK, jsonHeaders)
                path.endsWith("/helix/users") -> {
                    val login = request.url.parameters["login"]
                    val data = if (login == "bob") """[{"id":"77","login":"bob","display_name":"Bob"}]""" else "[]"
                    respond("""{"data":$data}""", HttpStatusCode.OK, jsonHeaders)
                }
                else -> helix(request)
            }
        }
        val api = TwitchApiClient(buildKtorClient(engine)) { "token" }
        return Harness(requests, ChatCommandHandler(api))
    }

    private fun validateBody(scopes: List<String>) =
        """{"client_id":"x","login":"me","scopes":${scopes.joinToString(",", "[", "]") { "\"$it\"" }},"user_id":"42","expires_in":5000}"""

    private fun HttpRequestData.bodyJson() = Json.parseToJsonElement((body as TextContent).text).jsonObject

    private fun Harness.helixCalls() = requests.filter { it.url.encodedPath.startsWith("/helix") && !it.url.encodedPath.endsWith("/users") }

    @Test fun plainChatPassesThroughUntouched() = runTest {
        val h = harness { error("no Helix call expected") }
        assertEquals(ChatSendOutcome.SendMessage("hello", "hello"), h.handler.handle("hello", room))
        assertTrue(h.requests.isEmpty())
    }

    @Test fun meIsSentOverChatAsAnAction() = runTest {
        val h = harness { error("no Helix call expected") }
        assertEquals(ChatSendOutcome.SendMessage("\u0001ACTION waves\u0001", "waves"), h.handler.handle("/me waves", room))
    }

    @Test fun unknownCommandsStayLocal() = runTest {
        val h = harness { error("no Helix call expected") }
        assertIs<ChatSendOutcome.Notice>(h.handler.handle("/raid bob", room))
        assertTrue(h.requests.isEmpty())
    }

    @Test fun blockResolvesTheLoginAndPutsTheBlock() = runTest {
        val h = harness { respond("", HttpStatusCode.NoContent) }
        assertEquals(ChatSendOutcome.Notice("Blocked bob.", hideLogin = "bob"), h.handler.handle("/block @Bob", room))
        assertTrue(h.handler.blocked.contains("BOB"), "and remembers it, so their lines stay out of chat")
        val call = h.helixCalls().single()
        assertEquals(HttpMethod.Put, call.method)
        assertEquals("/helix/users/blocks", call.url.encodedPath)
        assertEquals("77", call.url.parameters["target_user_id"])
    }

    @Test fun timeoutPostsTheBanBodyHelixExpects() = runTest {
        val h = harness { respond("""{"data":[{"broadcaster_id":"1000","moderator_id":"42","user_id":"77"}]}""", HttpStatusCode.OK, jsonHeaders) }
        val outcome = h.handler.handle("/timeout bob 10m be nice", room)
        assertEquals(ChatSendOutcome.Notice("Timed out bob for 10 minutes."), outcome)
        val call = h.helixCalls().single()
        assertEquals(HttpMethod.Post, call.method)
        assertEquals("/helix/moderation/bans", call.url.encodedPath)
        assertEquals("1000", call.url.parameters["broadcaster_id"])
        assertEquals("42", call.url.parameters["moderator_id"])
        val data = call.bodyJson()["data"]!!.jsonObject
        assertEquals("77", data["user_id"]!!.jsonPrimitive.content)
        assertEquals(600, data["duration"]!!.jsonPrimitive.int)
        assertEquals("be nice", data["reason"]!!.jsonPrimitive.content)
    }

    @Test fun banHasNoDuration() = runTest {
        val h = harness { respond("""{"data":[]}""", HttpStatusCode.OK, jsonHeaders) }
        h.handler.handle("/ban bob", room)
        val data = h.helixCalls().single().bodyJson()["data"]!!.jsonObject
        assertFalse("duration" in data)
        assertFalse("reason" in data)
    }

    @Test fun slowModePatchesOnlyWhatChanges() = runTest {
        val h = harness { respond("""{"data":[]}""", HttpStatusCode.OK, jsonHeaders) }
        assertEquals(ChatSendOutcome.Notice("Slow mode is on (10 seconds)."), h.handler.handle("/slow 10", room))
        h.handler.handle("/slowoff", room)
        h.handler.handle("/followers 1h", room)
        val (on, off, followers) = h.helixCalls()
        assertEquals(HttpMethod.Patch, on.method)
        assertEquals("/helix/chat/settings", on.url.encodedPath)
        assertEquals("""{"slow_mode":true,"slow_mode_wait_time":10}""", (on.body as TextContent).text)
        // Helix refuses a wait time sent with slow_mode=false.
        assertEquals("""{"slow_mode":false}""", (off.body as TextContent).text)
        assertEquals("""{"follower_mode":true,"follower_mode_duration":60}""", (followers.body as TextContent).text)
    }

    @Test fun clearAndAnnounceLeaveTheChatEventToTwitch() = runTest {
        val h = harness { respond("", HttpStatusCode.NoContent) }
        assertEquals(ChatSendOutcome.Done, h.handler.handle("/clear", room))
        assertEquals(ChatSendOutcome.Done, h.handler.handle("/announceblue hello all", room))
        val (clear, announce) = h.helixCalls()
        assertEquals(HttpMethod.Delete, clear.method)
        assertEquals("/helix/moderation/chat", clear.url.encodedPath)
        assertEquals(null, clear.url.parameters["message_id"])
        assertEquals("/helix/chat/announcements", announce.url.encodedPath)
        assertEquals("""{"message":"hello all","color":"blue"}""", (announce.body as TextContent).text)
    }

    @Test fun colorIsSentAsAQueryParameter() = runTest {
        val h = harness { respond("", HttpStatusCode.NoContent) }
        assertEquals(ChatSendOutcome.Notice("Your name colour is now hot pink."), h.handler.handle("/color HotPink", room))
        val call = h.helixCalls().single()
        assertEquals(HttpMethod.Put, call.method)
        assertEquals("42", call.url.parameters["user_id"])
        assertEquals("hot_pink", call.url.parameters["color"])
    }

    @Test fun aKnownMissingScopeAsksForANewSignInWithoutCallingHelix() = runTest {
        val h = harness(scopes = listOf("user:read:follows", "chat:read", "chat:edit")) { error("must not be called") }
        assertEquals(
            ChatSendOutcome.Notice("Sign out and back in to let PureTV block and unblock people."),
            h.handler.handle("/block bob", room),
        )
        assertTrue(h.helixCalls().isEmpty())
    }

    @Test fun helixMissingScope401IsHandledLocally() = runTest {
        // validate unavailable: the call is tried, and Helix's 401 is answered here.
        val h = harness(scopes = null) {
            respond("""{"error":"Unauthorized","status":401,"message":"Missing scope: user:manage:whispers"}""", HttpStatusCode.Unauthorized, jsonHeaders)
        }
        assertEquals(
            ChatSendOutcome.Notice("Sign out and back in to let PureTV send whispers."),
            h.handler.handle("/w bob hi", room),
        )
    }

    @Test fun twitchsOwnRefusalIsShown() = runTest {
        val h = harness {
            respond(
                """{"error":"Unauthorized","status":401,"message":"the sender does not have a verified phone number"}""",
                HttpStatusCode.Unauthorized,
                jsonHeaders,
            )
        }
        assertEquals(
            ChatSendOutcome.Notice("Twitch said: The sender does not have a verified phone number."),
            h.handler.handle("/w bob hi", room),
        )
        val call = h.helixCalls().single()
        assertEquals("/helix/whispers", call.url.encodedPath)
        assertEquals("42", call.url.parameters["from_user_id"])
        assertEquals("77", call.url.parameters["to_user_id"])
        assertEquals("""{"message":"hi"}""", (call.body as TextContent).text)
    }

    @Test fun notAModeratorWithoutATwitchMessage() = runTest {
        val h = harness { respond("", HttpStatusCode.Forbidden) }
        val outcome = h.handler.handle("/unban bob", room)
        assertIs<ChatSendOutcome.Notice>(outcome)
        assertTrue(outcome.text.contains("moderate"))
    }

    @Test fun unknownUser() = runTest {
        val h = harness { error("must not be called") }
        assertEquals(ChatSendOutcome.Notice("There's no Twitch user named alice."), h.handler.handle("/block alice", room))
    }

    @Test fun missingIdsAreLookedUp() = runTest {
        val h = harness { respond("", HttpStatusCode.NoContent) }
        // No broadcaster id on hand: the channel login is resolved; the viewer's id comes from validate.
        h.handler.handle("/delete abc", ChatCommandRoom(channelLogin = "bob"))
        val call = h.helixCalls().single()
        assertEquals("77", call.url.parameters["broadcaster_id"])
        assertEquals("42", call.url.parameters["moderator_id"])
        assertEquals("abc", call.url.parameters["message_id"])
    }

    @Test fun userCardIsHandedToTheApp() = runTest {
        val h = harness { error("no Helix call expected") }
        assertEquals(ChatSendOutcome.ShowUser("bob"), h.handler.handle("/user Bob", room))
    }

    @Test fun theBlockListFromTwitchBecomesTheHiddenList() = runTest {
        val h = harness { request ->
            assertEquals("42", request.url.parameters["broadcaster_id"])
            respond("""{"data":[{"user_id":"1","user_login":"Troll","display_name":"Troll"},{"user_id":"2","user_login":"spam","display_name":"Spam"}],"pagination":{}}""", HttpStatusCode.OK, jsonHeaders)
        }
        h.handler.blocked.add("old-local")
        assertTrue(h.handler.syncBlockedFromTwitch(nowMs = 1_000))
        assertTrue(h.handler.blocked.contains("troll") && h.handler.blocked.contains("SPAM"))
        assertFalse(h.handler.blocked.contains("old-local"))
    }

    @Test fun anOlderSignInWithoutTheScopeLeavesTheLocalListAlone() = runTest {
        val h = harness(scopes = ALL_SCOPES - "user:read:blocked_users") { error("no block-list call expected") }
        h.handler.blocked.add("mine")
        assertFalse(h.handler.syncBlockedFromTwitch(nowMs = 1_000))
        assertTrue(h.handler.blocked.contains("mine"))
    }

    @Test fun aFailedReadLeavesTheLocalListAlone() = runTest {
        val h = harness { respond("""{"error":"Unauthorized","status":401,"message":"Missing scope"}""", HttpStatusCode.Unauthorized, jsonHeaders) }
        h.handler.blocked.add("mine")
        assertFalse(h.handler.syncBlockedFromTwitch(nowMs = 1_000))
        assertTrue(h.handler.blocked.contains("mine"))
    }

    @Test fun theListIsReadAtMostOnceEveryTenMinutes() = runTest {
        var calls = 0
        val h = harness { calls++; respond("""{"data":[],"pagination":{}}""", HttpStatusCode.OK, jsonHeaders) }
        assertTrue(h.handler.syncBlockedFromTwitch(nowMs = 1_000))
        assertFalse(h.handler.syncBlockedFromTwitch(nowMs = 60_000))
        assertTrue(h.handler.syncBlockedFromTwitch(nowMs = 700_000))
        assertEquals(2, calls)
    }

    private companion object {
        val ALL_SCOPES = com.puretv.twitch.core.api.TwitchConfig.SCOPES.split(' ')
    }
}
