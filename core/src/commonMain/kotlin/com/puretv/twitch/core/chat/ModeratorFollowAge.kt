package com.puretv.twitch.core.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What Helix's followers lookup said about one user in one channel. */
sealed interface FollowerLookup {
    data class Following(val followedAt: String?) : FollowerLookup
    data object NotFollowing : FollowerLookup

    /**
     * An empty list that does not settle it. Helix answers anyone with the scope, but it
     * lists followers only to the broadcaster and the channel's moderators; everyone else
     * gets the total and an empty list, which reads exactly like "not following".
     */
    data object Withheld : FollowerLookup

    /** Helix refused: the token lacks the scope or is not accepted. */
    data object Refused : FollowerLookup
}

/**
 * Helix's answer for one user, read with who is asking in mind: an entry is a follow
 * date for anyone it is shown to, but an empty list only means "not following" when the
 * viewer is the broadcaster. A moderator's empty list and a regular viewer's withheld one
 * look the same, so both stay unknown.
 */
fun followerLookupOf(entries: List<com.puretv.twitch.core.api.ChannelFollower>, viewerId: String?, broadcasterId: String): FollowerLookup =
    when {
        entries.isNotEmpty() -> FollowerLookup.Following(entries.first().followed_at)
        !viewerId.isNullOrBlank() && viewerId == broadcasterId -> FollowerLookup.NotFollowing
        else -> FollowerLookup.Withheld
    }

/**
 * The authoritative follow date for the chat user card: Helix's channel followers, which
 * Twitch lists only for the channel's broadcaster and its moderators and only to a token
 * with `moderator:read:followers`. Anyone else (and older sign-ins without the scope) gets
 * null here, and the card falls back to the public lookup. Unlike that one, "not following"
 * from here is certain (see [followerLookupOf]).
 *
 * Takes its Helix pieces as functions so the rules are tested without a network.
 */
class ModeratorFollowAge(
    /** Whether the signed-in token carries `moderator:read:followers`; false when signed out. */
    private val hasScope: suspend () -> Boolean,
    /** The user id of a login, or null. */
    private val idOf: suspend (login: String) -> String?,
    /** Helix's answer for ([broadcasterId], [userId]); [FollowerLookup.Refused] when Helix refuses (401 or 403); throws on anything else. */
    private val lookup: suspend (broadcasterId: String, userId: String) -> FollowerLookup,
) {
    // Channels where Helix said no: do not ask again for every card.
    private val refused = HashSet<String>()
    private val lock = Mutex()

    suspend fun load(user: String, channel: String): FollowAgeClient.FollowAge? {
        val channelKey = channel.lowercase()
        if (lock.withLock { channelKey in refused }) return null
        return try {
            if (!hasScope()) return null
            val broadcaster = idOf(channelKey) ?: return null
            val target = idOf(user.lowercase()) ?: return null
            when (val found = lookup(broadcaster, target)) {
                is FollowerLookup.Following -> FollowAgeClient.FollowAge(found.followedAt?.ifBlank { null })
                FollowerLookup.Refused -> {
                    lock.withLock { refused += channelKey }
                    null
                }
                // Not remembered: a moderator gets a list for the people who do follow.
                FollowerLookup.Withheld -> null
                FollowerLookup.NotFollowing -> FollowAgeClient.FollowAge(followedAt = null, definitelyNotFollowing = true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}

/** The Helix-backed [ModeratorFollowAge] the apps use. */
fun moderatorFollowAge(api: com.puretv.twitch.core.api.TwitchApiClient, channels: com.puretv.twitch.core.repository.ChannelRepository) =
    ModeratorFollowAge(
        hasScope = { api.tokenInfo()?.has(MODERATOR_FOLLOWERS_SCOPE) == true },
        idOf = { login -> channels.getChannel(login)?.id?.ifBlank { null } },
        lookup = { broadcasterId, userId ->
            try {
                followerLookupOf(api.getChannelFollowers(broadcasterId, userId), api.tokenInfo()?.userId, broadcasterId)
            } catch (e: com.puretv.twitch.core.api.HelixApiException) {
                if (e.statusCode == 401 || e.statusCode == 403) FollowerLookup.Refused else throw e
            }
        },
    )

const val MODERATOR_FOLLOWERS_SCOPE = "moderator:read:followers"
