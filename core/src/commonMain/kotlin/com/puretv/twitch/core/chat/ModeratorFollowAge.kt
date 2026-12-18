package com.puretv.twitch.core.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What Helix's followers lookup said about one user in one channel. */
sealed interface FollowerLookup {
    data class Following(val followedAt: String?) : FollowerLookup
    data object NotFollowing : FollowerLookup

    /** Helix refused: the viewer is not a moderator of that channel, or the token lacks the scope. */
    data object Refused : FollowerLookup
}

/**
 * The authoritative follow date for the chat user card: Helix's channel followers, which
 * Twitch only answers for the channel's broadcaster and its moderators and only to a token
 * with `moderator:read:followers`. Anyone else (and older sign-ins without the scope) gets
 * null here, and the card falls back to the public lookup. Unlike that one, a Helix answer
 * of "no such follower" really is "not following".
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
    // Channels where Helix said no: not a moderator there, so do not ask again for every card.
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
                val entry = api.getChannelFollowers(broadcasterId, userId).firstOrNull()
                if (entry == null) FollowerLookup.NotFollowing else FollowerLookup.Following(entry.followed_at)
            } catch (e: com.puretv.twitch.core.api.HelixApiException) {
                if (e.statusCode == 401 || e.statusCode == 403) FollowerLookup.Refused else throw e
            }
        },
    )

const val MODERATOR_FOLLOWERS_SCOPE = "moderator:read:followers"
