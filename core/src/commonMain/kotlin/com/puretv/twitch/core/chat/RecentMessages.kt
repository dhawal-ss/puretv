package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatEvent
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The last messages a channel had before the viewer joined, from the public
 * recent-messages service (https://recent-messages.robotty.de, the one Chatterino
 * and DankChat use). Twitch IRC has no backlog of its own, so without this a
 * freshly opened chat starts empty.
 *
 * The service answers with the raw IRC lines it recorded, tagged `historical=1`,
 * so they go through the same [TwitchIrcParser] as live chat. Moderation it saw
 * comes along: CLEARCHAT and CLEARMSG lines, and `rm-deleted=1` on removed
 * messages. Best-effort throughout: any failure means no history, never an error.
 */
object RecentMessages {
    const val ENDPOINT = "https://recent-messages.robotty.de/api/v2/recent-messages/"

    /** Enough to fill a phone screen and some scrollback, well under [MAX_CHAT_ROWS]. */
    const val DEFAULT_LIMIT = 100

    /** Where failures are reported. Each app may point it at its own log. */
    @Volatile
    var log: (String) -> Unit = { println("RecentMessages: $it") }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Fetches and parses [channel]'s recent chat. Empty when the service is down,
     * slow, refuses the channel, or the viewer is offline.
     */
    suspend fun load(httpClient: HttpClient, channel: String, limit: Int = DEFAULT_LIMIT): List<ChatEvent> {
        val login = channel.lowercase()
        val body = try {
            httpClient.get(ENDPOINT + login) { parameter("limit", limit) }.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("fetch failed for $login: ${e.message}")
            return emptyList()
        }
        // A hundred tagged lines is real work; keep it off the caller's (often Main) thread.
        return withContext(Dispatchers.Default) { parse(body, login) }
    }

    /**
     * The chat events in a recent-messages [body], in order. An error answer
     * (`error` / `error_code` set, for example `channel_not_joined` the first time
     * anyone asks for a quiet channel) or an unreadable one gives an empty list.
     */
    fun parse(body: String, channel: String): List<ChatEvent> {
        val response = runCatching { json.decodeFromString(RecentMessagesResponse.serializer(), body) }
            .getOrElse {
                log("unreadable answer for $channel: ${it.message}")
                return emptyList()
            }
        if (response.errorCode != null || response.error != null) {
            log("service said ${response.errorCode ?: "error"} for $channel: ${response.error.orEmpty()}")
            // Some errors still come with whatever messages it has; use them.
        }
        return response.messages.mapNotNull { line ->
            when (val event = TwitchIrcParser.parse(line, channel)) {
                // Only what makes or changes rows; room state and self state are live-only.
                is ChatEvent.Message, is ChatEvent.UserNotice, is ChatEvent.ClearChat, is ChatEvent.ClearMessage -> event
                else -> null
            }
        }
    }
}

@Serializable
internal data class RecentMessagesResponse(
    val messages: List<String> = emptyList(),
    val error: String? = null,
    @SerialName("error_code") val errorCode: String? = null,
)
