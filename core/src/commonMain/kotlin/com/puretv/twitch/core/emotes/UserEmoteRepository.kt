package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.api.emoteSetChunks
import com.puretv.twitch.core.model.ChannelEmote
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * The signed-in viewer's own Twitch emotes: subscriber emotes from every channel
 * they are subbed to, bits-tier emotes, and the current channel's follower emotes.
 * Without these the composer never offered a sub emote from another channel, and
 * the viewer's own lines showed its code as plain text (IRC does not echo your own
 * message back with an `emotes` tag, so it is matched by name; see [buildSelfEcho]).
 *
 * Two sources, best first:
 * - Helix GET /chat/emotes/user, which needs `user:read:emotes`. Sign-ins from
 *   before PureTV asked for it lack the scope; Helix then answers 401 "Missing
 *   scope", which is caught here and only means "use the other source".
 * - The emote set ids chat sends in GLOBALUSERSTATE / USERSTATE (`emote-sets`),
 *   looked up with GET /chat/emotes/set, which any token may call.
 *
 * Kept in memory per viewer and channel (follower emotes depend on the channel)
 * for [ttl], so reopening a stream does not ask again, and a sub bought meanwhile
 * still shows up within a few minutes. Never throws: no emotes is the fallback.
 */
class UserEmoteRepository(
    private val api: TwitchApiClient,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val ttl: Duration = 10.minutes,
) {
    private val lock = Mutex()
    private val cache = HashMap<String, Pair<TimeMark, List<ChannelEmote>>>()

    /**
     * Emotes [userId] may use in [broadcasterId]'s chat. [emoteSetIds] are chat's
     * `emote-sets`, used only when the token cannot list the emotes itself; pass
     * them again once chat has sent them (they arrive after the join).
     */
    suspend fun load(userId: String, broadcasterId: String?, emoteSetIds: List<String> = emptyList()): List<ChannelEmote> {
        if (userId.isBlank() || !api.hasUserToken()) return emptyList()
        // Unknown scopes (validate failed): try the full list anyway, a 401 falls through.
        val canList = api.tokenInfo()?.has(USER_EMOTES_SCOPE) ?: true
        if (canList) {
            val key = "user:$userId:${broadcasterId.orEmpty()}"
            cached(key)?.let { return it }
            runCatching { api.getUserEmotes(userId, broadcasterId) }.getOrNull()?.let { return remember(key, it) }
        }
        val sets = emoteSetChunks(emoteSetIds).flatten().sorted()
        if (sets.isEmpty()) return emptyList()
        val key = "sets:$userId:" + sets.joinToString(",")
        cached(key)?.let { return it }
        val found = runCatching { api.getEmoteSets(sets) }.getOrDefault(emptyList())
        return if (found.isEmpty()) found else remember(key, found)
    }

    private suspend fun cached(key: String): List<ChannelEmote>? = lock.withLock {
        cache[key]?.takeIf { (at, _) -> at.elapsedNow() < ttl }?.second
    }

    private suspend fun remember(key: String, emotes: List<ChannelEmote>): List<ChannelEmote> {
        lock.withLock { cache[key] = timeSource.markNow() to emotes }
        return emotes
    }

    private companion object {
        const val USER_EMOTES_SCOPE = "user:read:emotes"
    }
}

/**
 * The Twitch emotes a viewer's OWN line is matched against: the channel's (what
 * the picker offers) followed by the viewer's own from every other channel. The
 * channel's copy wins a name clash, as it does in the picker.
 */
fun ownTwitchEmotes(channel: List<ChannelEmote>, user: List<ChannelEmote>): List<ChannelEmote> {
    if (user.isEmpty()) return channel
    val names = channel.mapTo(HashSet()) { it.name }
    return channel + user.filter { it.name !in names }
}
