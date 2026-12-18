package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChannelInfo
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.repository.ChannelRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Who a chatter is, for the card a click on their name opens. The name and colour
 * come from the clicked row, so the card has something to show at once; the
 * profile and follow date fill in as they load (see [ChatUserCardLoader]).
 */
data class ChatUserCard(
    val login: String,
    val displayName: String,
    val color: String,
    /** The row whose name was clicked, offered for Reply when it can take one. */
    val origin: ChatMessage? = null,
    /** Helix (or anonymous GQL) profile: avatar and account creation date. Null until loaded or if it failed. */
    val profile: ChannelInfo? = null,
    val profileLoading: Boolean = true,
    /** Null while loading, false when it is unknown (no date came back); never "not following". */
    val followKnown: Boolean? = null,
    /** ISO-8601; set only when [followKnown] is true. */
    val followedAt: String? = null,
) {
    /** The name to show: the profile's once loaded, else the one chat gave. */
    val shownName: String get() = profile?.displayName?.ifBlank { null } ?: displayName

    /** What Mention writes after the `@` (see [Chatter.mentionName]). */
    val mentionName: String get() = mentionNameFor(login, displayName)

    /** Whether Reply can be offered: only for a real Twitch message (see [canReplyTo]). */
    val canReply: Boolean get() = origin?.canReplyTo() == true

    companion object {
        /** The card for [message]'s author, or null for a row with no author (system lines). */
        fun of(message: ChatMessage): ChatUserCard? {
            if (message.isSystem || message.username.isBlank()) return null
            return ChatUserCard(
                login = message.username.lowercase(),
                displayName = message.displayName.ifBlank { message.username },
                color = message.color,
                origin = message,
            )
        }

        /**
         * The card for `/user name`: dressed from their latest line in [messages] when
         * they have one, so the name shows in their colour before the profile loads.
         */
        fun forLogin(login: String, messages: List<ChatMessage>): ChatUserCard {
            val clean = login.trim().removePrefix("@").lowercase()
            val last = messages.lastOrNull { !it.isSystem && it.username.equals(clean, ignoreCase = true) }
            return ChatUserCard(
                login = clean,
                displayName = last?.displayName?.ifBlank { null } ?: login.trim().removePrefix("@"),
                color = last?.color.orEmpty(),
            )
        }
    }
}

/** The card's "their messages" list: [login]'s own lines in [messages], the newest [limit]. */
fun messagesFrom(login: String, messages: List<ChatMessage>, limit: Int = 30): List<ChatMessage> =
    messages.filter { !it.isSystem && it.username.equals(login, ignoreCase = true) }.takeLast(limit)

/**
 * Fills a [ChatUserCard] in: the profile (avatar, account age) and when they followed
 * the channel, looked up side by side. Either lookup failing only hides its line.
 */
class ChatUserCardLoader(
    private val profile: suspend (login: String) -> ChannelInfo?,
    private val followAge: suspend (user: String, channel: String) -> FollowAgeClient.FollowAge?,
) {
    constructor(channels: ChannelRepository, followAge: FollowAgeClient, moderatorFollow: ModeratorFollowAge? = null) : this(
        profile = { channels.getChannel(it) },
        // A moderator or broadcaster gets Twitch's own answer; everyone else the public lookup.
        followAge = { user, channel -> moderatorFollow?.load(user, channel) ?: followAge.load(user, channel) },
    )

    /**
     * Looks up [card]'s profile and follow date in [channelLogin], handing each result
     * to [update] as a change to apply. Returns once both are in. The caller applies a
     * change only while the same card is still open: a lookup that finishes after
     * another name was clicked must not land on that one.
     */
    suspend fun fill(card: ChatUserCard, channelLogin: String, update: ((ChatUserCard) -> ChatUserCard) -> Unit) =
        coroutineScope {
            launch {
                val loaded = try {
                    profile(card.login)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                update { it.copy(profile = loaded, profileLoading = false) }
            }
            launch {
                val follow = followAge(card.login, channelLogin)
                // A missing date is not "not following" unless Twitch itself said so (a moderator or broadcaster
                // lookup through Helix, see ModeratorFollowAge): Twitch no longer publishes follow data
                // publicly, so the service answers null for people who do follow. Unknown hides the line.
                update { it.copy(followKnown = follow?.followedAt != null || follow?.definitelyNotFollowing == true, followedAt = follow?.followedAt) }
            }
        }
}

/** [change] applied to [current] when it is still the card for [login]; otherwise [current] as is. */
fun ChatUserCard?.updatedFor(login: String, change: (ChatUserCard) -> ChatUserCard): ChatUserCard? =
    if (this != null && this.login == login) change(this) else this
