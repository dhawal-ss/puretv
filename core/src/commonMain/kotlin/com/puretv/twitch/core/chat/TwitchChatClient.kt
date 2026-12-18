package com.puretv.twitch.core.chat

import com.puretv.twitch.core.api.TwitchConfig
import com.puretv.twitch.core.model.Badge
import com.puretv.twitch.core.model.ChatEvent
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.random.Random

/**
 * SECTION 05.1 — Twitch IRC-over-WebSocket chat client.
 *
 * Connection sequence (must be sent in order):
 *   CAP REQ :twitch.tv/tags twitch.tv/commands twitch.tv/membership
 *   PASS oauth:{accessToken}     (omitted for anonymous viewers)
 *   NICK {username}              (or "justinfan{random}" when anonymous)
 *   JOIN #{channel}
 *
 * Parses PRIVMSG / USERNOTICE / CLEARCHAT / CLEARMSG / ROOMSTATE / GLOBALUSERSTATE
 * and emits everything as a single [Flow] of [ChatEvent] for the UI layer.
 */
class TwitchChatClient(
    private val httpClient: HttpClient,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
) {
    private val _events = MutableSharedFlow<ChatEvent>(replay = 0, extraBufferCapacity = 256)
    val events: Flow<ChatEvent> = _events.asSharedFlow()

    private val outbox = Channel<String>(capacity = Channel.UNLIMITED)

    // Wakes a connection that is waiting out its reconnect backoff (see redialNow).
    private val redial = RedialSignal()

    /**
     * The device's network came back. A connection waiting out its reconnect
     * backoff dials now, starting the backoff over, rather than sleeping up to a
     * minute with the network already back. A connected socket is left alone.
     */
    fun redialNow() {
        redial.request()
    }
    private val rateLimiter = ChatRateLimiter()
    private var connectionJob: kotlinx.coroutines.Job? = null
    private var currentChannel: String? = null

    /**
     * [username] must be the Twitch login (lowercase) of the [token] owner —
     * Twitch IRC rejects PASS+NICK if they don't match. Resolve it via
     * `GET /users` (with the bearer token, no params) at login time and pass
     * it through here. When [token] is null, the value of [username] is
     * ignored and an anonymous `justinfanNNNN` identity is used instead.
     *
     * [credentials], when given, is asked for the token and login again before every
     * redial, so a connection that outlives a token refresh (about every 4 hours) logs
     * in with the new token instead of the one it started with. [token] and [username]
     * are used when it is null or fails.
     */
    suspend fun connect(
        channel: String,
        token: String?,
        username: String? = null,
        /** Also load the room's recent messages once (see [RecentMessages]) and emit them as [ChatEvent.History]. */
        loadHistory: Boolean = false,
        credentials: (suspend () -> Pair<String?, String?>)? = null,
    ) {
        val newChannel = channel.lowercase()
        // The name goes straight into the IRC JOIN line, after the user's PASS. A CR/LF
        // in it would start a second command sent as that user, so anything that is not
        // a Twitch login is refused before any state changes.
        if (!isJoinableChannel(newChannel)) return
        val channelChanged = currentChannel != null && currentChannel != newChannel
        currentChannel = newChannel
        connectionJob?.cancel()
        // On a channel switch, drop any messages still queued for the previous
        // channel so a reconnect doesn't deliver them to the new one (audit F3).
        if (channelChanged) { while (outbox.tryReceive().isSuccess) { /* drain */ } }
        connectionJob = scope.launch {
            // A child of the connection, so a channel switch or disconnect cancels it
            // and one room's history can never land in the next. Once per join, not
            // per redial: by then its rows are already on screen.
            if (loadHistory) {
                launch {
                    val history = RecentMessages.load(httpClient, newChannel)
                    if (history.isNotEmpty()) _events.emit(ChatEvent.History(newChannel, history))
                }
            }
            var backoffMs = INITIAL_BACKOFF_MS
            // The token Twitch last refused, so it is not offered again (see ChatLogin).
            var rejectedToken: String? = null
            // Reconnect loop (audit P0-6): Twitch routinely drops idle/long-lived
            // connections and issues RECONNECT. Without this, a dropped socket
            // silently ended chat for the rest of the channel session.
            while (isActive) {
                val (latestToken, latestUser) = credentials?.let { ask -> runCatching { ask() }.getOrNull() } ?: (token to username)
                val login = ChatLogin.choose(latestToken, latestUser, rejectedToken)
                // A redial asked for during the last backoff is answered by this dial.
                redial.beforeDial()
                var welcomed = false
                var loginRejected = false
                try {
                    httpClient.webSocket(TwitchConfig.IRC_ENDPOINT) {
                        _events.emit(ChatEvent.ConnectionState(connected = true))

                        send(Frame.Text("CAP REQ :twitch.tv/tags twitch.tv/commands twitch.tv/membership"))
                        if (login != null) {
                            send(Frame.Text("PASS oauth:${login.first}"))
                            send(Frame.Text("NICK ${login.second.lowercase()}"))
                        } else {
                            // Anonymous read-only — works even when token is present
                            // but username hasn't been resolved yet.
                            send(Frame.Text("NICK justinfan${Random.nextInt(10_000, 99_999)}"))
                        }
                        send(Frame.Text("JOIN #$newChannel"))

                        // Outbound pump — respects the local token bucket (Gotcha #7).
                        val sender = launch {
                            for (raw in outbox) {
                                rateLimiter.acquire()
                                send(Frame.Text(raw))
                            }
                        }
                        // Our own PING, so a healthy socket always has something to read:
                        // after sleep/resume or a network change a dead socket is noticed
                        // within READ_IDLE_MS instead of Twitch's ~5 minute PING.
                        val pinger = launch {
                            while (isActive) {
                                delay(CLIENT_PING_MS)
                                send(Frame.Text("PING :tmi.twitch.tv"))
                                // Reading anonymously because Twitch refused the token: once a
                                // newer one is on file (the background refresh), redial so chat
                                // is signed in again instead of staying read-only for hours.
                                if (login == null && rejectedToken != null && credentials != null) {
                                    val (t, u) = runCatching { credentials() }.getOrNull() ?: continue
                                    if (ChatLogin.choose(t, u, rejectedToken) != null) {
                                        close()
                                        break
                                    }
                                }
                            }
                        }

                        try {
                            while (isActive) {
                                // Idle-timeout the read: Twitch PINGs ~every 5min, so no
                                // frame for READ_IDLE_MS means a half-open socket (Wi-Fi
                                // handoff, sleep/resume) — break to reconnect (audit F4).
                                val frame = withTimeoutOrNull(READ_IDLE_MS) {
                                    incoming.receiveCatching().getOrNull()
                                } ?: break
                                if (frame is Frame.Text) {
                                    val text = frame.readText()
                                    if (ChatLogin.isWelcome(text)) {
                                        welcomed = true
                                        redial.onWelcome()
                                    }
                                    if (ChatLogin.isRejected(text)) {
                                        loginRejected = true
                                        break
                                    }
                                    val reconnectRequested = handleRawIrcChunk(text) { send(Frame.Text(it)) }
                                    if (reconnectRequested) break
                                }
                            }
                        } finally {
                            sender.cancel()
                            pinger.cancel()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e // disconnect()/scope cancellation — do NOT reconnect
                } catch (e: Exception) {
                    _events.emit(ChatEvent.ConnectionState(connected = false, reason = e.message))
                } finally {
                    redial.onClosed(welcomed)
                }
                if (!isActive) break
                if (loginRejected) {
                    // An expired or revoked token: the next dial takes a newer one if
                    // there is one by then, and reads anonymously otherwise.
                    rejectedToken = login?.first
                    _events.emit(ChatEvent.ConnectionState(connected = false, reason = "login rejected"))
                }
                // Only a connection Twitch accepted resets the backoff. Resetting when the
                // socket opened made a refused login redial about once a second, forever.
                if (welcomed) backoffMs = INITIAL_BACKOFF_MS
                // Socket dropped (clean close, RECONNECT, idle, or error) — back off and redial.
                _events.emit(ChatEvent.ConnectionState(connected = false, reason = "reconnecting"))
                val woken = redial.await(backoffMs + Random.nextLong(0, BACKOFF_JITTER_MS))
                backoffMs = if (woken) INITIAL_BACKOFF_MS else (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
        }
    }

    /**
     * Non-suspending on purpose: ViewModels typically call this from
     * `onCleared()` (which is not a coroutine context), and any pattern that
     * wraps the call in `scope.launch { ... }` races scope cancellation —
     * the launched coroutine can be cancelled before its body runs, leaking
     * the WebSocket.
     *
     * The body is cheap: cancel the connection job (returns immediately;
     * Ktor's WebSocket honors structured cancellation), clear state, and
     * tryEmit one disconnect event. tryEmit can only fail when the flow's
     * 256-slot buffer is saturated, which we don't worry about at shutdown.
     */
    fun disconnect() {
        connectionJob?.cancel()
        connectionJob = null
        currentChannel = null
        // Drain any still-queued outbound messages (audit M2). Each queued line
        // has its target channel baked in by buildPrivmsgLine (`PRIVMSG #chanA`),
        // so leaving them queued is unsafe on two counts:
        //   1) Cross-channel leak: disconnect() clears currentChannel, so the
        //      connect()-time channel-switch drain (gated on currentChannel !=
        //      null) won't fire — a later connect(chanB) would flush chanA's
        //      lines into chanB.
        //   2) Unbounded growth: outbox is UNLIMITED and never closed, so the
        //      ClosedSendChannelException "drop when disconnected" path in
        //      sendMessage never triggers and offline sends accumulate forever.
        // Dropping them here matches the documented "drop when disconnected" intent.
        while (outbox.tryReceive().isSuccess) { /* drop queued lines */ }
        _events.tryEmit(ChatEvent.ConnectionState(connected = false, reason = "user disconnected"))
    }

    /** Queues a message; actual send is throttled by [ChatRateLimiter] (20 msgs / 30s). */
    suspend fun sendMessage(channel: String, message: String, replyParentMsgId: String? = null) {
        try {
            outbox.send(buildPrivmsgLine(channel, message, replyParentMsgId))
        } catch (e: ClosedSendChannelException) {
            // not connected — drop silently, UI should reflect connection state
        }
    }

    /**
     * IRC frames can arrive batched with `\r\n` separators — split, then
     * dispatch each line through [TwitchIrcParser]. Returns true if Twitch sent
     * a server-initiated `RECONNECT` (the caller should cycle the connection).
     */
    private suspend fun handleRawIrcChunk(chunk: String, rawSend: suspend (String) -> Unit): Boolean {
        var reconnectRequested = false
        chunk.split("\r\n").filter { it.isNotBlank() }.forEach { line ->
            when {
                line.startsWith("PING") -> rawSend(line.replaceFirst("PING", "PONG"))
                // Twitch tells us it's about to drop this socket — cycle proactively
                // instead of waiting for the read to fail (audit P0-6).
                line.startsWith("RECONNECT") -> reconnectRequested = true
                else -> TwitchIrcParser.parse(line, currentChannel.orEmpty())?.let { _events.emit(it) }
            }
        }
        return reconnectRequested
    }

    private companion object {
        const val INITIAL_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 30_000L
        const val BACKOFF_JITTER_MS = 500L
        // We PING every CLIENT_PING_MS and Twitch answers at once, so a healthy socket is
        // never this quiet; a dead one is redialled within this time.
        const val CLIENT_PING_MS = 60_000L
        const val READ_IDLE_MS = 90_000L
    }
}

/**
 * The "network is back, dial now" request for [TwitchChatClient.redialNow].
 * Only a connection waiting out its backoff should act on it: a request that
 * arrived while Twitch had the connection accepted used to wait in the channel
 * and make the next drop, however much later, skip its backoff.
 */
internal class RedialSignal {
    private val wake = Channel<Unit>(Channel.CONFLATED)

    // Written on the connection's coroutine, read from whatever thread reports the network.
    @Volatile
    private var connected = false

    fun request() {
        if (!connected) wake.trySend(Unit)
    }

    /** A new dial answers any request made during the backoff before it. */
    fun beforeDial() {
        wake.tryReceive()
    }

    /** Twitch accepted the connection: a request made while it was dialling is answered. */
    fun onWelcome() {
        connected = true
        wake.tryReceive()
    }

    /**
     * The socket is gone. After an accepted connection, a request still pending
     * raced the welcome and was meant for a connection that has since worked.
     */
    fun onClosed(wasWelcomed: Boolean) {
        connected = false
        if (wasWelcomed) wake.tryReceive()
    }

    /** Waits out a backoff of [timeoutMs]; true if a request cut it short. */
    suspend fun await(timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) { wake.receive() } != null
}

/** How the chat client logs in, and what Twitch's answers to it mean. Pure, so it is tested. */
internal object ChatLogin {
    /**
     * The token and login to send, or null to read anonymously: without both of them,
     * or when [token] is the one Twitch last refused ([rejectedToken]).
     */
    fun choose(token: String?, username: String?, rejectedToken: String?): Pair<String, String>? =
        if (token.isNullOrBlank() || username.isNullOrBlank() || token == rejectedToken) null else token to username

    /** Twitch's welcome (`001`): the login was accepted, anonymous or not. */
    fun isWelcome(chunk: String): Boolean = chunk.lineSequence().any { it.startsWith(":tmi.twitch.tv 001 ") }

    /** Twitch refused the token (expired or revoked): it sends this and closes the socket. */
    fun isRejected(chunk: String): Boolean =
        chunk.lineSequence().any { line ->
            line.startsWith(":tmi.twitch.tv NOTICE * :") &&
                (line.contains("Login authentication failed") || line.contains("Improperly formatted auth"))
        }
}

/** Twitch rejects chat messages longer than 500 characters outright. */
internal const val MAX_CHAT_MESSAGE_LENGTH = 500

/** CTCP framing: a `/me` line is `\u0001ACTION text\u0001` on the wire, both ways. */
internal const val CTCP_DELIMITER = '\u0001'
internal const val ACTION_PREFIX = "\u0001ACTION "

/**
 * The PRIVMSG body for `/me [text]`: the CTCP ACTION form IRC clients use (and
 * Twitch sends everyone else's `/me` lines in), with [text] trimmed so the closing
 * delimiter survives [outgoingChatBody]'s 500-character clamp.
 */
internal fun actionChatBody(text: String): String {
    val room = MAX_CHAT_MESSAGE_LENGTH - ACTION_PREFIX.length - 1
    return ACTION_PREFIX + outgoingChatBody(text).take(room) + CTCP_DELIMITER
}

/**
 * The exact body [TwitchChatClient.sendMessage] puts on the wire for [message]:
 * line breaks neutralised to spaces and truncated to [MAX_CHAT_MESSAGE_LENGTH].
 * Public so an optimistic self-echo can show precisely what was sent, never
 * more (audit M8).
 */
fun outgoingChatBody(message: String): String =
    message.replace('\r', ' ').replace('\n', ' ').take(MAX_CHAT_MESSAGE_LENGTH)

/**
 * Builds a single IRC PRIVMSG line, hardened against CRLF command injection.
 *
 * IRC delimits commands with `\r\n`, so an outgoing [message] body containing a
 * line break would otherwise be parsed by Twitch as multiple commands — letting
 * a crafted or pasted message forge JOIN/PRIVMSG/etc. under the authenticated
 * user's `chat:edit` session. Line breaks are neutralised to spaces and the body
 * is truncated to Twitch's [MAX_CHAT_MESSAGE_LENGTH] limit.
 */
internal fun buildPrivmsgLine(channel: String, message: String, replyParentMsgId: String? = null): String {
    val safeBody = outgoingChatBody(message)
    val base = "PRIVMSG #" + channel.lowercase() + " :" + safeBody
    return if (replyParentMsgId.isNullOrBlank()) base else "@reply-parent-msg-id=" + replyParentMsgId + " " + base
}

/**
 * GOTCHA #7 — Twitch caps non-VIP chatters at 20 messages / 30 seconds.
 * Local token bucket so we never trip the server-side limit (which silently
 * drops messages and can lead to a temporary chat ban).
 */
class ChatRateLimiter(
    private val capacity: Int = 20,
    private val refillWindow: kotlin.time.Duration = kotlin.time.Duration.parse("30s"),
) {
    private val timeSource = kotlin.time.TimeSource.Monotonic
    private var tokens = capacity
    private var windowStart = timeSource.markNow()

    suspend fun acquire() {
        while (true) {
            val elapsed = windowStart.elapsedNow()
            if (elapsed >= refillWindow) {
                windowStart = timeSource.markNow()
                tokens = capacity
            }
            if (tokens > 0) {
                tokens--
                return
            }
            val remaining = refillWindow - windowStart.elapsedNow()
            kotlinx.coroutines.delay(remaining.inWholeMilliseconds.coerceAtLeast(50))
        }
    }
}

/**
 * SECTION 05.1 — parses raw Twitch-tagged IRC lines like:
 *   @badge-info=subscriber/12;badges=broadcaster/1;color=#FF0000;display-name=User;
 *   emotes=25:0-4,12-16;id=uuid;...;tmi-sent-ts=1234567 :user!user@user.tmi.twitch.tv
 *   PRIVMSG #channel :Hello Kappa
 *
 * Strategy: split off the leading @key=value tag block, then parse the
 * remaining standard-IRC line by command.
 */
object TwitchIrcParser {

    // Monotonic counter for the message-id fallback in [buildMessageEvent].
    // Lines are parsed sequentially on a connection's single read loop, so a
    // plain var suffices to keep the synthesized id unique.
    private var fallbackIdSeq = 0L

    fun parse(line: String, joinedChannel: String): ChatEvent? {
        var rest = line
        val tags = if (rest.startsWith("@")) {
            val (tagBlock, remainder) = rest.removePrefix("@").split(" ", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            rest = remainder
            parseTags(tagBlock)
        } else emptyMap()

        val prefixAndRest = if (rest.startsWith(":")) rest.removePrefix(":").split(" ", limit = 2) else listOf("", rest)
        val prefix = prefixAndRest[0]
        val commandLine = prefixAndRest.getOrElse(1) { "" }
        val parts = commandLine.split(" :", limit = 2)
        val commandAndParams = parts[0].trim().split(" ")
        val command = commandAndParams.firstOrNull().orEmpty()
        // IRC lets a last parameter without spaces skip its ':'. Twitch always sends
        // one, but lines re-serialized by the recent-messages service do not
        // (`PRIVMSG #chan word`, `CLEARCHAT #chan login`). Only a parameter after the
        // channel counts: `CLEARCHAT #chan` is a full clear, not a timeout of "#chan".
        val trailing = parts.getOrNull(1) ?: commandAndParams.getOrNull(2)

        return when (command) {
            "PRIVMSG" -> buildMessageEvent(tags, prefix, trailing.orEmpty(), joinedChannel)?.let { ChatEvent.Message(it) }
            "USERNOTICE" -> ChatEvent.UserNotice(
                // system-msg is already IRCv3-unescaped by parseTags.
                systemMessage = tags["system-msg"].orEmpty(),
                raw = trailing?.let { buildMessageEvent(tags, prefix, it, joinedChannel) },
                milestone = viewerMilestoneOf(tags),
            )
            "CLEARCHAT" -> ChatEvent.ClearChat(
                targetUser = trailing,
                durationSeconds = tags["ban-duration"]?.toIntOrNull(),
            )
            "CLEARMSG" -> tags["target-msg-id"]?.let { ChatEvent.ClearMessage(it) }
            // Twitch's answers to us (send rejected, room modes, bans). Without a
            // tag block it is server chatter (login notices), not for the viewer.
            "NOTICE" -> trailing?.takeIf { it.isNotBlank() && tags["msg-id"] != null }
                ?.let { ChatEvent.Notice(msgId = tags["msg-id"].orEmpty(), text = it) }
            // A missing tag stays null: a partial update (only the mode that
            // changed) must not switch the other modes off.
            "ROOMSTATE" -> ChatEvent.RoomState(
                slowModeSeconds = tags["slow"]?.toIntOrNull(),
                emoteOnly = tags["emote-only"]?.let { it == "1" },
                followersOnlyMinutes = tags["followers-only"]?.toIntOrNull(),
                subsOnly = tags["subs-only"]?.let { it == "1" },
            )
            "GLOBALUSERSTATE" -> ChatEvent.SelfState(
                displayName = tags["display-name"].orEmpty(),
                color = tags["color"].orEmpty().ifBlank { "#9B5DE5" },
                badges = parseBadges(tags["badges"]),
                userId = tags["user-id"].orEmpty(),
                emoteSets = parseEmoteSets(tags["emote-sets"]),
            )
            // USERSTATE is sent on JOIN and after each of our own sends. It carries
            // our per-channel identity (channel sub/mod badges, color) — more
            // accurate than GLOBALUSERSTATE for echoing our own messages. Reuse the
            // same SelfState event; the later USERSTATE refines the global one.
            "USERSTATE" -> ChatEvent.SelfState(
                displayName = tags["display-name"].orEmpty(),
                color = tags["color"].orEmpty().ifBlank { "#9B5DE5" },
                badges = parseBadges(tags["badges"]),
                emoteSets = parseEmoteSets(tags["emote-sets"]),
            )
            else -> null
        }
    }

    private fun buildMessageEvent(tags: Map<String, String>, prefix: String, rawMessage: String, channel: String): ChatMessage? {
        // A /me line arrives as CTCP "\u0001ACTION text\u0001". Twitch counts its emote
        // ranges in the inner text, so unwrap it before they are applied; left as is,
        // every /me line showed "ACTION" and had its emotes cut off-by-eight.
        val message = unwrapAction(rawMessage) ?: rawMessage
        val username = prefix.substringBefore("!").ifBlank { tags["display-name"].orEmpty() }
        if (username.isBlank()) return null
        val badges = parseBadges(tags["badges"])
        return ChatMessage(
            // Twitch sends a unique `id` on every PRIVMSG; the fallback only fires
            // on a malformed/tagless line. Append a monotonic seq so two messages
            // from the same user in the same millisecond can't collide into one
            // LazyColumn key (a duplicate-key crash).
            id = tags["id"] ?: "${tags["tmi-sent-ts"]}-$username-${fallbackIdSeq++}",
            channel = channel,
            username = username,
            displayName = tags["display-name"]?.ifBlank { username } ?: username,
            color = tags["color"].orEmpty().ifBlank { "#9B5DE5" },
            message = message,
            parsedParts = parseMessageParts(message, tags["emotes"]),
            badges = badges,
            timestamp = tags["tmi-sent-ts"]?.toLongOrNull() ?: 0L,
            isSubscriber = tags["subscriber"] == "1" || badges.any { it.setId == "subscriber" },
            isModerator = tags["mod"] == "1" || badges.any { it.setId == "moderator" },
            isBroadcaster = badges.any { it.setId == "broadcaster" },
            replyParentId = tags["reply-parent-msg-id"]?.ifBlank { null },
            replyParentDisplayName = tags["reply-parent-display-name"]?.ifBlank { null },
            replyParentBody = tags["reply-parent-msg-body"]?.ifBlank { null },
            userId = tags["user-id"].orEmpty(),
            // The recent-messages service marks lines a moderator removed before we joined.
            deleted = tags["rm-deleted"] == "1",
        )
    }

    /** emote-sets=0,33,300374282 -> ["0", "33", "300374282"] */
    private fun parseEmoteSets(raw: String?): List<String> =
        raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** The text inside a CTCP ACTION (`/me`) body, or null when [body] is not one. */
    internal fun unwrapAction(body: String): String? {
        if (!body.startsWith(ACTION_PREFIX)) return null
        return body.removePrefix(ACTION_PREFIX).removeSuffix(CTCP_DELIMITER.toString())
    }

    /** badges=broadcaster/1,subscriber/12 -> [Badge(broadcaster,1), Badge(subscriber,12)] */
    private fun parseBadges(raw: String?): List<Badge> =
        raw.orEmpty().split(',').filter { it.isNotBlank() }.mapNotNull {
            val (set, version) = it.split('/').let { p -> p.getOrNull(0) to p.getOrNull(1) }
            if (set != null && version != null) Badge(set, version) else null
        }

    /**
     * emotes=25:0-4,12-16/1902:6-10 -> ranges keyed by emote id, applied over
     * the raw [message] to interleave [MessagePart.Text] and [MessagePart.TwitchEmote].
     */
    private fun parseMessageParts(message: String, emoteTag: String?): List<MessagePart> {
        if (emoteTag.isNullOrBlank()) return listOf(MessagePart.Text(message))

        data class Range(val start: Int, val end: Int, val emoteId: String)

        val ranges = emoteTag.split('/').flatMap { spec ->
            val (id, rangesRaw) = spec.split(':', limit = 2).let { it.getOrNull(0) to it.getOrNull(1) }
            if (id == null || rangesRaw == null) emptyList()
            else rangesRaw.split(',').mapNotNull { r ->
                val (s, e) = r.split('-').let { it.getOrNull(0)?.toIntOrNull() to it.getOrNull(1)?.toIntOrNull() }
                if (s != null && e != null) Range(s, e, id) else null
            }
        }.sortedBy { it.start }

        if (ranges.isEmpty()) return listOf(MessagePart.Text(message))

        val parts = mutableListOf<MessagePart>()
        var cursor = 0
        // Twitch `emotes=` ranges are INCLUSIVE offsets counted in Unicode CODE
        // POINTS, not UTF-16 code units (audit M5). Slicing the raw char array
        // mis-aligns every index after an astral char (emoji), producing wrong
        // emote-name slices. Walk the message as code points instead.
        val codePoints = message.toCodePointArray()
        val size = codePoints.size
        for (range in ranges) {
            if (range.start > cursor) {
                parts += MessagePart.Text(codePoints.sliceToString(cursor, (range.start - cursor).coerceAtLeast(0)))
            }
            val end = (range.end + 1).coerceAtMost(size)
            val name = if (range.start in 0 until size && end <= size) {
                codePoints.sliceToString(range.start, (end - range.start).coerceAtLeast(0))
            } else ""
            parts += MessagePart.TwitchEmote(id = range.emoteId, name = name)
            cursor = end
        }
        if (cursor < size) parts += MessagePart.Text(codePoints.sliceToString(cursor, size - cursor))
        return parts
    }

    /**
     * KMP-common has no `String.codePointAt` (JVM-only), so we collapse the
     * string's UTF-16 units into an IntArray of Unicode code points by hand,
     * folding valid high+low surrogate pairs into a single astral code point.
     * A lone/unpaired surrogate is kept as-is so round-tripping never loses data.
     */
    private fun String.toCodePointArray(): IntArray {
        val out = ArrayList<Int>(length)
        var i = 0
        while (i < length) {
            val c = this[i]
            if (c.isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) {
                out += 0x10000 + ((c.code - 0xD800) shl 10) + (this[i + 1].code - 0xDC00)
                i += 2
            } else {
                out += c.code
                i++
            }
        }
        return out.toIntArray()
    }

    /** Rebuilds a String from [count] code points starting at [start], re-splitting astral ones into surrogate pairs. */
    private fun IntArray.sliceToString(start: Int, count: Int): String {
        if (count <= 0) return ""
        val sb = StringBuilder(count)
        var idx = start
        val endExclusive = start + count
        while (idx < endExclusive) {
            val cp = this[idx]
            if (cp >= 0x10000) {
                val v = cp - 0x10000
                sb.append(((v shr 10) + 0xD800).toChar())
                sb.append(((v and 0x3FF) + 0xDC00).toChar())
            } else {
                sb.append(cp.toChar())
            }
            idx++
        }
        return sb.toString()
    }

    private fun parseTags(tagBlock: String): Map<String, String> =
        // Split on the RAW ';' separator first (value semicolons arrive escaped as
        // '\:'), then IRCv3-unescape each value exactly once at the source.
        tagBlock.split(';').filter { it.isNotBlank() }.associate {
            val idx = it.indexOf('=')
            if (idx < 0) it to "" else it.substring(0, idx) to unescapeTagValue(it.substring(idx + 1))
        }

    /**
     * IRCv3 message-tag value unescaping (`\:`→`;`, `\s`→space, `\\`→`\`,
     * `\r`→CR, `\n`→LF). Processed left-to-right so `\\s` stays a literal
     * backslash + 's', not a space. Without this, reply quotes and USERNOTICE
     * system messages render visible `\s`/`\:` mojibake for any multi-word value.
     */
    internal fun unescapeTagValue(value: String): String {
        if (value.indexOf('\\') < 0) return value // fast path: nothing to unescape
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c != '\\') {
                sb.append(c)
                i++
                continue
            }
            if (i + 1 >= value.length) break // trailing lone backslash -> drop
            when (value[i + 1]) {
                ':' -> sb.append(';')
                's' -> sb.append(' ')
                '\\' -> sb.append('\\')
                'r' -> sb.append('\r')
                'n' -> sb.append('\n')
                else -> sb.append(value[i + 1])
            }
            i += 2
        }
        return sb.toString()
    }
}

/** A Twitch login as IRC expects it in JOIN: lowercase letters, digits, underscore. */
internal fun isJoinableChannel(channel: String): Boolean = JOINABLE_CHANNEL.matches(channel)

private val JOINABLE_CHANNEL = Regex("^[a-z0-9_]{1,25}$")

/** The milestone a USERNOTICE announces, or null for any other notice. Tag names are Twitch's. */
internal fun viewerMilestoneOf(tags: Map<String, String>): com.puretv.twitch.core.model.ViewerMilestone? {
    if (tags["msg-id"] != "viewermilestone") return null
    return com.puretv.twitch.core.model.ViewerMilestone(
        login = tags["login"].orEmpty(),
        category = tags["msg-param-category"].orEmpty(),
        value = tags["msg-param-value"]?.toIntOrNull(),
        rewardPoints = (tags["msg-param-copoReward"] ?: tags["msg-param-coporeward"])?.toIntOrNull(),
    )
}
