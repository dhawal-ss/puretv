package com.puretv.twitch.core.chat

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import com.puretv.twitch.core.model.ChatEvent
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart

/** How many chat rows every app keeps on screen. Older rows scroll away for good. */
const val MAX_CHAT_ROWS = 200

/**
 * The room's chat modes as the viewer last heard them. Twitch sends all of them
 * on join and then only the one that changed, so updates are merged in.
 */
data class ChatRoomModes(
    val slowSeconds: Int = 0,
    val emoteOnly: Boolean = false,
    /** -1 off, 0 any follower, N minutes of following. */
    val followersOnlyMinutes: Int = -1,
    val subsOnly: Boolean = false,
) {
    /** These modes with [update] applied; a null field in [update] keeps what we had. */
    fun merge(update: ChatEvent.RoomState): ChatRoomModes = ChatRoomModes(
        slowSeconds = update.slowModeSeconds ?: slowSeconds,
        emoteOnly = update.emoteOnly ?: emoteOnly,
        followersOnlyMinutes = update.followersOnlyMinutes ?: followersOnlyMinutes,
        subsOnly = update.subsOnly ?: subsOnly,
    )
}

/**
 * Short, plain labels for the modes that are on ("Slow mode: 30s", "Emote-only
 * chat"), in a fixed order, for the chip row every app shows near chat. Empty
 * when the room is open, so the row can simply hide.
 */
fun ChatRoomModes.labels(): List<String> = buildList {
    if (slowSeconds > 0) {
        val wait = if (slowSeconds >= 60 && slowSeconds % 60 == 0) {
            tr(Str.UnitMinutesShort, "n" to slowSeconds / 60)
        } else {
            tr(Str.UnitSecondsShort, "n" to slowSeconds)
        }
        add(tr(Str.ChatModeSlow, "wait" to wait))
    }
    if (emoteOnly) add(tr(Str.ChatModeEmoteOnly))
    when {
        followersOnlyMinutes == 0 -> add(tr(Str.ChatModeFollowers))
        followersOnlyMinutes > 0 -> add(tr(Str.ChatModeFollowersFor, "duration" to followDuration(followersOnlyMinutes)))
    }
    if (subsOnly) add(tr(Str.ChatModeSubs))
}

/** 10 -> "10 min", 60 -> "1 hour", 10080 -> "7 days"; anything uneven stays in minutes. */
private fun followDuration(minutes: Int): String = when {
    minutes % 1_440 == 0 -> trn(Str.DurationDays, minutes / 1_440)
    minutes % 60 == 0 -> trn(Str.DurationHours, minutes / 60)
    else -> tr(Str.UnitMinutesShort, "n" to minutes)
}

/** What a chat panel shows: the rows, the rows that ping the viewer, and the room's modes. */
data class ChatTimelineState(
    val messages: List<ChatMessage> = emptyList(),
    /** Rows that @-mention the viewer, kept apart so they outlive the main buffer's churn. */
    val mentions: List<ChatMessage> = emptyList(),
    val modes: ChatRoomModes = ChatRoomModes(),
)

/** One step of a chat batch, already built (ids, emotes, mention flag) by [ChatTimeline.changesFor]. */
sealed class ChatChange {
    data class Add(val message: ChatMessage) : ChatChange()
    data class DeleteUser(val login: String) : ChatChange()
    data class DeleteMessage(val id: String) : ChatChange()
    /** The viewer blocked [login]: their rows go away entirely, not just tombstoned. */
    data class RemoveUser(val login: String) : ChatChange()
    data class Modes(val update: ChatEvent.RoomState) : ChatChange()
    /** The room's recent history, already moderated and marked [ChatMessage.isHistory], oldest first. */
    data class History(val rows: List<ChatMessage>) : ChatChange()
}

/**
 * The one set of chat rules every app follows (Windows, phone and TV used to keep
 * three hand-written copies that drifted apart): which events become rows, how
 * moderation tombstones them, which rows ping the viewer, and how room modes merge.
 *
 * It works in two halves because view models apply a batch inside
 * `MutableStateFlow.update {}`, whose lambda can run more than once:
 * - [changesFor] does everything with a side effect (system row ids, the clock,
 *   reading the viewer's login, emote decoration, handing over [ChatEvent.SelfState]).
 *   Call it once per batch, outside the update.
 * - [ChatTimelineState.applying] is pure. Run it inside the update; a retry gives
 *   the same answer, and it always starts from the latest rows, so a self echo or
 *   an emote re-map written elsewhere is never lost.
 *
 * Not thread-safe: call [changesFor] from the single chat collector.
 */
class ChatTimeline(
    private val channel: String,
    private val selfLogin: () -> String?,
    private val clock: () -> Long,
    /** True for a chatter the viewer blocked: their lines (history included) never become rows. */
    private val isBlocked: (login: String) -> Boolean = { false },
) {
    private var systemCounter = 0

    /**
     * Turns one batch of events into the changes to apply, in order. [decorate]
     * runs on every incoming viewer row (for example to resolve third-party
     * emotes); [onSelfState] receives the viewer's own name, colour and badges,
     * which never become a row.
     */
    fun changesFor(
        events: List<ChatEvent>,
        onSelfState: (ChatEvent.SelfState) -> Unit = {},
        decorate: (ChatMessage) -> ChatMessage = { it },
    ): List<ChatChange> = changesFor(events, onSelfState, decorate, history = false)

    private fun changesFor(
        events: List<ChatEvent>,
        onSelfState: (ChatEvent.SelfState) -> Unit,
        decorate: (ChatMessage) -> ChatMessage,
        history: Boolean,
    ): List<ChatChange> {
        val out = ArrayList<ChatChange>(events.size)
        fun incoming(message: ChatMessage): ChatMessage =
            incoming(message, decorate).let { if (history) it.copy(isHistory = true) else it }
        fun systemRow(text: String): ChatMessage = systemRow(text, history)
        for (event in events) {
            when (event) {
                is ChatEvent.Message -> if (!isBlocked(event.message.username)) out += ChatChange.Add(incoming(event.message))
                is ChatEvent.SelfState -> onSelfState(event)
                // A moderator timed out or banned someone (target set): that user's rows
                // are tombstoned rather than removed, so "<message deleted>" keeps the
                // conversation around them readable, as Chatterino does. A full /clear
                // (no target) only appends a "Chat cleared by a moderator" row; the
                // existing rows stay as they are.
                is ChatEvent.ClearChat -> out += event.targetUser
                    ?.let { ChatChange.DeleteUser(it) }
                    ?: ChatChange.Add(systemRow(tr(Str.ChatClearedByMod)))
                is ChatEvent.ClearMessage -> out += ChatChange.DeleteMessage(event.targetMessageId)
                // Subs, resubs, raids, gifts: Twitch writes the line for us. Announcements
                // and resubs also carry the viewer's own words in `raw`; show those under
                // it, as Twitch does. Newer notice types with no system text still show
                // their message rather than nothing.
                is ChatEvent.UserNotice -> {
                    val milestone = event.milestone
                    val text = event.systemMessage.ifBlank { null }
                    if (text != null && milestone != null) {
                        // A shared watch streak is a banner of its own, with the channel points it
                        // earned; a blocked chatter's is left out like the rest of their lines.
                        if (!isBlocked(milestone.login)) {
                            val reward = milestone.rewardPoints?.takeIf { it > 0 }
                                ?.let { " " + tr(Str.MilestoneReward, "points" to it.toString()) }.orEmpty()
                            out += ChatChange.Add(systemRow(text + reward).copy(isMilestone = true))
                        }
                    } else if (text != null) {
                        out += ChatChange.Add(systemRow(text))
                    }
                    event.raw?.takeIf { it.message.isNotBlank() && !isBlocked(it.username) }?.let { out += ChatChange.Add(incoming(it)) }
                }
                // Twitch telling the viewer why a send did not go through (or a room mode
                // they ran into): show it instead of the message just vanishing.
                is ChatEvent.Notice -> out += ChatChange.Add(systemRow(event.text))
                is ChatEvent.RoomState -> out += ChatChange.Modes(event)
                is ChatEvent.ConnectionState -> {}
                // Built here, by the one collector, so its rows share this timeline's
                // id counter and emote decoration with live rows.
                is ChatEvent.History -> if (!history) historyRows(event.events, decorate)
                    .takeIf { it.isNotEmpty() }
                    ?.let { out += ChatChange.History(it) }
            }
        }
        return out
    }

    /**
     * [events] from before the viewer joined as finished rows: moderation inside
     * them already applied (a timeout tombstones that user's earlier lines), each
     * marked [ChatMessage.isHistory], one row per message id.
     */
    private fun historyRows(events: List<ChatEvent>, decorate: (ChatMessage) -> ChatMessage): List<ChatMessage> {
        val changes = changesFor(events, onSelfState = {}, decorate = decorate, history = true)
        return ChatTimelineState().applying(changes).messages.distinctBy { it.id }
    }

    /** Mentions are viewer-relative, so they are worked out here where the login is known. */
    private fun incoming(message: ChatMessage, decorate: (ChatMessage) -> ChatMessage): ChatMessage =
        decorate(message).copy(mentionsSelf = ChatModeration.mentionsSelf(message.message, selfLogin()))

    /** A non-user row (sub and raid notices, "chat cleared"): no name, no badges. */
    private fun systemRow(text: String, history: Boolean): ChatMessage = ChatMessage(
        // "sys-" never collides with Twitch's UUID ids or the "self-" echo ids (list keys).
        id = "sys-" + (systemCounter++).toString(),
        isHistory = history,
        channel = channel,
        username = "",
        displayName = "",
        color = "",
        message = text,
        parsedParts = listOf(MessagePart.Text(text)),
        badges = emptyList(),
        timestamp = clock(),
        isSubscriber = false,
        isModerator = false,
        isBroadcaster = false,
        isSystem = true,
    )
}

/**
 * This state with a batch of [changes] applied in arrival order, so a deletion in
 * the same batch as the message it targets still finds it. The rows are copied
 * once and capped once per batch (not per message), and a list nothing touched
 * stays the same instance, so the UI does not recompose rows for a mode change or
 * a deletion that matched nothing. Pure: safe inside `MutableStateFlow.update {}`.
 */
fun ChatTimelineState.applying(changes: List<ChatChange>, max: Int = MAX_CHAT_ROWS): ChatTimelineState {
    if (changes.isEmpty()) return this
    val rows = ArrayList<ChatMessage>(messages.size + changes.size).apply { addAll(messages) }
    var rowsChanged = false
    // Mentions are rare, so their working copy is only made when something touches them.
    var pings: ArrayList<ChatMessage>? = null
    fun pings(): ArrayList<ChatMessage> = pings ?: ArrayList(mentions).also { pings = it }
    var newModes = modes

    for (change in changes) {
        when (change) {
            is ChatChange.Add -> {
                // History can land before a live line it already contains. Every list
                // keys rows by id, so a second copy would crash it. History rows sit at
                // the top, so only that leading run is searched, and only while it exists.
                if (!rows.historyHas(change.message.id)) {
                    rows.add(change.message)
                    rowsChanged = true
                    if (change.message.mentionsSelf) pings().add(change.message)
                }
            }
            is ChatChange.DeleteUser -> {
                if (ChatModeration.markUserDeletedInPlace(rows, change.login)) rowsChanged = true
                if (mentions.isNotEmpty() || pings != null) ChatModeration.markUserDeletedInPlace(pings(), change.login)
            }
            is ChatChange.RemoveUser -> {
                if (rows.removeAll { !it.isSystem && it.username.equals(change.login, ignoreCase = true) }) rowsChanged = true
                if (mentions.isNotEmpty() || pings != null) pings().removeAll { it.username.equals(change.login, ignoreCase = true) }
            }
            is ChatChange.DeleteMessage -> {
                if (ChatModeration.markMessageDeletedInPlace(rows, change.id)) rowsChanged = true
                if (mentions.isNotEmpty() || pings != null) ChatModeration.markMessageDeletedInPlace(pings(), change.id)
            }
            is ChatChange.Modes -> newModes = newModes.merge(change.update)
            // History goes above everything already shown, minus any line that arrived
            // live first. It never pings: those mentions are old news.
            is ChatChange.History -> {
                val shown = rows.mapTo(HashSet(rows.size)) { it.id }
                val older = change.rows.filter { it.id !in shown }
                if (older.isNotEmpty()) {
                    rows.addAll(0, older)
                    rowsChanged = true
                }
            }
        }
    }

    val newRows = if (rowsChanged) rows.capped(max) else messages
    val newMentions = pings?.takeIf { it != mentions }?.capped(max) ?: mentions
    if (newRows === messages && newMentions === mentions && newModes == modes) return this
    return ChatTimelineState(messages = newRows, mentions = newMentions, modes = newModes)
}

/** Drops the oldest rows past [max], in place (no second copy). */
private fun ArrayList<ChatMessage>.capped(max: Int): ArrayList<ChatMessage> {
    if (size > max) subList(0, size - max).clear()
    return this
}

private fun List<ChatMessage>.historyHas(id: String): Boolean {
    for (row in this) {
        if (!row.isHistory) return false
        if (row.id == id) return true
    }
    return false
}
