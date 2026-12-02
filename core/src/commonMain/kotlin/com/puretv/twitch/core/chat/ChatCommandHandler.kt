package com.puretv.twitch.core.chat

import com.puretv.twitch.core.api.ChatSettingsUpdate
import com.puretv.twitch.core.api.HelixApiException
import com.puretv.twitch.core.api.RateLimitedException
import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import kotlinx.coroutines.CancellationException

/** The room a command runs in. Ids PureTV already has save a lookup; any left null are looked up. */
data class ChatCommandRoom(
    val channelLogin: String,
    val broadcasterId: String? = null,
    val selfUserId: String? = null,
)

/** What the composer should do with what the viewer typed. */
sealed class ChatSendOutcome {
    /** Send [wireText] to the room and echo [echoText] locally (plain chat, or `/me`). */
    data class SendMessage(val wireText: String, val echoText: String) : ChatSendOutcome()
    /** Show [text] as a local line in chat; nothing goes to the room. */
    data class Notice(val text: String) : ChatSendOutcome()
    /** `/user name`: the app may open its user card for [login]. */
    data class ShowUser(val login: String) : ChatSendOutcome()
    /** Done, and Twitch's own chat event will say so (an announcement, a cleared chat). */
    data object Done : ChatSendOutcome()
}

/**
 * Runs what the viewer typed in the composer: plain chat passes straight through,
 * slash commands become Helix calls, and every result (Twitch's refusal included)
 * comes back as a line for the viewer only.
 *
 * Sign-ins from before PureTV asked for a command's scope do not have it. That is
 * checked up front against [TwitchApiClient.tokenInfo] when Twitch answers it, and
 * otherwise caught from Helix's 401 "Missing scope". Either way the viewer is asked
 * to sign out and back in, and the 401 stays here: it never reaches the token
 * refreshers or anything else that could end the session.
 */
class ChatCommandHandler(private val api: TwitchApiClient) {

    suspend fun handle(input: String, room: ChatCommandRoom): ChatSendOutcome =
        when (val parsed = parseChatInput(input)) {
            is ParsedChatInput.Message -> ChatSendOutcome.SendMessage(parsed.text, parsed.text)
            is ParsedChatInput.Invalid -> ChatSendOutcome.Notice(parsed.text)
            is ParsedChatInput.Command -> run(parsed.command, room)
        }

    private suspend fun run(command: ChatCommand, room: ChatCommandRoom): ChatSendOutcome {
        when (command) {
            is ChatCommand.Me -> return ChatSendOutcome.SendMessage(actionChatBody(command.text), command.text)
            is ChatCommand.Help -> return ChatSendOutcome.Notice(CHAT_COMMANDS_HELP)
            is ChatCommand.UserCard -> return ChatSendOutcome.ShowUser(command.login)
            else -> {}
        }
        if (!api.hasUserToken()) return ChatSendOutcome.Notice("Sign in to use chat commands.")
        val need = requirementFor(command) ?: return ChatSendOutcome.Notice(CHAT_COMMANDS_HELP)
        val token = api.tokenInfo()
        if (token != null && !token.has(need.scope)) return ChatSendOutcome.Notice(missingScopeText(need))
        return try {
            execute(command, room, token?.userId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: LookupFailed) {
            ChatSendOutcome.Notice(e.text)
        } catch (e: HelixApiException) {
            ChatSendOutcome.Notice(failureText(e, need))
        } catch (e: RateLimitedException) {
            ChatSendOutcome.Notice("Twitch says that's too many requests. Wait a moment and try again.")
        } catch (e: Exception) {
            ChatSendOutcome.Notice("Couldn't reach Twitch. Check your connection and try again.")
        }
    }

    private suspend fun execute(command: ChatCommand, room: ChatCommandRoom, tokenUserId: String?): ChatSendOutcome {
        val lookups = Lookups(room, tokenUserId)
        return when (command) {
            is ChatCommand.Whisper -> {
                api.sendWhisper(lookups.me(), lookups.idOf(command.login), command.message)
                ChatSendOutcome.Notice("Whisper sent to ${command.login}.")
            }
            is ChatCommand.Block -> {
                api.blockUser(lookups.idOf(command.login))
                ChatSendOutcome.Notice("Blocked ${command.login}.")
            }
            is ChatCommand.Unblock -> {
                api.unblockUser(lookups.idOf(command.login))
                ChatSendOutcome.Notice("Unblocked ${command.login}.")
            }
            is ChatCommand.Ban -> {
                api.banUser(lookups.channel(), lookups.me(), lookups.idOf(command.login), null, command.reason)
                ChatSendOutcome.Notice("Banned ${command.login}.")
            }
            is ChatCommand.Timeout -> {
                api.banUser(lookups.channel(), lookups.me(), lookups.idOf(command.login), command.seconds, command.reason)
                ChatSendOutcome.Notice("Timed out ${command.login} for ${describeSeconds(command.seconds.toLong())}.")
            }
            is ChatCommand.Unban -> {
                api.unbanUser(lookups.channel(), lookups.me(), lookups.idOf(command.login))
                ChatSendOutcome.Notice("Unbanned ${command.login}.")
            }
            is ChatCommand.Untimeout -> {
                api.unbanUser(lookups.channel(), lookups.me(), lookups.idOf(command.login))
                ChatSendOutcome.Notice("Lifted ${command.login}'s timeout.")
            }
            // Twitch's CLEARCHAT already adds "Chat cleared by a moderator".
            is ChatCommand.Clear -> {
                api.deleteChatMessages(lookups.channel(), lookups.me())
                ChatSendOutcome.Done
            }
            is ChatCommand.Delete -> {
                api.deleteChatMessages(lookups.channel(), lookups.me(), command.messageId)
                ChatSendOutcome.Notice("Message deleted.")
            }
            is ChatCommand.Slow -> {
                val s = command.seconds
                settings(lookups, ChatSettingsUpdate(slowMode = s != null, slowModeWaitTime = s))
                ChatSendOutcome.Notice(if (s == null) "Slow mode is off." else "Slow mode is on (${describeSeconds(s.toLong())}).")
            }
            is ChatCommand.FollowersOnly -> {
                val m = command.minutes
                settings(lookups, ChatSettingsUpdate(followerMode = m != null, followerModeDuration = m))
                ChatSendOutcome.Notice(
                    when {
                        m == null -> "Followers-only chat is off."
                        m == 0 -> "Followers-only chat is on."
                        else -> "Followers-only chat is on (${describeSeconds(m * 60L)} of following)."
                    },
                )
            }
            is ChatCommand.SubscribersOnly -> {
                settings(lookups, ChatSettingsUpdate(subscriberMode = command.on))
                ChatSendOutcome.Notice(if (command.on) "Subscriber-only chat is on." else "Subscriber-only chat is off.")
            }
            is ChatCommand.EmoteOnly -> {
                settings(lookups, ChatSettingsUpdate(emoteMode = command.on))
                ChatSendOutcome.Notice(if (command.on) "Emote-only chat is on." else "Emote-only chat is off.")
            }
            is ChatCommand.UniqueChat -> {
                settings(lookups, ChatSettingsUpdate(uniqueChatMode = command.on))
                ChatSendOutcome.Notice(if (command.on) "Unique-chat mode is on." else "Unique-chat mode is off.")
            }
            is ChatCommand.Color -> {
                api.updateChatColor(lookups.me(), command.color)
                ChatSendOutcome.Notice("Your name colour is now ${command.color.replace('_', ' ')}.")
            }
            // Twitch's USERNOTICE brings the announcement into chat like anyone else's.
            is ChatCommand.Announce -> {
                api.sendAnnouncement(lookups.channel(), lookups.me(), command.message, command.color)
                ChatSendOutcome.Done
            }
            is ChatCommand.Me, ChatCommand.Help, is ChatCommand.UserCard -> error("handled before execute")
        }
    }

    private suspend fun settings(lookups: Lookups, update: ChatSettingsUpdate) =
        api.updateChatSettings(lookups.channel(), lookups.me(), update)

    /** Login-to-id lookups for one command, each asked at most once. */
    private inner class Lookups(private val room: ChatCommandRoom, private val tokenUserId: String?) {
        suspend fun me(): String =
            room.selfUserId?.ifBlank { null } ?: tokenUserId?.ifBlank { null }
                ?: api.getUsers().firstOrNull()?.id
                ?: throw LookupFailed("Couldn't tell which Twitch account you're signed in as. Try again in a moment.")

        suspend fun channel(): String =
            room.broadcasterId?.ifBlank { null } ?: idOf(room.channelLogin)

        suspend fun idOf(login: String): String =
            api.getUsers(logins = listOf(login)).firstOrNull()?.id
                ?: throw LookupFailed("There's no Twitch user named $login.")
    }

    private class LookupFailed(val text: String) : Exception(text)
}

/**
 * A chat line only the viewer sees: a command's result or Twitch's refusal. Drawn
 * like the other system rows (centered, muted, no name). Give it an [id] no other
 * row uses, such as "cmd-" plus a counter: Twitch ids are UUIDs, the self echo uses
 * "self-" and [ChatTimeline]'s rows "sys-".
 */
fun localNoticeRow(id: String, channel: String, text: String, timestamp: Long): ChatMessage = ChatMessage(
    id = id,
    channel = channel,
    username = "",
    displayName = "",
    color = "",
    message = text,
    parsedParts = listOf(MessagePart.Text(text)),
    badges = emptyList(),
    timestamp = timestamp,
    isSubscriber = false,
    isModerator = false,
    isBroadcaster = false,
    isSystem = true,
)

/** Which scope a command needs, and how to say what it lets PureTV do. */
internal data class CommandRequirement(val scope: String, val lets: String)

internal fun requirementFor(command: ChatCommand): CommandRequirement? = when (command) {
    is ChatCommand.Whisper -> CommandRequirement("user:manage:whispers", "send whispers")
    is ChatCommand.Block, is ChatCommand.Unblock -> CommandRequirement("user:manage:blocked_users", "block and unblock people")
    is ChatCommand.Ban, is ChatCommand.Unban, is ChatCommand.Timeout, is ChatCommand.Untimeout ->
        CommandRequirement("moderator:manage:banned_users", "ban and time out people")
    is ChatCommand.Clear, is ChatCommand.Delete -> CommandRequirement("moderator:manage:chat_messages", "delete chat messages")
    is ChatCommand.Slow, is ChatCommand.FollowersOnly, is ChatCommand.SubscribersOnly,
    is ChatCommand.EmoteOnly, is ChatCommand.UniqueChat ->
        CommandRequirement("moderator:manage:chat_settings", "change chat modes")
    is ChatCommand.Color -> CommandRequirement("user:manage:chat_color", "change your name colour")
    is ChatCommand.Announce -> CommandRequirement("moderator:manage:announcements", "post announcements")
    is ChatCommand.Me, ChatCommand.Help, is ChatCommand.UserCard -> null
}

internal fun missingScopeText(need: CommandRequirement): String =
    "Sign out and back in to let PureTV ${need.lets}."

/**
 * Twitch's refusal, worded for the viewer. A missing scope asks for a fresh
 * sign-in; anything else shows Twitch's own message when it sent one, which is
 * usually specific ("The user specified in the user_id field is already banned.",
 * or that the sender has no verified phone number for a whisper).
 */
internal fun failureText(e: HelixApiException, need: CommandRequirement): String {
    if (e.isMissingScope) return missingScopeText(need)
    val twitch = e.twitchMessage?.let { sentence(it) }
    return when {
        twitch != null -> "Twitch said: $twitch"
        e.statusCode == 401 -> "Twitch didn't accept your sign-in for that. Sign out and back in, then try again."
        e.statusCode == 403 -> "Twitch didn't allow that. Moderator commands only work in channels you moderate."
        e.statusCode == 404 -> "Twitch couldn't find that."
        e.statusCode >= 500 -> "Twitch is having trouble right now. Try again in a moment."
        else -> "Twitch couldn't do that (error ${e.statusCode})."
    }
}

/** Capitalized and ending in a full stop. */
private fun sentence(text: String): String {
    val t = text.trim().replaceFirstChar { it.uppercaseChar() }
    return if (t.endsWith('.') || t.endsWith('!') || t.endsWith('?')) t else "$t."
}

/** 600 -> "10 minutes", 90 -> "90 seconds", 86400 -> "1 day". */
internal fun describeSeconds(seconds: Long): String {
    fun plural(n: Long, unit: String) = if (n == 1L) "1 $unit" else "$n ${unit}s"
    return when {
        seconds >= 604_800 && seconds % 604_800 == 0L -> plural(seconds / 604_800, "week")
        seconds >= 86_400 && seconds % 86_400 == 0L -> plural(seconds / 86_400, "day")
        seconds >= 3_600 && seconds % 3_600 == 0L -> plural(seconds / 3_600, "hour")
        seconds >= 60 && seconds % 60 == 0L -> plural(seconds / 60, "minute")
        else -> plural(seconds, "second")
    }
}
