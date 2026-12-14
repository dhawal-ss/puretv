package com.puretv.twitch.core.stream

import com.puretv.twitch.core.emotes.ResolvedEmote
import com.puretv.twitch.core.emotes.applyThirdPartyEmotes
import com.puretv.twitch.core.model.Badge
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import kotlinx.serialization.Serializable

// ---- GQL wire types for video(id).comments ----
@Serializable data class VideoCommentsData(val video: VideoCommentsVideo? = null)
@Serializable data class VideoCommentsVideo(val comments: VideoCommentConnection? = null)
@Serializable data class VideoCommentConnection(
    val edges: List<VideoCommentEdge> = emptyList(),
    val pageInfo: VideoCommentPageInfo = VideoCommentPageInfo(),
)
@Serializable data class VideoCommentPageInfo(val hasNextPage: Boolean = false)
@Serializable data class VideoCommentEdge(val node: VideoCommentNode)
@Serializable data class VideoCommentNode(
    val id: String = "",
    val contentOffsetSeconds: Int = 0,
    val commenter: CommentCommenter? = null,
    val message: CommentMsg? = null,
)
@Serializable data class CommentCommenter(val displayName: String = "")
@Serializable data class CommentMsg(
    val userColor: String? = null,
    val userBadges: List<CommentBadge> = emptyList(),
    val fragments: List<CommentFragment> = emptyList(),
)
@Serializable data class CommentBadge(val setID: String = "", val version: String = "")
@Serializable data class CommentFragment(val text: String = "", val emote: CommentEmoteRef? = null)
@Serializable data class CommentEmoteRef(val emoteID: String = "")

/** A historical chat comment placed at [offsetSeconds] into the VOD. */
data class ReplayComment(val offsetSeconds: Int, val message: ChatMessage)

/** A fetched window of replay comments plus whether more pages exist after it. */
data class CommentBatch(val comments: List<ReplayComment>, val hasNextPage: Boolean)

/**
 * Tokenizes 7TV/BTTV/FFZ emotes inside each replay comment's parts (Twitch emotes already
 * arrive tagged from the comments API). Returns the list unchanged when [index] is empty.
 */
fun List<ReplayComment>.withThirdPartyEmotes(index: Map<String, ResolvedEmote>): List<ReplayComment> =
    if (index.isEmpty()) this
    else map { it.copy(message = it.message.copy(parsedParts = applyThirdPartyEmotes(it.message.parsedParts, index))) }

/** Pure mapping from GQL comment nodes to the shared [ChatMessage] render model. */
object CommentMapper {
    fun toReplayComments(connection: VideoCommentConnection): List<ReplayComment> =
        connection.edges.mapNotNull { edge ->
            val n = edge.node
            val msg = n.message ?: return@mapNotNull null
            val name = n.commenter?.displayName.orEmpty()
            val sets = msg.userBadges.map { it.setID }
            ReplayComment(
                offsetSeconds = n.contentOffsetSeconds,
                message = ChatMessage(
                    id = n.id,
                    channel = "",
                    username = name,
                    displayName = name,
                    color = msg.userColor.orEmpty(),
                    message = msg.fragments.joinToString("") { it.text },
                    parsedParts = msg.fragments.map { f ->
                        val emoteId = f.emote?.emoteID
                        if (!emoteId.isNullOrBlank()) MessagePart.TwitchEmote(id = emoteId, name = f.text)
                        else MessagePart.Text(f.text)
                    },
                    badges = msg.userBadges.map { Badge(it.setID, it.version) },
                    timestamp = 0L,
                    isSubscriber = "subscriber" in sets,
                    isModerator = "moderator" in sets,
                    isBroadcaster = "broadcaster" in sets,
                ),
            )
        }
}

/**
 * Replay comments kept sorted by offset, with a cursor at the playhead.
 *
 * Chat replay asks "what is due now?" about once a second for the whole length of
 * a VOD while pages keep arriving ahead of the playhead. Filtering and sorting the
 * whole history on every tick made each tick dearer the longer you watched, so
 * pages are merged in offset order as they land (they almost always arrive in
 * order, so that is an append) and a cursor remembers how many comments are due.
 * Moving forward steps the cursor over the few new comments; only a jump back
 * pays for a binary search.
 *
 * Not thread-safe: [com.puretv.twitch.core.vod.VodChatReplayController] confines
 * every call to one coroutine at a time under its lock.
 */
class ReplayBuffer {
    // ArrayDeque rather than ArrayList: dropping old comments from the front is O(1).
    private val items = ArrayDeque<ReplayComment>()
    private val ids = HashSet<String>()
    // items[0 until cursor] are due at cursorPosition.
    private var cursor = 0
    private var cursorPosition = -1L
    // Comments at or before this offset were dropped by dropBehind; a page that
    // overlaps them must not bring them back.
    private var droppedThrough = Int.MIN_VALUE

    /** Bumped on every change, so a reader can spot an unchanged window without walking it. */
    var version: Long = 0
        private set

    val size: Int get() = items.size

    fun add(items: List<ReplayComment>) {
        var changed = false
        for (c in items) {
            if (c.offsetSeconds <= droppedThrough) continue
            if (!ids.add(c.message.id)) continue
            insert(c)
            changed = true
        }
        if (changed) version++
    }

    private fun insert(c: ReplayComment) {
        val last = items.lastOrNull()
        val at = if (last == null || last.offsetSeconds <= c.offsetSeconds) items.size else upperBound(c.offsetSeconds.toLong())
        items.add(at, c)
        // Keep the cursor on the same comments when one lands among the due ones.
        if (cursorPosition >= 0 && c.offsetSeconds <= cursorPosition) cursor++
    }

    fun reset() {
        items.clear()
        ids.clear()
        cursor = 0
        cursorPosition = -1
        droppedThrough = Int.MIN_VALUE
        version++
    }

    fun isEmpty(): Boolean = items.isEmpty()

    val maxOffsetSeconds: Int get() = items.lastOrNull()?.offsetSeconds ?: 0

    /** Comments at or before [positionSeconds], in offset order. Copies every due comment; prefer [dueTail]. */
    fun due(positionSeconds: Long): List<ReplayComment> = dueTail(positionSeconds, Int.MAX_VALUE)

    /** The newest [max] comments due at [positionSeconds], in offset order. Costs O([max]), not O(history). */
    fun dueTail(positionSeconds: Long, max: Int): List<ReplayComment> {
        seek(positionSeconds)
        val from = (cursor - max).coerceAtLeast(0)
        return List(cursor - from) { items[from + it] }
    }

    /**
     * Forgets due comments beyond the newest [keep], so a long VOD doesn't hold its
     * whole chat history in memory. Never touches comments that aren't due yet.
     */
    fun dropBehind(keep: Int) {
        if (cursor <= keep) return
        while (cursor > keep) {
            val c = items.removeFirst()
            ids.remove(c.message.id)
            droppedThrough = maxOf(droppedThrough, c.offsetSeconds)
            cursor--
        }
        version++
    }

    private fun seek(position: Long) {
        if (position >= cursorPosition) {
            // Playback moves a second at a time, so this steps over a handful.
            while (cursor < items.size && items[cursor].offsetSeconds <= position) cursor++
        } else {
            cursor = upperBound(position)
        }
        cursorPosition = position
    }

    /** Index of the first comment after [position]. */
    private fun upperBound(position: Long): Int {
        var lo = 0
        var hi = items.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (items[mid].offsetSeconds <= position) lo = mid + 1 else hi = mid
        }
        return lo
    }
}

/**
 * The visible slice of chat replay at a playback position, with third-party
 * emotes applied.
 *
 * Each comment is tokenized once, when it first enters the window, and cached by
 * id, so a comment is the same [ChatMessage] instance on every tick. That keeps
 * the per-tick cost flat and lets the UI's lazy lists skip rows that didn't
 * change. The cache is dropped only when the emote index itself changes (it
 * usually lands after the first comments).
 *
 * Not thread-safe; see [ReplayBuffer].
 */
class ReplayWindow(
    private val maxVisible: Int = 200,
    /** Due comments kept behind the playhead, so a short rewind still has chat to show. */
    private val keepBehind: Int = maxVisible * 2,
    private val tokenize: (List<MessagePart>, Map<String, ResolvedEmote>) -> List<MessagePart> = ::applyThirdPartyEmotes,
) {
    val buffer = ReplayBuffer()

    private val decorated = HashMap<String, ChatMessage>()
    private var decoratedWith: Map<String, ResolvedEmote> = emptyMap()

    private var lastVersion = -1L
    private var lastPosition = -1L
    private var last: List<ChatMessage> = emptyList()

    /**
     * Messages to show at [positionSeconds]. Returns the previous list itself when
     * nothing changed, so a StateFlow holding it doesn't emit.
     */
    fun at(positionSeconds: Long, emoteIndex: Map<String, ResolvedEmote>): List<ChatMessage> {
        if (emoteIndex !== decoratedWith) {
            decorated.clear()
            decoratedWith = emoteIndex
            lastVersion = -1
        }
        if (buffer.version == lastVersion && positionSeconds == lastPosition) return last
        val due = buffer.dueTail(positionSeconds, maxVisible)
        buffer.dropBehind(keepBehind)
        val window = due.map { c -> decorated.getOrPut(c.message.id) { decorate(c.message, emoteIndex) } }
        // Forget comments that scrolled out of the window.
        if (decorated.size > maxVisible * 2) {
            val keep = window.mapTo(HashSet(window.size)) { it.id }
            decorated.keys.retainAll(keep)
        }
        lastVersion = buffer.version
        lastPosition = positionSeconds
        if (window != last) last = window
        return last
    }

    fun reset() {
        buffer.reset()
        decorated.clear()
        lastVersion = -1
        lastPosition = -1
        last = emptyList()
    }

    private fun decorate(m: ChatMessage, index: Map<String, ResolvedEmote>): ChatMessage =
        if (index.isEmpty()) m else m.copy(parsedParts = tokenize(m.parsedParts, index))
}
