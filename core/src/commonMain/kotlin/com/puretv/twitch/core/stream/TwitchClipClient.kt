package com.puretv.twitch.core.stream

import com.puretv.twitch.core.api.TwitchConfig
import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.model.ClipPeriod
import com.puretv.twitch.core.model.ClipQualityOption
import com.puretv.twitch.core.model.PlayableClip
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Clips through anonymous GQL: the playback token every clip needs, and a
 * channel's clip list for viewers who are not signed in.
 *
 * Always anonymous, with no way to pass a token: the web client's
 * [TwitchConfig.GQL_CLIENT_ID] and no Authorization header, exactly what a
 * logged-out twitch.tv tab sends. A clip's token does not depend on who asks,
 * and a user token on a web-client mint is refused anyway (see
 * PlaybackTokenMintAnonymityTest), so there is nothing a token could add but
 * a way to tie the viewer to what they watch.
 *
 * Like [TwitchGqlClient], the inline query goes over the wire rather than a
 * persisted-query hash, so there is no hash for Twitch to rotate away.
 */
class TwitchClipClient(
    private val httpClient: HttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    /**
     * Mints the clip's playback token and reads its encodings and details in one
     * request. Null when Twitch has no such clip (deleted, or a mistyped link).
     */
    suspend fun playableClip(slug: String): PlayableClip? {
        val data: GqlClipPlaybackData = execute(
            CLIP_PLAYBACK_QUERY,
            buildJsonObject { put("slug", slug) },
            operationName = CLIP_PLAYBACK_OPERATION,
        )
        val clip = data.clip ?: return null
        val token = clip.playbackAccessToken
            ?: throw GqlPlaybackTokenException("Clip $slug came back without a playback token")
        val options = clip.videoQualities.orEmpty().mapNotNull { q ->
            val source = q?.sourceURL?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val height = q.quality?.toIntOrNull() ?: return@mapNotNull null
            ClipQualityOption(height, q.frameRate ?: 0.0, signedClipUrl(source, token.signature, token.value))
        }
        // The answer names the slug it was asked for; fall back to ours if it ever leaves it out.
        val info = clip.copy(slug = clip.slug?.takeIf { it.isNotBlank() } ?: slug).toClipInfo() ?: return null
        return PlayableClip(info, options)
    }

    /**
     * A channel's most viewed clips in [period], for signed-out viewers. One page:
     * anonymously, every `after` cursor is refused with "failed integrity check"
     * (live probe, 2026-12-16), the same as the anonymous video list.
     */
    suspend fun clipsForUser(userId: String, period: ClipPeriod, first: Int = 20): List<ClipInfo> {
        if (userId.isBlank()) return emptyList()
        val data: GqlClipsUserData = execute(
            CLIPS_QUERY,
            buildJsonObject {
                put("id", userId)
                put("first", first.coerceIn(1, MAX_PAGE))
                put("period", period.gqlPeriod())
            },
        )
        return data.user?.clips?.edges.orEmpty().mapNotNull { it?.node?.toClipInfo() }
    }

    private suspend inline fun <reified T> execute(query: String, variables: JsonObject, operationName: String? = null): T {
        val response = httpClient.post(TwitchConfig.GQL_ENDPOINT) {
            header("Client-ID", TwitchConfig.GQL_CLIENT_ID)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    operationName?.let { put("operationName", it) }
                    put("query", query)
                    put("variables", variables)
                }.toString(),
            )
        }
        if (!response.status.isSuccess()) {
            throw GqlDirectoryException("Twitch GQL clip request failed: HTTP ${response.status.value}")
        }
        val parsed = json.decodeFromString<GqlDirectoryResponse<T>>(response.bodyAsText())
        // Errors arrive as HTTP 200 beside a null field; that is a failure, never "no clip".
        if (parsed.errors.isNotEmpty()) {
            throw GqlDirectoryException(
                "Twitch GQL clip request failed: " + parsed.errors.joinToString("; ") { it.message }.ifBlank { "unknown error" },
            )
        }
        return parsed.data ?: throw GqlDirectoryException("Twitch GQL returned no data")
    }

    companion object {
        /** `clips(first:)` accepts 100 anonymously (measured). */
        const val MAX_PAGE = 100

        /**
         * The clip mp4 with its signature, as the web player requests it. The CDN
         * answers 401 to the bare `sourceURL`; `sig` and the url-encoded token
         * value are what make it playable.
         */
        fun signedClipUrl(sourceUrl: String, signature: String, tokenValue: String): String {
            val sep = if ('?' in sourceUrl) '&' else '?'
            return "$sourceUrl${sep}sig=${signature.encodeURLParameter()}&token=${tokenValue.encodeURLParameter()}"
        }
    }
}

private fun ClipPeriod.gqlPeriod(): String = when (this) {
    ClipPeriod.LAST_7_DAYS -> "LAST_WEEK"
    ClipPeriod.LAST_30_DAYS -> "LAST_MONTH"
    ClipPeriod.ALL_TIME -> "ALL_TIME"
}

internal const val CLIP_PLAYBACK_OPERATION = "VideoAccessToken_Clip"

private const val CLIP_FIELDS =
    "slug title viewCount durationSeconds createdAt videoOffsetSeconds thumbnailURL " +
        "video { id } broadcaster { id login displayName } curator { login displayName } game { id name displayName }"

/**
 * The web player's clip token operation, with the clip's details asked for in
 * the same round trip so a pasted link needs nothing else.
 */
internal const val CLIP_PLAYBACK_QUERY =
    "query VideoAccessToken_Clip(\$slug: ID!) { clip(slug: \$slug) { $CLIP_FIELDS " +
        "playbackAccessToken(params: {platform: \"web\", playerBackend: \"mediaplayer\", playerType: \"site\"}) { signature value } " +
        "videoQualities { frameRate quality sourceURL } } }"

internal const val CLIPS_QUERY =
    "query(\$id: ID!, \$first: Int, \$period: ClipsPeriod) { user(id: \$id) { " +
        "clips(first: \$first, criteria: {period: \$period, sort: VIEWS_DESC}) { edges { node { $CLIP_FIELDS } } } } }"

// ---- Wire format ----

@Serializable
internal data class GqlClipPlaybackData(val clip: GqlClipNode? = null)

@Serializable
internal data class GqlClipsUserData(val user: GqlClipsUser? = null)

@Serializable
internal data class GqlClipsUser(val clips: GqlClipConnection? = null)

@Serializable
internal data class GqlClipConnection(val edges: List<GqlClipEdge?>? = null)

@Serializable
internal data class GqlClipEdge(val node: GqlClipNode? = null)

@Serializable
internal data class GqlClipNode(
    val slug: String? = null,
    val title: String? = null,
    val viewCount: Int? = null,
    val durationSeconds: Double? = null,
    val createdAt: String? = null,
    val videoOffsetSeconds: Long? = null,
    val thumbnailURL: String? = null,
    val video: GqlClipVideo? = null,
    val broadcaster: GqlClipUser? = null,
    val curator: GqlClipUser? = null,
    val game: GqlClipGame? = null,
    val playbackAccessToken: PlaybackAccessTokenValue? = null,
    val videoQualities: List<GqlClipQuality?>? = null,
)

@Serializable
internal data class GqlClipVideo(val id: String? = null)

@Serializable
internal data class GqlClipUser(val id: String? = null, val login: String? = null, val displayName: String? = null)

@Serializable
internal data class GqlClipGame(val id: String? = null, val name: String? = null, val displayName: String? = null)

@Serializable
internal data class GqlClipQuality(val frameRate: Double? = null, val quality: String? = null, val sourceURL: String? = null)

internal fun GqlClipNode.toClipInfo(): ClipInfo? {
    val slug = slug?.takeIf { it.isNotBlank() } ?: return null
    val vodId = video?.id.orEmpty()
    return ClipInfo(
        slug = slug,
        title = title.orEmpty(),
        broadcasterId = broadcaster?.id.orEmpty(),
        broadcasterLogin = broadcaster?.login.orEmpty().lowercase(),
        broadcasterName = broadcaster?.displayName ?: broadcaster?.login.orEmpty(),
        creatorName = curator?.displayName ?: curator?.login.orEmpty(),
        gameName = game?.displayName ?: game?.name.orEmpty(),
        viewCount = viewCount ?: 0,
        durationSeconds = durationSeconds ?: 0.0,
        createdAt = createdAt.orEmpty(),
        thumbnailUrl = thumbnailURL.orEmpty(),
        vodId = vodId,
        // An offset into a video that no longer exists leads nowhere.
        vodOffsetSeconds = videoOffsetSeconds?.takeIf { vodId.isNotBlank() && it >= 0 },
    )
}
