package com.puretv.twitch.core.chat

import com.puretv.twitch.core.api.ChatSettingsUpdate
import com.puretv.twitch.core.api.HelixApiException
import com.puretv.twitch.core.api.RateLimitedException
import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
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
    /** [hideLogin]: a chatter the viewer just blocked, whose rows the app should now remove. */
    data class Notice(val text: String, val hideLogin: String? = null) : ChatSendOutcome()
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
class ChatCommandHandler(
    private val api: TwitchApiClient,
    /** Who `/block` hides from chat; each app gives it a store so the list outlives a restart. */
    val blocked: BlockedUsers = BlockedUsers(),
) {

    private var lastBlockedSyncMs = 0L

    /**
     * Reads the viewer's block list from Twitch (blocks made on twitch.tv count) when the sign-in
     * allows it, and makes it the list chat hides. Quiet: a sign-in from before the scope existed,
     * a signed-out viewer, or any failure leaves the local list as it was. At most once every
     * [BLOCKED_SYNC_GAP_MS]. Returns true when the list was replaced.
     */
    suspend fun syncBlockedFromTwitch(nowMs: Long): Boolean {
        if (!api.hasUserToken()) return false
        if (lastBlockedSyncMs != 0L && nowMs - lastBlockedSyncMs < BLOCKED_SYNC_GAP_MS) return false
        val token = api.tokenInfo() ?: return false
        if (!token.has(BLOCKED_READ_SCOPE) || token.userId.isBlank()) return false
        val remote = try {
            api.getBlockedLogins(token.userId)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }
        lastBlockedSyncMs = nowMs
        blocked.replaceWith(remote)
        return true
    }

    private companion object {
        const val BLOCKED_READ_SCOPE = "user:read:blocked_users"
        const val BLOCKED_SYNC_GAP_MS = 10 * 60_000L
    }

    suspend fun handle(input: String, room: ChatCommandRoom): ChatSendOutcome =
        when (val parsed = parseChatInput(input)) {
            is ParsedChatInput.Message -> ChatSendOutcome.SendMessage(parsed.text, parsed.text)
            is ParsedChatInput.Invalid -> ChatSendOutcome.Notice(parsed.text)
            is ParsedChatInput.Command -> run(parsed.command, room)
        }

    private suspend fun run(command: ChatCommand, room: ChatCommandRoom): ChatSendOutcome {
        when (command) {
            is ChatCommand.Me -> return ChatSendOutcome.SendMessage(actionChatBody(command.text), command.text)
            is ChatCommand.Help -> return ChatSendOutcome.Notice(chatCommandsHelp())
            is ChatCommand.UserCard -> return ChatSendOutcome.ShowUser(command.login)
            else -> {}
        }
        if (!api.hasUserToken()) return ChatSendOutcome.Notice(tr(Str.ChatCmdSignIn))
        val need = requirementFor(command) ?: return ChatSendOutcome.Notice(chatCommandsHelp())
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
            ChatSendOutcome.Notice(tr(Str.ChatCmdRateLimited))
        } catch (e: Exception) {
            ChatSendOutcome.Notice(tr(Str.ChatCmdUnreachable))
        }
    }

    private suspend fun execute(command: ChatCommand, room: ChatCommandRoom, tokenUserId: String?): ChatSendOutcome {
        val lookups = Lookups(room, tokenUserId)
        return when (command) {
            is ChatCommand.Whisper -> {
                api.sendWhisper(lookups.me(), lookups.idOf(command.login), command.message)
                ChatSendOutcome.Notice(tr(Str.ChatCmdWhisperSent, "user" to command.login))
            }
            is ChatCommand.Block -> {
                api.blockUser(lookups.idOf(command.login))
                blocked.add(command.login)
                ChatSendOutcome.Notice(tr(Str.ChatCmdBlocked, "user" to command.login), hideLogin = command.login)
            }
            is ChatCommand.Unblock -> {
                api.unblockUser(lookups.idOf(command.login))
                blocked.remove(command.login)
                ChatSendOutcome.Notice(tr(Str.ChatCmdUnblocked, "user" to command.login))
            }
            is ChatCommand.Ban -> {
                api.banUser(lookups.channel(), lookups.me(), lookups.idOf(command.login), null, command.reason)
                ChatSendOutcome.Notice(tr(Str.ChatCmdBanned, "user" to command.login))
            }
            is ChatCommand.Timeout -> {
                api.banUser(lookups.channel(), lookups.me(), lookups.idOf(command.login), command.seconds, command.reason)
                ChatSendOutcome.Notice(tr(Str.ChatCmdTimedOut, "user" to command.login, "duration" to describeSeconds(command.seconds.toLong())))
            }
            is ChatCommand.Unban -> {
                api.unbanUser(lookups.channel(), lookups.me(), lookups.idOf(command.login))
                ChatSendOutcome.Notice(tr(Str.ChatCmdUnbanned, "user" to command.login))
            }
            is ChatCommand.Untimeout -> {
                api.unbanUser(lookups.channel(), lookups.me(), lookups.idOf(command.login))
                ChatSendOutcome.Notice(tr(Str.ChatCmdUntimedOut, "user" to command.login))
            }
            // Twitch's CLEARCHAT already adds "Chat cleared by a moderator".
            is ChatCommand.Clear -> {
                api.deleteChatMessages(lookups.channel(), lookups.me())
                ChatSendOutcome.Done
            }
            is ChatCommand.Delete -> {
                api.deleteChatMessages(lookups.channel(), lookups.me(), command.messageId)
                ChatSendOutcome.Notice(tr(Str.ChatCmdMessageDeleted))
            }
            is ChatCommand.Slow -> {
                val s = command.seconds
                settings(lookups, ChatSettingsUpdate(slowMode = s != null, slowModeWaitTime = s))
                ChatSendOutcome.Notice(if (s == null) tr(Str.ChatCmdSlowOff) else tr(Str.ChatCmdSlowOn, "duration" to describeSeconds(s.toLong())))
            }
            is ChatCommand.FollowersOnly -> {
                val m = command.minutes
                settings(lookups, ChatSettingsUpdate(followerMode = m != null, followerModeDuration = m))
                ChatSendOutcome.Notice(
                    when {
                        m == null -> tr(Str.ChatCmdFollowersOff)
                        m == 0 -> tr(Str.ChatCmdFollowersOn)
                        else -> tr(Str.ChatCmdFollowersOnFor, "duration" to describeSeconds(m * 60L))
                    },
                )
            }
            is ChatCommand.SubscribersOnly -> {
                settings(lookups, ChatSettingsUpdate(subscriberMode = command.on))
                ChatSendOutcome.Notice(tr(if (command.on) Str.ChatCmdSubsOn else Str.ChatCmdSubsOff))
            }
            is ChatCommand.EmoteOnly -> {
                settings(lookups, ChatSettingsUpdate(emoteMode = command.on))
                ChatSendOutcome.Notice(tr(if (command.on) Str.ChatCmdEmoteOnlyOn else Str.ChatCmdEmoteOnlyOff))
            }
            is ChatCommand.UniqueChat -> {
                settings(lookups, ChatSettingsUpdate(uniqueChatMode = command.on))
                ChatSendOutcome.Notice(tr(if (command.on) Str.ChatCmdUniqueOn else Str.ChatCmdUniqueOff))
            }
            is ChatCommand.Color -> {
                api.updateChatColor(lookups.me(), command.color)
                ChatSendOutcome.Notice(tr(Str.ChatCmdColorSet, "color" to command.color.replace('_', ' ')))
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
                ?: throw LookupFailed(tr(Str.ChatCmdWhoAmIFailed))

        suspend fun channel(): String =
            room.broadcasterId?.ifBlank { null } ?: idOf(room.channelLogin)

        suspend fun idOf(login: String): String =
            api.getUsers(logins = listOf(login)).firstOrNull()?.id
                ?: throw LookupFailed(tr(Str.ChatCmdNoSuchUser, "user" to login))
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

/**
 * Which scope a command needs, and how to say what it lets PureTV do. [lets] is a
 * key rather than text so the notice is worded in the language shown when it fires.
 */
internal data class CommandRequirement(val scope: String, val lets: Str)

internal fun requirementFor(command: ChatCommand): CommandRequirement? = when (command) {
    is ChatCommand.Whisper -> CommandRequirement("user:manage:whispers", Str.ChatScopeWhispers)
    is ChatCommand.Block, is ChatCommand.Unblock -> CommandRequirement("user:manage:blocked_users", Str.ChatScopeBlock)
    is ChatCommand.Ban, is ChatCommand.Unban, is ChatCommand.Timeout, is ChatCommand.Untimeout ->
        CommandRequirement("moderator:manage:banned_users", Str.ChatScopeBan)
    is ChatCommand.Clear, is ChatCommand.Delete -> CommandRequirement("moderator:manage:chat_messages", Str.ChatScopeDelete)
    is ChatCommand.Slow, is ChatCommand.FollowersOnly, is ChatCommand.SubscribersOnly,
    is ChatCommand.EmoteOnly, is ChatCommand.UniqueChat ->
        CommandRequirement("moderator:manage:chat_settings", Str.ChatScopeModes)
    is ChatCommand.Color -> CommandRequirement("user:manage:chat_color", Str.ChatScopeColor)
    is ChatCommand.Announce -> CommandRequirement("moderator:manage:announcements", Str.ChatScopeAnnounce)
    is ChatCommand.Me, ChatCommand.Help, is ChatCommand.UserCard -> null
}

internal fun missingScopeText(need: CommandRequirement): String =
    tr(Str.ChatCmdMissingScope, "action" to tr(need.lets))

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
        // Twitch's own message stays as Twitch wrote it (English); only the frame is ours.
        twitch != null -> tr(Str.ChatCmdTwitchSaid, "message" to twitch)
        e.statusCode == 401 -> tr(Str.ChatCmdError401)
        e.statusCode == 403 -> tr(Str.ChatCmdError403)
        e.statusCode == 404 -> tr(Str.ChatCmdError404)
        e.statusCode >= 500 -> tr(Str.ChatCmdError5xx)
        else -> tr(Str.ChatCmdErrorOther, "code" to e.statusCode.toString())
    }
}

/** Capitalized and ending in a full stop. */
private fun sentence(text: String): String {
    val t = text.trim().replaceFirstChar { it.uppercaseChar() }
    return if (t.endsWith('.') || t.endsWith('!') || t.endsWith('?')) t else "$t."
}

/** 600 -> "10 minutes", 90 -> "90 seconds", 86400 -> "1 day". */
internal fun describeSeconds(seconds: Long): String = when {
    seconds >= 604_800 && seconds % 604_800 == 0L -> trn(Str.DurationWeeks, seconds / 604_800)
    seconds >= 86_400 && seconds % 86_400 == 0L -> trn(Str.DurationDays, seconds / 86_400)
    seconds >= 3_600 && seconds % 3_600 == 0L -> trn(Str.DurationHours, seconds / 3_600)
    seconds >= 60 && seconds % 60 == 0L -> trn(Str.DurationMinutes, seconds / 60)
    else -> trn(Str.DurationSeconds, seconds)
}
