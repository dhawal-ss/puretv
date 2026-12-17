package com.puretv.twitch.core.vod

import com.puretv.twitch.core.emotes.ResolvedEmote
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.stream.CommentBatch
import com.puretv.twitch.core.stream.ReplayWindow
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Drives VOD chat replay for every app: buffers comments (deduped by id) and
 * exposes those due at the current playback position, prefetching forward and
 * resetting on a backward seek.
 *
 * The caller feeds the playback position into [onPosition] (about once a second
 * is plenty) and shows [messages]. It never touches the player, so it is the
 * same code on Windows, the phone and the TV.
 *
 * Third-party (7TV/BTTV/FFZ) emotes are tokenized against the broadcaster's emote
 * sets as each comment enters the visible window, once per comment (see
 * [ReplayWindow]). The emote index loads in PARALLEL, so chat and position
 * tracking never block on it; until it lands, comments render with Twitch-native
 * emotes only, then re-emit tokenized once it is ready (mirrors live chat).
 *
 * All the bookkeeping runs on [workContext] (Dispatchers.Default unless a test
 * says otherwise), so a busy chat never costs the UI thread a frame. Positions
 * are handled one at a time, in order, by a single collector under [lock]; every
 * touch of the window happens under it too.
 */
class VodChatReplayController(
    private val scope: CoroutineScope,
    /** Comments from [offsetSeconds] on (the VOD comments API pages by offset). */
    private val fetch: suspend (offsetSeconds: Int) -> CommentBatch,
    /** Where the replay bookkeeping runs. Off the main thread by default. */
    private val workContext: CoroutineContext = Dispatchers.Default,
    /** The broadcaster's channel and global third-party emotes, by code. */
    private val loadEmoteIndex: suspend () -> Map<String, ResolvedEmote>,
) {
    private val window = ReplayWindow(maxVisible = MAX_VISIBLE)
    private val buffer get() = window.buffer
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    // Surfaced when a comment fetch fails so the screen can show an error instead
    // of a permanently-blank replay panel. Cleared by the next good load.
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val position = MutableStateFlow(NO_POSITION)

    // Load lifecycle + window state, all under [lock] so the position collector,
    // the load coroutine and the emote load never race on it.
    private val lock = Mutex()
    private var loading = false
    private var loadJob: Job? = null
    // Bumped on a backward-seek reset; a load captures it at launch and discards
    // its result if it has since moved on, so an in-flight forward prefetch can't
    // dump pre-seek comments into the freshly reset buffer.
    private var generation = 0
    private var exhausted = false   // no more pages after the loaded window
    // The furthest offset a page was asked from that brought nothing new (see requestLoad).
    private var skipPast = NO_POSITION.toInt()
    // Where the load in flight, if any, started.
    private var loadingFrom = NO_POSITION.toInt()

    @Volatile private var lastSec = NO_POSITION
    private var emoteIndex: Map<String, ResolvedEmote> = emptyMap()

    init {
        scope.launch(workContext) {
            val index = runCatching { loadEmoteIndex() }.getOrDefault(emptyMap())
            lock.withLock {
                emoteIndex = index
                emitDue(lastSec.coerceAtLeast(0))
            }
        }
        scope.launch(workContext) { lock.withLock { requestLoad(0) } }
        scope.launch(workContext) {
            position.filter { it >= 0 }.collect { sec -> lock.withLock { onSecond(sec) } }
        }
    }

    /** The player is at [seconds]. Safe to call as often as you like, from any thread; equal values are ignored. */
    fun onPosition(seconds: Long) {
        position.value = seconds.coerceAtLeast(0)
    }

    // Must hold [lock].
    private fun onSecond(sec: Long) {
        val backward = lastSec != NO_POSITION && sec < lastSec - BACKWARD_SEEK_SECONDS
        // Well past anything loaded or loading: a VOD opened far in (a link with ?t=2h, a
        // resumed history entry) while the first page, from 0, was still on its way, or a
        // long seek forward. Paging up from what is loaded would show chat from the wrong
        // part of the video, then crawl forward one page a tick: hundreds of requests and
        // minutes of wrong chat.
        val reach = if (loading) maxOf(buffer.maxOffsetSeconds, loadingFrom) else buffer.maxOffsetSeconds
        val farAhead = !exhausted && sec > reach + PREFETCH_LEAD_SECONDS
        lastSec = sec
        when {
            // Backward seek: chat for that point may differ, and older comments were
            // dropped from memory, so reload from scratch. Void any in-flight load
            // (its window is now stale) AND clear the loading guard so the reload
            // below isn't blocked by it. A jump far ahead starts over the same way.
            backward || farAhead -> {
                generation++
                loadJob?.cancel()
                loadJob = null
                loading = false
                window.reset()
                exhausted = false
                skipPast = NO_POSITION.toInt()
                requestLoad(sec.toInt())
            }
            // Nothing loaded and nothing more to load (a VOD without chat): no need to keep asking.
            buffer.isEmpty() && !exhausted -> requestLoad(sec.toInt())
            !exhausted && sec.toInt() >= buffer.maxOffsetSeconds - PREFETCH_LEAD_SECONDS ->
                requestLoad(maxOf(buffer.maxOffsetSeconds, skipPast + 1))
        }
        emitDue(sec)
    }

    /** Publishes the due window. Must hold [lock]. */
    private fun emitDue(sec: Long) {
        _messages.value = window.at(sec, emoteIndex)
    }

    /** Fetch a window; guarded so overlapping ticks don't stack requests. Must hold [lock]. */
    private fun requestLoad(offsetSeconds: Int) {
        if (loading) return
        loading = true
        loadingFrom = offsetSeconds
        val gen = generation
        loadJob = scope.launch(workContext) {
            val result = runCatching { fetch(offsetSeconds) }
            lock.withLock {
                // Drop a load superseded by a backward-seek reset: its comments belong
                // to a window we've already thrown away, and the current generation now
                // owns the loading flag + buffer/error state.
                if (gen != generation) return@withLock
                result
                    .onSuccess { batch ->
                        val before = buffer.version
                        buffer.add(batch.comments)
                        // A second with more comments than a page holds: asking from it
                        // again returns the same page, forever. Ask from the next one.
                        if (buffer.version == before && batch.hasNextPage) skipPast = maxOf(skipPast, offsetSeconds)
                        if (!batch.hasNextPage) exhausted = true
                        _error.value = null
                    }
                    .onFailure {
                        // Surface the failure instead of leaving the panel silently blank.
                        _error.value = ERROR_TEXT
                    }
                loading = false
                emitDue(lastSec.coerceAtLeast(0))
            }
        }
    }

    companion object {
        val ERROR_TEXT: String get() = tr(Str.VodChatReplayError)

        private const val NO_POSITION = -1L
        private const val BACKWARD_SEEK_SECONDS = 3
        private const val PREFETCH_LEAD_SECONDS = 20
        private const val MAX_VISIBLE = 200
    }
}
