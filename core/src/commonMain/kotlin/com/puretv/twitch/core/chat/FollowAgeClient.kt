package com.puretv.twitch.core.chat

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * When a chatter followed a channel, for the chat user card. Helix only tells a
 * moderator of that channel (moderator:read:followers, see [ModeratorFollowAge], used first
 * where it applies), so this asks the public
 * ivr.fi API instead, which needs no sign-in at all.
 */
class FollowAgeClient(private val httpClient: HttpClient) {

    /** What ivr.fi knows. [followedAt] is an ISO-8601 instant, or null when it has no date, which means unknown rather than "not following". */
    data class FollowAge(val followedAt: String?, val definitelyNotFollowing: Boolean = false)

    /** Null when it could not be found out (service down, unknown user): hide the line rather than guess. */
    suspend fun load(user: String, channel: String): FollowAge? = try {
        val response = httpClient.get(ENDPOINT + user.lowercase() + "/" + channel.lowercase())
        if (response.status.isSuccess()) parse(response.bodyAsText()) else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        private const val ENDPOINT = "https://api.ivr.fi/v2/twitch/subage/"

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** Null unless [body] is a real answer about a user (an error body has no `user`). */
        fun parse(body: String): FollowAge? {
            val dto = runCatching { json.decodeFromString(SubageDto.serializer(), body) }.getOrNull() ?: return null
            if (dto.user == null) return null
            return FollowAge(dto.followedAt?.ifBlank { null })
        }
    }

    @Serializable
    private data class SubageDto(val user: SubageUser? = null, val followedAt: String? = null)

    @Serializable
    private data class SubageUser(val login: String = "")
}
