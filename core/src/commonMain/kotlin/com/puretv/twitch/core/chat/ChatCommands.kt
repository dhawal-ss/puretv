package com.puretv.twitch.core.chat

/*
 * Slash commands typed into the chat composer.
 *
 * Twitch retired almost every IRC chat command in February 2023: "/block bob" sent
 * as a PRIVMSG now does nothing at all. Each one is a Helix call instead, so the
 * composer's text is parsed here first ([parseChatInput], pure and tested) and
 * [ChatCommandHandler] makes the call and words the result.
 */

/** A slash command the composer understands, with its arguments checked. */
sealed class ChatCommand {
    data class Me(val text: String) : ChatCommand()
    data class Whisper(val login: String, val message: String) : ChatCommand()
    data class Block(val login: String) : ChatCommand()
    data class Unblock(val login: String) : ChatCommand()
    data class Ban(val login: String, val reason: String?) : ChatCommand()
    data class Unban(val login: String) : ChatCommand()
    data class Timeout(val login: String, val seconds: Int, val reason: String?) : ChatCommand()
    data class Untimeout(val login: String) : ChatCommand()
    data object Clear : ChatCommand()
    data class Delete(val messageId: String) : ChatCommand()
    /** Slow mode at [seconds], or off when null. */
    data class Slow(val seconds: Int?) : ChatCommand()
    /** Followers-only after [minutes] of following (0 for any follower), or off when null. */
    data class FollowersOnly(val minutes: Int?) : ChatCommand()
    data class SubscribersOnly(val on: Boolean) : ChatCommand()
    data class EmoteOnly(val on: Boolean) : ChatCommand()
    data class UniqueChat(val on: Boolean) : ChatCommand()
    /** [color] is already in the form Helix takes: a named color or `#RRGGBB`. */
    data class Color(val color: String) : ChatCommand()
    /** [color] is blue, green, orange, purple, or null for the channel's own accent. */
    data class Announce(val message: String, val color: String?) : ChatCommand()
    data class UserCard(val login: String) : ChatCommand()
    data object Help : ChatCommand()
}

/** What the composer's text turned out to be. */
sealed class ParsedChatInput {
    /** Ordinary chat: send [text] as typed. */
    data class Message(val text: String) : ParsedChatInput()
    data class Command(val command: ChatCommand) : ParsedChatInput()
    /** A command PureTV does not know, or one typed wrong. [text] says why, for a local chat line. */
    data class Invalid(val text: String) : ParsedChatInput()
}

/**
 * Reads the composer's [input]. Anything not starting with `/` is chat. A known
 * command with bad arguments, or an unknown command, comes back [ParsedChatInput.Invalid]
 * so it is never sent to the room as a message (Twitch would show "/ban bob" to
 * everyone, or nothing at all). A lone "/" or "/ " followed by text is chat too.
 */
fun parseChatInput(input: String): ParsedChatInput {
    val text = input.trim()
    if (!text.startsWith("/") || text.length < 2 || text[1].isWhitespace()) return ParsedChatInput.Message(input)
    val name = text.drop(1).substringBefore(' ').lowercase()
    val rest = text.drop(1).substringAfter(' ', "").trim()
    val args = rest.split(WHITESPACE).filter { it.isNotEmpty() }

    fun usage(form: String) = ParsedChatInput.Invalid("Usage: $form")
    fun cmd(c: ChatCommand) = ParsedChatInput.Command(c)

    /** The first argument as a login, then the text after it. */
    fun withLogin(form: String, build: (login: String, tail: String) -> ParsedChatInput): ParsedChatInput {
        val raw = args.firstOrNull() ?: return usage(form)
        val login = normalizeLogin(raw) ?: return ParsedChatInput.Invalid("\"$raw\" isn't a Twitch username.")
        return build(login, rest.substringAfter(raw, "").trim())
    }

    return when (name) {
        "me" -> if (rest.isEmpty()) usage("/me <message>") else cmd(ChatCommand.Me(rest))
        "w", "whisper" -> withLogin("/$name <username> <message>") { login, tail ->
            if (tail.isEmpty()) usage("/$name <username> <message>") else cmd(ChatCommand.Whisper(login, tail))
        }
        "block" -> withLogin("/block <username>") { login, _ -> cmd(ChatCommand.Block(login)) }
        "unblock" -> withLogin("/unblock <username>") { login, _ -> cmd(ChatCommand.Unblock(login)) }
        "ban" -> withLogin("/ban <username> [reason]") { login, tail -> cmd(ChatCommand.Ban(login, tail.ifEmpty { null })) }
        "unban" -> withLogin("/unban <username>") { login, _ -> cmd(ChatCommand.Unban(login)) }
        "timeout" -> withLogin("/timeout <username> [duration] [reason]") { login, tail ->
            // "/timeout bob spam" is a 10 minute timeout for "spam": a reason may
            // follow the name directly, as on twitch.tv.
            val first = tail.substringBefore(' ')
            val seconds = if (first.isEmpty()) null else parseDurationSeconds(first, bareUnitSeconds = 1)
            val reason = (if (seconds != null) tail.substringAfter(' ', "") else tail).trim().ifEmpty { null }
            val duration = seconds ?: DEFAULT_TIMEOUT_SECONDS
            if (duration !in 1..MAX_TIMEOUT_SECONDS) {
                ParsedChatInput.Invalid("A timeout can last from 1 second to 2 weeks.")
            } else {
                cmd(ChatCommand.Timeout(login, duration.toInt(), reason))
            }
        }
        "untimeout" -> withLogin("/untimeout <username>") { login, _ -> cmd(ChatCommand.Untimeout(login)) }
        "clear" -> cmd(ChatCommand.Clear)
        "delete" -> args.firstOrNull()?.let { cmd(ChatCommand.Delete(it)) } ?: usage("/delete <message id>")
        "slow" -> {
            val seconds = if (args.isEmpty()) DEFAULT_SLOW_SECONDS else parseDurationSeconds(args[0], bareUnitSeconds = 1)
            when {
                seconds == null -> usage("/slow [seconds]")
                seconds !in MIN_SLOW_SECONDS..MAX_SLOW_SECONDS -> ParsedChatInput.Invalid("Slow mode can be 3 to 120 seconds.")
                else -> cmd(ChatCommand.Slow(seconds.toInt()))
            }
        }
        "slowoff" -> cmd(ChatCommand.Slow(null))
        "followers" -> {
            val seconds = if (args.isEmpty()) 0L else parseDurationSeconds(args[0], bareUnitSeconds = 60)
            when {
                seconds == null -> usage("/followers [duration, e.g. 10m, 1h, 1d]")
                seconds / 60 > MAX_FOLLOWERS_MINUTES -> ParsedChatInput.Invalid("Followers-only chat can ask for up to 3 months of following.")
                else -> cmd(ChatCommand.FollowersOnly((seconds / 60).toInt()))
            }
        }
        "followersoff" -> cmd(ChatCommand.FollowersOnly(null))
        "subscribers" -> cmd(ChatCommand.SubscribersOnly(true))
        "subscribersoff" -> cmd(ChatCommand.SubscribersOnly(false))
        "emoteonly" -> cmd(ChatCommand.EmoteOnly(true))
        "emoteonlyoff" -> cmd(ChatCommand.EmoteOnly(false))
        "uniquechat", "r9kbeta" -> cmd(ChatCommand.UniqueChat(true))
        "uniquechatoff", "r9kbetaoff" -> cmd(ChatCommand.UniqueChat(false))
        "color" -> {
            val raw = rest
            if (raw.isEmpty()) {
                usage("/color <colour>, e.g. blue, coral, hot_pink (or #9146FF with Turbo or Prime)")
            } else {
                normalizeChatColor(raw)?.let { cmd(ChatCommand.Color(it)) }
                    ?: ParsedChatInput.Invalid(
                        "\"$raw\" isn't a colour Twitch knows. Try one of: " +
                            NAMED_CHAT_COLORS.joinToString(", ") + ", or #RRGGBB with Turbo or Prime.",
                    )
            }
        }
        "announce", "announceblue", "announcegreen", "announceorange", "announcepurple" -> {
            val color = name.removePrefix("announce").ifEmpty { null }
            if (rest.isEmpty()) usage("/$name <message>") else cmd(ChatCommand.Announce(rest, color))
        }
        "user", "usercard" -> withLogin("/$name <username>") { login, _ -> cmd(ChatCommand.UserCard(login)) }
        "help", "commands" -> cmd(ChatCommand.Help)
        else -> ParsedChatInput.Invalid("Unknown command /$name. Type /help to see the commands PureTV supports.")
    }
}

/** The local line `/help` shows. */
const val CHAT_COMMANDS_HELP: String =
    "Commands: /me <text>, /w <user> <message>, /block <user>, /unblock <user>, /user <user>, " +
        "/color <colour>. Moderators: /ban <user> [reason], /unban <user>, " +
        "/timeout <user> [duration] [reason], /untimeout <user>, /delete <message id>, /clear, " +
        "/slow [seconds], /slowoff, /followers [duration], /followersoff, /subscribers, /subscribersoff, " +
        "/emoteonly, /emoteonlyoff, /uniquechat, /uniquechatoff, /announce <message>."

/** "@Bob" -> "bob"; null when it cannot be a Twitch login (letters, digits and _, up to 25). */
internal fun normalizeLogin(raw: String): String? {
    val login = raw.removePrefix("@").trimEnd(',', ':').lowercase()
    return login.takeIf { LOGIN.matches(it) }
}

/**
 * A duration like "90", "30s", "10m", "1h30m", "2d", "1w" or "1mo" in seconds.
 * A bare number counts in [bareUnitSeconds] (seconds for /timeout, minutes for
 * /followers, as on twitch.tv). Null when [raw] is not a duration.
 */
internal fun parseDurationSeconds(raw: String, bareUnitSeconds: Long): Long? {
    val text = raw.lowercase()
    text.toLongOrNull()?.let { return if (it < 0) null else it * bareUnitSeconds }
    val parts = DURATION_PART.findAll(text).toList()
    if (parts.isEmpty() || parts.sumOf { it.value.length } != text.length) return null
    var total = 0L
    for (part in parts) {
        val amount = part.groupValues[1].toLongOrNull() ?: return null
        val unit = when (part.groupValues[2]) {
            "s", "sec", "secs", "second", "seconds" -> 1L
            "m", "min", "mins", "minute", "minutes" -> 60L
            "h", "hr", "hrs", "hour", "hours" -> 3_600L
            "d", "day", "days" -> 86_400L
            "w", "wk", "wks", "week", "weeks" -> 604_800L
            "mo", "month", "months" -> 2_592_000L
            else -> return null
        }
        total += amount * unit
        if (total > Int.MAX_VALUE) return null
    }
    return total
}

/** The chat colors any account may pick, as Helix names them. */
internal val NAMED_CHAT_COLORS = listOf(
    "blue", "blue_violet", "cadet_blue", "chocolate", "coral", "dodger_blue", "firebrick", "golden_rod",
    "green", "hot_pink", "orange_red", "red", "sea_green", "spring_green", "yellow_green",
)

/**
 * [raw] as Helix's `color`: one of [NAMED_CHAT_COLORS] however it is written
 * ("BlueViolet", "blue violet", "blue_violet"), or a 6-digit hex as `#RRGGBB`.
 * Null when it is neither.
 */
internal fun normalizeChatColor(raw: String): String? {
    val text = raw.trim()
    val hex = text.removePrefix("#")
    if (hex.length == 6 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return "#" + hex.uppercase()
    val key = text.lowercase().filter { it.isLetter() }
    return NAMED_CHAT_COLORS.firstOrNull { it.replace("_", "") == key }
}

private val WHITESPACE = Regex("\\s+")
private val LOGIN = Regex("^[a-z0-9_]{1,25}$")
private val DURATION_PART = Regex("(\\d+)([a-z]+)")

internal const val DEFAULT_TIMEOUT_SECONDS = 600L
internal const val MAX_TIMEOUT_SECONDS = 1_209_600L
internal const val DEFAULT_SLOW_SECONDS = 30L
internal const val MIN_SLOW_SECONDS = 3L
internal const val MAX_SLOW_SECONDS = 120L
internal const val MAX_FOLLOWERS_MINUTES = 129_600L
