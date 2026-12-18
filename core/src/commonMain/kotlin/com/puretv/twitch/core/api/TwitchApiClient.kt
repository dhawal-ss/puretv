package com.puretv.twitch.core.api

import com.puretv.twitch.core.model.ChannelEmote
import com.puretv.twitch.core.model.ChannelInfo
import com.puretv.twitch.core.model.EmoteProvider
import com.puretv.twitch.core.model.GameInfo
import com.puretv.twitch.core.model.MutedSegment
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.model.VideoType
import com.puretv.twitch.core.stream.TwitchGqlDirectoryClient
import com.puretv.twitch.core.stream.toSizeTemplate
import com.puretv.twitch.core.model.parseTwitchDuration
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.random.Random

/**
 * Thin wrapper over the Twitch Helix REST API.
 *
 * - [tokenProvider] supplies the latest cached user/app access token (from the
 *   platform's [TokenHolder]). This client does NOT itself refresh — token
 *   refresh is the platform store's responsibility (desktop:
 *   `DesktopSettingsStore.refreshIfNeeded`, invoked at app start). There is no
 *   in-client refresh interceptor.
 * - 429 responses are normalized to [RateLimitedException] by the client's
 *   response validator and retried with jittered exponential backoff via
 *   [withRateLimitRetry].
 */
class TwitchApiClient(
    private val httpClient: HttpClient,
    private val tokenProvider: () -> String?,
) {
    private suspend fun authedClient() = httpClient.also { /* headers attached per-request below */ }

    /**
     * True when a user token is on hand, read fresh on every call because sign
     * in and sign out happen while the app runs. A blank token counts as none:
     * Helix would refuse it exactly as it refuses a missing one.
     */
    fun hasUserToken(): Boolean = !tokenProvider().isNullOrBlank()

    /**
     * Where Twitch's own chat emotes and badges come from while nobody is signed in:
     * Helix refuses those reads without a user token, anonymous GQL does not. Set once by
     * the DI graph; null (tests, tools) keeps Helix as the only source. Signed in, Helix
     * stays the source, so this adds no calls for a signed-in viewer.
     */
    @Volatile var anonymousChat: TwitchGqlDirectoryClient? = null

    private fun signedOutChat(): TwitchGqlDirectoryClient? = anonymousChat?.takeIf { !hasUserToken() }

    private suspend inline fun <reified T> get(
        path: String,
        params: Map<String, String?> = emptyMap(),
    ): T = withRateLimitRetry {
        authedClient().get("${TwitchConfig.API_BASE}$path") {
            header("Client-Id", TwitchConfig.CLIENT_ID)
            tokenProvider()?.let { header("Authorization", "Bearer $it") }
            params.forEach { (k, v) -> if (v != null) parameter(k, v) }
        }.body()
    }

    /** GET /streams — by user login(s), user id(s) and/or game id(s). Up to 100 users per call. */
    suspend fun getStreams(
        userLogins: List<String> = emptyList(),
        gameIds: List<String> = emptyList(),
        first: Int = 20,
        userIds: List<String> = emptyList(),
    ): List<StreamInfo> {
        val resp: HelixEnvelope<StreamInfo> = withRateLimitRetry {
            authedClient().get("${TwitchConfig.API_BASE}/streams") {
                header("Client-Id", TwitchConfig.CLIENT_ID)
                tokenProvider()?.let { header("Authorization", "Bearer $it") }
                userLogins.forEach { parameter("user_login", it) }
                userIds.forEach { parameter("user_id", it) }
                gameIds.forEach { parameter("game_id", it) }
                parameter("first", first.toString())
            }.body()
        }
        return resp.data
    }

    /**
     * GET /streams/followed: every live stream [userId] follows, following the
     * pagination cursor. One call usually covers it, where checking each follow
     * costs one /streams call per 100 follows. Uses the user:read:follows scope
     * PureTV already asks for, so no one has to sign in again.
     */
    suspend fun getFollowedStreams(userId: String): List<StreamInfo> {
        val all = mutableListOf<StreamInfo>()
        var cursor: String? = null
        do {
            val resp: HelixPagedEnvelope<StreamInfo> = withRateLimitRetry {
                authedClient().get("${TwitchConfig.API_BASE}/streams/followed") {
                    header("Client-Id", TwitchConfig.CLIENT_ID)
                    tokenProvider()?.let { header("Authorization", "Bearer $it") }
                    parameter("user_id", userId)
                    parameter("first", "100")
                    if (cursor != null) parameter("after", cursor)
                }.body()
            }
            all += resp.data
            cursor = resp.pagination.cursor?.takeIf { it.isNotBlank() && resp.data.isNotEmpty() }
        } while (cursor != null && all.size < MAX_FOLLOWED_STREAMS)
        return all
    }

    /** Convenience: is a single channel currently live? Returns the StreamInfo if so. */
    suspend fun getLiveStream(userLogin: String): StreamInfo? = getStreams(userLogins = listOf(userLogin)).firstOrNull()

    /** GET /users — resolve login(s) or id(s) to full user profiles. */
    suspend fun getUsers(logins: List<String> = emptyList(), ids: List<String> = emptyList()): List<ChannelInfo> {
        val resp: HelixEnvelope<ChannelInfo> = withRateLimitRetry {
            authedClient().get("${TwitchConfig.API_BASE}/users") {
                header("Client-Id", TwitchConfig.CLIENT_ID)
                tokenProvider()?.let { header("Authorization", "Bearer $it") }
                logins.forEach { parameter("login", it) }
                ids.forEach { parameter("id", it) }
            }.body()
        }
        return resp.data
    }

    /**
     * GET /chat/emotes/global — Twitch's first-party global emote set.
     * No extra OAuth scope required (an app/user token works). Best-effort:
     * any failure yields an empty list so the picker degrades gracefully.
     */
    suspend fun getGlobalEmotes(): List<ChannelEmote> {
        // Twitch's global set rarely changes and every stream open asks for it,
        // so the first real answer is kept for the session.
        globalEmotesCache?.let { return it }
        val anonymous = signedOutChat()
        val fresh = if (anonymous != null) {
            runCatching { anonymous.globalEmotes() }.getOrDefault(emptyList())
        } else {
            runCatching {
                val resp: HelixEnvelope<TwitchEmoteDto> = withRateLimitRetry {
                    authedClient().get("${TwitchConfig.API_BASE}/chat/emotes/global") {
                        header("Client-Id", TwitchConfig.CLIENT_ID)
                        tokenProvider()?.let { header("Authorization", "Bearer $it") }
                    }.body()
                }
                parseTwitchEmotes(resp)
            }.getOrDefault(emptyList())
        }
        if (fresh.isNotEmpty()) globalEmotesCache = fresh
        return fresh
    }

    @Volatile private var globalEmotesCache: List<ChannelEmote>? = null

    /**
     * GET /chat/emotes?broadcaster_id= — a channel's first-party Twitch emotes
     * (sub/bits/follower). Best-effort: failures degrade to an empty list.
     */
    suspend fun getChannelTwitchEmotes(broadcasterId: String): List<ChannelEmote> {
        signedOutChat()?.let { anonymous ->
            return runCatching { anonymous.channelEmotes(broadcasterId) }.getOrDefault(emptyList())
        }
        return helixChannelTwitchEmotes(broadcasterId)
    }

    private suspend fun helixChannelTwitchEmotes(broadcasterId: String): List<ChannelEmote> = runCatching {
        val resp: HelixEnvelope<TwitchEmoteDto> = withRateLimitRetry {
            authedClient().get("${TwitchConfig.API_BASE}/chat/emotes") {
                header("Client-Id", TwitchConfig.CLIENT_ID)
                tokenProvider()?.let { header("Authorization", "Bearer $it") }
                parameter("broadcaster_id", broadcasterId)
            }.body()
        }
        parseTwitchEmotes(resp)
    }.getOrDefault(emptyList())

    /**
     * GET /chat/badges/global — Twitch's first-party global chat badges
     * (admin, staff, turbo, global mod, …). Best-effort: failures degrade to empty.
     */
    suspend fun getGlobalChatBadges(): List<ChatBadgeSetDto> {
        signedOutChat()?.let { anonymous ->
            return runCatching { anonymous.globalBadgeSets() }.getOrDefault(emptyList())
        }
        return helixGlobalChatBadges()
    }

    private suspend fun helixGlobalChatBadges(): List<ChatBadgeSetDto> = runCatching {
        val resp: HelixEnvelope<ChatBadgeSetDto> = get("/chat/badges/global")
        resp.data
    }.getOrDefault(emptyList())

    /**
     * GET /chat/badges?broadcaster_id= — a channel's own badge sets (subscriber
     * tiers, bits, founder, …). Channel sets override global on a set-id collision.
     * Best-effort: failures degrade to an empty list.
     */
    suspend fun getChannelChatBadges(broadcasterId: String): List<ChatBadgeSetDto> {
        signedOutChat()?.let { anonymous ->
            return runCatching { anonymous.channelBadgeSets(broadcasterId) }.getOrDefault(emptyList())
        }
        return helixChannelChatBadges(broadcasterId)
    }

    private suspend fun helixChannelChatBadges(broadcasterId: String): List<ChatBadgeSetDto> = runCatching {
        val resp: HelixEnvelope<ChatBadgeSetDto> = get("/chat/badges", mapOf("broadcaster_id" to broadcasterId))
        resp.data
    }.getOrDefault(emptyList())

    /**
     * GET /channels/followed — ALL channels followed by [userId], following the
     * Helix pagination cursor until exhausted. Requires user:read:follows scope.
     */
    suspend fun getAllFollowedChannels(userId: String): List<FollowedChannel> {
        val all = mutableListOf<FollowedChannel>()
        var cursor: String? = null
        do {
            val resp: HelixPagedEnvelope<FollowedChannel> = withRateLimitRetry {
                authedClient().get("${TwitchConfig.API_BASE}/channels/followed") {
                    header("Client-Id", TwitchConfig.CLIENT_ID)
                    tokenProvider()?.let { header("Authorization", "Bearer $it") }
                    parameter("user_id", userId)
                    parameter("first", "100")
                    if (cursor != null) parameter("after", cursor)
                }.body()
            }
            all += resp.data
            cursor = resp.pagination.cursor
        } while (!cursor.isNullOrBlank())
        return all
    }

    /**
     * GET /channels/followed?broadcaster_id= — whether [userId] follows [broadcasterId].
     * Twitch answers with that one channel when followed and an empty list when not.
     * Same user:read:follows scope as the full list. Throws on failure, so a network
     * error is never mistaken for "not following".
     *
     * There is no write counterpart: Helix removed Create/Delete User Follows on
     * 2021-07-27, so following and unfollowing only happen on twitch.tv or Twitch's
     * own apps.
     */
    suspend fun isFollowing(userId: String, broadcasterId: String): Boolean {
        val resp: HelixPagedEnvelope<FollowedChannel> =
            get("/channels/followed", mapOf("user_id" to userId, "broadcaster_id" to broadcasterId))
        return resp.data.any { it.broadcaster_id == broadcasterId }
    }

    /**
     * GET /channels/followers for one user in one channel: the follow entry, or an empty
     * list when they do not follow. Helix answers only the channel's broadcaster and its
     * moderators, with `moderator:read:followers`; anyone else gets a [HelixApiException]
     * (401 or 403).
     */
    suspend fun getChannelFollowers(broadcasterId: String, userId: String): List<ChannelFollower> {
        val resp: HelixEnvelope<ChannelFollower> =
            get("/channels/followers", mapOf("broadcaster_id" to broadcasterId, "user_id" to userId))
        return resp.data
    }

    /** GET /games/top — top live categories. */
    suspend fun getTopGames(first: Int = 20): List<GameInfo> {
        val resp: HelixEnvelope<GameInfo> = get("/games/top", mapOf("first" to first.toString()))
        return resp.data
    }

    /**
     * GET /games/top, one page of [first] (Helix allows up to 100) starting at the
     * [after] cursor. The returned cursor is null on the last page.
     */
    suspend fun getTopGamesPage(first: Int = 100, after: String? = null): GamesPage {
        val resp: HelixPagedEnvelope<GameInfo> = withRateLimitRetry {
            authedClient().get("${TwitchConfig.API_BASE}/games/top") {
                header("Client-Id", TwitchConfig.CLIENT_ID)
                tokenProvider()?.let { header("Authorization", "Bearer $it") }
                parameter("first", first.coerceIn(1, 100).toString())
                if (after != null) parameter("after", after)
            }.body()
        }
        return GamesPage(resp.data, resp.pagination.cursor?.takeIf { it.isNotBlank() })
    }

    /**
     * GET /search/categories. Helix hands back fixed-size box art (`-52x72.jpg`),
     * so it is turned back into the `{width}x{height}` template the tiles fill.
     */
    suspend fun searchCategories(query: String, first: Int = 20): List<GameInfo> {
        val resp: HelixEnvelope<GameInfo> = get(
            "/search/categories",
            mapOf("query" to query, "first" to first.coerceIn(1, 100).toString()),
        )
        return resp.data.map { it.copy(boxArtUrl = toSizeTemplate(it.boxArtUrl)) }
    }

    /** GET /search/channels — search by query string. */
    suspend fun searchChannels(query: String, liveOnly: Boolean = false): List<ChannelSearchResult> {
        val resp: HelixEnvelope<ChannelSearchResult> = get(
            "/search/channels",
            mapOf("query" to query, "live_only" to liveOnly.toString()),
        )
        return resp.data
    }

    /** GET /streams?user_login= — quick "is this channel live right now" check. */
    suspend fun isChannelLive(userLogin: String): Boolean = getLiveStream(userLogin) != null

    /**
     * GET /videos — a channel's past videos. [type] null => Helix "all"
     * (archive + highlight + upload). [after] is the pagination cursor.
     */
    suspend fun getVideos(
        userId: String,
        type: VideoType? = null,
        first: Int = 20,
        after: String? = null,
    ): VideoPage {
        val typeParam = when (type) {
            VideoType.ARCHIVE -> "archive"
            VideoType.HIGHLIGHT -> "highlight"
            VideoType.UPLOAD -> "upload"
            VideoType.UNKNOWN, null -> "all"
        }
        val resp: HelixPagedEnvelope<HelixVideo> = withRateLimitRetry {
            authedClient().get("${TwitchConfig.API_BASE}/videos") {
                header("Client-Id", TwitchConfig.CLIENT_ID)
                tokenProvider()?.let { header("Authorization", "Bearer $it") }
                parameter("user_id", userId)
                parameter("type", typeParam)
                parameter("first", first.toString())
                if (after != null) parameter("after", after)
            }.body()
        }
        return VideoPage(resp.data.map { it.toDomain() }, resp.pagination.cursor)
    }

    /** GET /videos?id=: one past video by its id, or null when Helix has no such video. */
    suspend fun getVideoById(videoId: String): VideoInfo? {
        val resp: HelixPagedEnvelope<HelixVideo> = withRateLimitRetry {
            authedClient().get("${TwitchConfig.API_BASE}/videos") {
                header("Client-Id", TwitchConfig.CLIENT_ID)
                tokenProvider()?.let { header("Authorization", "Bearer $it") }
                parameter("id", videoId)
            }.body()
        }
        return resp.data.firstOrNull()?.toDomain()
    }

    /**
     * GET /clips for one channel: the most viewed clips made between [startedAt] and
     * [endedAt] (RFC 3339), or of all time when both are null. Helix sorts by views
     * itself. Both ends are sent together on purpose: given only `started_at`, Helix
     * quietly closes the window a week later, so "last 30 days" would be the oldest week.
     */
    suspend fun getClips(
        broadcasterId: String,
        startedAt: String? = null,
        endedAt: String? = null,
        first: Int = 20,
        after: String? = null,
    ): HelixClipPage {
        val resp: HelixPagedEnvelope<HelixClip> = withRateLimitRetry {
            authedClient().get("${TwitchConfig.API_BASE}/clips") {
                header("Client-Id", TwitchConfig.CLIENT_ID)
                tokenProvider()?.let { header("Authorization", "Bearer $it") }
                parameter("broadcaster_id", broadcasterId)
                parameter("first", first.coerceIn(1, 100).toString())
                if (startedAt != null) parameter("started_at", startedAt)
                if (endedAt != null) parameter("ended_at", endedAt)
                if (after != null) parameter("after", after)
            }.body()
        }
        return HelixClipPage(resp.data, resp.pagination.cursor?.takeIf { it.isNotBlank() })
    }

    /** GET /games?id= for up to 100 ids: names for the categories clips only carry ids for. */
    suspend fun getGamesByIds(ids: List<String>): List<GameInfo> {
        val wanted = ids.filter { it.isNotBlank() }.distinct().take(100)
        if (wanted.isEmpty()) return emptyList()
        val resp: HelixEnvelope<GameInfo> = withRateLimitRetry {
            authedClient().get("${TwitchConfig.API_BASE}/games") {
                header("Client-Id", TwitchConfig.CLIENT_ID)
                tokenProvider()?.let { header("Authorization", "Bearer $it") }
                wanted.forEach { parameter("id", it) }
            }.body()
        }
        return resp.data
    }

    // ---- The signed-in token ----------------------------------------------------

    /**
     * GET id.twitch.tv/oauth2/validate for the current token, remembered per token,
     * so it is asked once per sign-in or refresh. Null when signed out or when the
     * answer could not be had (offline, or Twitch refused the token). A null means
     * "unknown", never "signed out": this only informs features that need a newer
     * scope, and nothing here touches the stored session. Not Helix, so the shared
     * client's Helix error validator leaves its status alone.
     */
    suspend fun tokenInfo(): TokenInfo? {
        val token = tokenProvider()?.takeIf { it.isNotBlank() } ?: return null
        tokenInfoCache?.let { (cachedFor, info) -> if (cachedFor == token) return info }
        val info = runCatching {
            val response = httpClient.get("${TwitchConfig.AUTH_BASE}/validate") {
                header("Authorization", "OAuth $token")
            }
            if (response.status.isSuccess()) response.body<TokenInfo>() else null
        }.getOrNull() ?: return null
        tokenInfoCache = token to info
        return info
    }

    @Volatile private var tokenInfoCache: Pair<String, TokenInfo>? = null

    // ---- The signed-in viewer's own Twitch emotes ------------------------------

    /**
     * GET /chat/emotes/user: every Twitch emote [userId] may use anywhere (subs to
     * any channel, follower and bits-tier emotes), following the cursor. With
     * [broadcasterId], that channel's follower emotes are included too. Twitch's
     * globals are left out (they are loaded on their own).
     *
     * Needs `user:read:emotes`, which sign-ins from before PureTV asked for it lack:
     * Helix then answers 401 "Missing scope". That is thrown as is so the caller can
     * fall back to [getEmoteSets]; it says nothing about the session.
     */
    suspend fun getUserEmotes(userId: String, broadcasterId: String? = null): List<ChannelEmote> {
        val all = mutableListOf<TwitchEmoteDto>()
        var cursor: String? = null
        var pages = 0
        do {
            val resp: HelixPagedEnvelope<TwitchEmoteDto> = withRateLimitRetry {
                authedClient().get("${TwitchConfig.API_BASE}/chat/emotes/user") {
                    header("Client-Id", TwitchConfig.CLIENT_ID)
                    tokenProvider()?.let { header("Authorization", "Bearer $it") }
                    parameter("user_id", userId)
                    if (broadcasterId != null) parameter("broadcaster_id", broadcasterId)
                    if (cursor != null) parameter("after", cursor)
                }.body()
            }
            all += resp.data
            cursor = resp.pagination.cursor?.takeIf { it.isNotBlank() && resp.data.isNotEmpty() }
        } while (cursor != null && ++pages < MAX_USER_EMOTE_PAGES)
        return parseOwnedTwitchEmotes(all)
    }

    /**
     * GET /chat/emotes/set for [setIds] (from chat's `emote-sets` tag), at most 25
     * ids per request as Helix allows. Needs no scope, so it works on any sign-in.
     * Best-effort: a request that fails is skipped. Globals are left out.
     */
    suspend fun getEmoteSets(setIds: List<String>): List<ChannelEmote> {
        val all = mutableListOf<TwitchEmoteDto>()
        for (chunk in emoteSetChunks(setIds)) {
            runCatching {
                val resp: HelixEnvelope<TwitchEmoteDto> = withRateLimitRetry {
                    authedClient().get("${TwitchConfig.API_BASE}/chat/emotes/set") {
                        header("Client-Id", TwitchConfig.CLIENT_ID)
                        tokenProvider()?.let { header("Authorization", "Bearer $it") }
                        chunk.forEach { parameter("emote_set_id", it) }
                    }.body()
                }
                resp.data
            }.getOrNull()?.let { all += it }
        }
        return parseOwnedTwitchEmotes(all)
    }

    // ---- Chat actions (the slash commands) -------------------------------------
    //
    // Twitch retired these IRC commands in February 2023; each is a Helix call now.
    // Failures throw [HelixApiException] carrying Twitch's message. None of them is
    // retried on 429: a whisper or ban limit will not lift in the few seconds a
    // retry waits, and the viewer is better told at once.

    /** POST /whispers. Scope user:manage:whispers; the sender needs a verified phone number. */
    suspend fun sendWhisper(fromUserId: String, toUserId: String, message: String) =
        helixSend(
            HttpMethod.Post, "/whispers",
            listOf("from_user_id" to fromUserId, "to_user_id" to toUserId),
            buildJsonObject { put("message", message) },
        )

    /**
     * GET /users/blocks: the logins [userId] has blocked, all pages (at most [MAX_BLOCKED_PAGES]
     * of 100). Needs `user:read:blocked_users`; without it Helix answers 401 "Missing scope",
     * thrown as is so the caller can leave the list as it was.
     */
    suspend fun getBlockedLogins(userId: String): List<String> {
        val logins = LinkedHashSet<String>()
        var cursor: String? = null
        var pages = 0
        do {
            val page: HelixPagedEnvelope<BlockedUserDto> = get(
                "/users/blocks",
                mapOf("broadcaster_id" to userId, "first" to "100", "after" to cursor),
            )
            page.data.forEach { if (it.user_login.isNotBlank()) logins += it.user_login.lowercase() }
            cursor = page.pagination.cursor?.takeIf { it.isNotBlank() && page.data.isNotEmpty() }
        } while (cursor != null && ++pages < MAX_BLOCKED_PAGES)
        return logins.toList()
    }

    /** PUT /users/blocks. Scope user:manage:blocked_users. */
    suspend fun blockUser(targetUserId: String) =
        helixSend(HttpMethod.Put, "/users/blocks", listOf("target_user_id" to targetUserId))

    /** DELETE /users/blocks. Scope user:manage:blocked_users. */
    suspend fun unblockUser(targetUserId: String) =
        helixSend(HttpMethod.Delete, "/users/blocks", listOf("target_user_id" to targetUserId))

    /**
     * POST /moderation/bans: a ban, or a timeout of [durationSeconds] (1 to
     * 1,209,600). Scope moderator:manage:banned_users.
     */
    suspend fun banUser(broadcasterId: String, moderatorId: String, userId: String, durationSeconds: Int? = null, reason: String? = null) =
        helixSend(
            HttpMethod.Post, "/moderation/bans",
            listOf("broadcaster_id" to broadcasterId, "moderator_id" to moderatorId),
            banBody(userId, durationSeconds, reason),
        )

    /** DELETE /moderation/bans: lifts a ban or a timeout. Scope moderator:manage:banned_users. */
    suspend fun unbanUser(broadcasterId: String, moderatorId: String, userId: String) =
        helixSend(
            HttpMethod.Delete, "/moderation/bans",
            listOf("broadcaster_id" to broadcasterId, "moderator_id" to moderatorId, "user_id" to userId),
        )

    /** DELETE /moderation/chat: one message, or the whole chat when [messageId] is null. Scope moderator:manage:chat_messages. */
    suspend fun deleteChatMessages(broadcasterId: String, moderatorId: String, messageId: String? = null) =
        helixSend(
            HttpMethod.Delete, "/moderation/chat",
            listOfNotNull("broadcaster_id" to broadcasterId, "moderator_id" to moderatorId, messageId?.let { "message_id" to it }),
        )

    /** PATCH /chat/settings with only the fields [update] sets. Scope moderator:manage:chat_settings. */
    suspend fun updateChatSettings(broadcasterId: String, moderatorId: String, update: ChatSettingsUpdate) =
        helixSend(
            HttpMethod.Patch, "/chat/settings",
            listOf("broadcaster_id" to broadcasterId, "moderator_id" to moderatorId),
            update.toJson(),
        )

    /** PUT /chat/color: a named color or (Turbo and Prime only) a `#RRGGBB` hex. Scope user:manage:chat_color. */
    suspend fun updateChatColor(userId: String, color: String) =
        helixSend(HttpMethod.Put, "/chat/color", listOf("user_id" to userId, "color" to color))

    /** POST /chat/announcements. [color] is blue, green, orange, purple or null for the channel's accent. Scope moderator:manage:announcements. */
    suspend fun sendAnnouncement(broadcasterId: String, moderatorId: String, message: String, color: String? = null) =
        helixSend(
            HttpMethod.Post, "/chat/announcements",
            listOf("broadcaster_id" to broadcasterId, "moderator_id" to moderatorId),
            buildJsonObject {
                put("message", message)
                if (color != null) put("color", color)
            },
        )

    private suspend fun helixSend(
        method: HttpMethod,
        path: String,
        params: List<Pair<String, String>>,
        body: JsonObject? = null,
    ) {
        authedClient().request("${TwitchConfig.API_BASE}$path") {
            this.method = method
            header("Client-Id", TwitchConfig.CLIENT_ID)
            tokenProvider()?.let { header("Authorization", "Bearer $it") }
            params.forEach { (k, v) -> parameter(k, v) }
            if (body != null) setBody(TextContent(body.toString(), ContentType.Application.Json))
        }
    }

    /**
     * Wraps a Helix call with 429-aware retry: exponential backoff with full jitter,
     * honoring `Ratelimit-Reset` when present. Caps at [maxAttempts].
     */
    private suspend inline fun <T> withRateLimitRetry(maxAttempts: Int = 4, block: () -> T): T {
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt < maxAttempts) {
            try {
                return block()
            } catch (e: RateLimitedException) {
                lastError = e
                val backoffMs = (500L * (1 shl attempt)) + Random.nextLong(0, 250)
                delay(backoffMs)
                attempt++
            }
        }
        throw lastError ?: IllegalStateException("Rate limit retry exhausted")
    }
}

class RateLimitedException(val resetEpochSeconds: Long?) : Exception("Twitch Helix rate limited (429)")

/**
 * Thrown by the shared HttpClient's response validator (see `buildKtorClient`)
 * when a Helix (api.twitch.tv/helix) call returns a non-2xx status OTHER than 429.
 *
 * Audit H1: without this, a 401/403/500 JSON error envelope deserialized cleanly
 * into an empty [HelixEnvelope] (`data` defaults to `[]`), so calls silently
 * returned no data and — critically — cursor-paginated loops truncated mid-stream
 * as if they were complete. This surfaces those failures loudly instead.
 *
 * Distinct from [RateLimitedException] (429): [withRateLimitRetry] retries that
 * one with backoff, but lets a [HelixApiException] propagate so callers that
 * `runCatching`-degrade still see "empty", while pagination can no longer be
 * silently cut short.
 */
class HelixApiException(
    val statusCode: Int,
    val statusDescription: String,
    /**
     * The `message` from Helix's error body (`{"error","status","message"}`) when
     * there was one: "Missing scope: user:manage:whispers", "The user specified in
     * the user_id field is already banned.", and so on. Written for developers, but
     * usually plain enough to show a viewer who asked for the action.
     */
    val twitchMessage: String? = null,
) : Exception("Twitch Helix request failed: HTTP $statusCode $statusDescription") {
    /**
     * A 401 about this one request lacking a permission, not about the sign-in:
     * Helix answers "Missing scope: x" when the token was granted before PureTV
     * asked for x. The session itself is fine, so this must never be handled as an
     * expired sign-in.
     */
    val isMissingScope: Boolean
        get() = statusCode == 401 && twitchMessage?.contains("missing scope", ignoreCase = true) == true
}

/** `message` from a Helix error body; null when the body is not that JSON. */
internal fun helixErrorMessage(body: String): String? = runCatching {
    Json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.contentOrNull
}.getOrNull()?.trim()?.ifBlank { null }

/**
 * What `GET id.twitch.tv/oauth2/validate` says about the current token: whose it
 * is and which scopes it carries. Tokens granted before PureTV asked for a scope
 * keep working for everything else; this is how a feature that needs a newer
 * scope finds out up front instead of failing.
 */
@Serializable
data class TokenInfo(
    @SerialName("user_id") val userId: String = "",
    val login: String = "",
    val scopes: List<String> = emptyList(),
) {
    fun has(scope: String): Boolean = scope in scopes
}

@Serializable
data class HelixEnvelope<T>(val data: List<T> = emptyList())

/** One entry from GET /chat/emotes(/global). `format` carries "static"/"animated". */
@Serializable
data class TwitchEmoteDto(
    val id: String = "",
    val name: String = "",
    val format: List<String> = emptyList(),
    /** "subscriptions", "follower", "bitstier", "globals", "smilies", ... */
    @SerialName("emote_type") val emoteType: String = "",
)

/** Twitch CDN image URL for an emote id; "animated" variant when the emote has one. */
internal fun twitchEmoteImageUrl(id: String, animated: Boolean): String {
    val fmt = if (animated) "animated" else "static"
    return "https://static-cdn.jtvnw.net/emoticons/v2/" + id + "/" + fmt + "/dark/2.0"
}

/** Maps a Helix emote envelope to [ChannelEmote]s, dropping blank-id/blank-name entries. */
internal fun parseTwitchEmotes(env: HelixEnvelope<TwitchEmoteDto>): List<ChannelEmote> =
    env.data.filter { it.id.isNotBlank() && it.name.isNotBlank() }.map {
        val animated = it.format.contains("animated")
        ChannelEmote(it.id, it.name, twitchEmoteImageUrl(it.id, animated), EmoteProvider.TWITCH, animated)
    }

/** One version (tier) of a chat badge set, with CDN image URLs at 1x/2x/4x. */
@Serializable
data class ChatBadgeVersionDto(
    val id: String = "",
    @SerialName("image_url_1x") val imageUrl1x: String = "",
    @SerialName("image_url_2x") val imageUrl2x: String = "",
    @SerialName("image_url_4x") val imageUrl4x: String = "",
    val title: String = "",
)

/** A chat badge set (e.g. "subscriber", "moderator") and its versions. */
@Serializable
data class ChatBadgeSetDto(
    @SerialName("set_id") val setId: String = "",
    val versions: List<ChatBadgeVersionDto> = emptyList(),
)

@Serializable
data class HelixPagination(val cursor: String? = null)

@Serializable
data class HelixPagedEnvelope<T>(
    val data: List<T> = emptyList(),
    val pagination: HelixPagination = HelixPagination(),
)

@Serializable
data class HelixMutedSegment(val duration: Int = 0, val offset: Int = 0)

@Serializable
data class HelixVideo(
    val id: String,
    @SerialName("user_id") val userId: String = "",
    @SerialName("user_login") val userLogin: String = "",
    @SerialName("user_name") val userName: String = "",
    val title: String = "",
    val description: String = "",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    @SerialName("view_count") val viewCount: Int = 0,
    val type: String = "",
    val duration: String = "",
    @SerialName("muted_segments") val mutedSegments: List<HelixMutedSegment>? = null,
    @SerialName("stream_id") val streamId: String? = null,
)

fun HelixVideo.toDomain(): VideoInfo =
    VideoInfo(
        id = id,
        userId = userId,
        userLogin = userLogin,
        userName = userName,
        title = title,
        description = description,
        type = VideoType.fromApi(type),
        durationSeconds = parseTwitchDuration(duration),
        createdAt = createdAt,
        publishedAt = publishedAt,
        thumbnailUrl = thumbnailUrl,
        viewCount = viewCount,
        mutedSegments = (mutedSegments ?: emptyList()).map {
            MutedSegment(durationSeconds = it.duration, offsetSeconds = it.offset)
        },
        streamId = streamId.orEmpty(),
    )

/** A clip as Helix `/clips` describes it. Helix has no broadcaster login or game name here. */
@Serializable
data class HelixClip(
    val id: String,
    @SerialName("broadcaster_id") val broadcasterId: String = "",
    @SerialName("broadcaster_name") val broadcasterName: String = "",
    @SerialName("creator_name") val creatorName: String = "",
    @SerialName("video_id") val videoId: String = "",
    @SerialName("game_id") val gameId: String = "",
    val title: String = "",
    @SerialName("view_count") val viewCount: Int = 0,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    val duration: Double = 0.0,
    /** Null when the clip's VOD is gone or the offset is not known yet. */
    @SerialName("vod_offset") val vodOffset: Long? = null,
)

/** One page of Helix clips; [cursor] is null on the last page. */
data class HelixClipPage(val clips: List<HelixClip>, val cursor: String?)

/** A page of videos plus the cursor for the next page (null when no more). */
data class VideoPage(val videos: List<VideoInfo>, val cursor: String?)

/** One page of categories; [cursor] fetches the next one and is null on the last page. */
data class GamesPage(val games: List<GameInfo>, val cursor: String?)

@Serializable
data class FollowedChannel(
    val broadcaster_id: String,
    val broadcaster_login: String,
    val broadcaster_name: String,
    val followed_at: String = "",
)

@Serializable
data class ChannelSearchResult(
    val id: String,
    val broadcaster_login: String,
    val display_name: String,
    val is_live: Boolean = false,
    val game_name: String = "",
    val thumbnail_url: String = "",
    val title: String = "",
)

/**
 * Returns true if the response indicates Helix rate limiting; callers wrap
 * the raw ktor call so the [HttpStatusCode.TooManyRequests] path can be
 * normalized into [RateLimitedException] for [TwitchApiClient.withRateLimitRetry].
 */
internal fun HttpStatusCode.isRateLimited(): Boolean = this == HttpStatusCode.TooManyRequests

/**
 * Convenience factory matching the platform Ktor engine wiring described in
 * SECTION 11 (Koin DI): OkHttp engine on both Android and Desktop, with a
 * defaultRequest block that injects the Client-Id once for every request.
 */
fun configureCommonDefaults(client: HttpClient) {
    // Hook point for Koin's `single { buildKtorClient() }` — kept here so both
    // platforms share identical default-request configuration.
}

/** Safety stop for [TwitchApiClient.getFollowedStreams]'s pagination: no one follows this many live channels. */
private const val MAX_FOLLOWED_STREAMS = 2_000

/** Safety stop for [TwitchApiClient.getUserEmotes]'s pagination. */
private const val MAX_USER_EMOTE_PAGES = 50

/** Helix's cap on `emote_set_id` values in one GET /chat/emotes/set. */
internal const val EMOTE_SETS_PER_REQUEST = 25

/** [setIds] without blanks or repeats, in requests of at most [EMOTE_SETS_PER_REQUEST]. */
internal fun emoteSetChunks(setIds: List<String>): List<List<String>> =
    setIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct().chunked(EMOTE_SETS_PER_REQUEST)

/**
 * The viewer's own emotes from /chat/emotes/user or /chat/emotes/set, as
 * [ChannelEmote]s. Twitch's globals are dropped (every app loads those on their
 * own, and listing them again would label them as the viewer's), as are the old
 * regex "smilies" whose names are patterns like `\:-?\)` rather than words.
 * Repeated names keep the first.
 */
internal fun parseOwnedTwitchEmotes(dtos: List<TwitchEmoteDto>): List<ChannelEmote> {
    val seen = HashSet<String>()
    return parseTwitchEmotes(
        HelixEnvelope(dtos.filter { it.emoteType != "globals" && '\\' !in it.name && seen.add(it.name) }),
    )
}

/** Body of POST /moderation/bans: no duration is a permanent ban. */
internal fun banBody(userId: String, durationSeconds: Int?, reason: String?): JsonObject = buildJsonObject {
    put(
        "data",
        buildJsonObject {
            put("user_id", userId)
            if (durationSeconds != null) put("duration", durationSeconds)
            if (!reason.isNullOrBlank()) put("reason", reason.take(500))
        },
    )
}

/**
 * The PATCH /chat/settings fields to change; null leaves a setting as it is.
 * Helix refuses a duration sent without its switch turned on, so [toJson] only
 * writes [slowModeWaitTime] and [followerModeDuration] alongside a `true`.
 */
data class ChatSettingsUpdate(
    val slowMode: Boolean? = null,
    val slowModeWaitTime: Int? = null,
    val followerMode: Boolean? = null,
    val followerModeDuration: Int? = null,
    val subscriberMode: Boolean? = null,
    val emoteMode: Boolean? = null,
    val uniqueChatMode: Boolean? = null,
) {
    internal fun toJson(): JsonObject = buildJsonObject {
        slowMode?.let { put("slow_mode", it) }
        if (slowMode == true && slowModeWaitTime != null) put("slow_mode_wait_time", slowModeWaitTime)
        followerMode?.let { put("follower_mode", it) }
        if (followerMode == true && followerModeDuration != null) put("follower_mode_duration", followerModeDuration)
        subscriberMode?.let { put("subscriber_mode", it) }
        emoteMode?.let { put("emote_mode", it) }
        uniqueChatMode?.let { put("unique_chat_mode", it) }
    }
}

/** One entry of GET /channels/followers. */
@Serializable
data class ChannelFollower(
    val user_id: String = "",
    val user_login: String = "",
    val followed_at: String = "",
)

/** One entry of GET /users/blocks. */
@Serializable
data class BlockedUserDto(
    val user_id: String = "",
    val user_login: String = "",
    val display_name: String = "",
)

/** Safety stop for [TwitchApiClient.getBlockedLogins]'s pagination (5,000 blocked accounts). */
private const val MAX_BLOCKED_PAGES = 50
