package com.puretv.twitch.core.history

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.model.StreamUptime
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.storage.TextStore
import com.puretv.twitch.core.vod.VodFormat
import com.puretv.twitch.core.vod.WatchProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
enum class WatchKind {
    @SerialName("live") LIVE,
    @SerialName("video") VIDEO,
}

/**
 * One thing the viewer watched. A live entry is one broadcast (by [streamId]), so
 * coming back to the same broadcast updates it rather than adding another; a video
 * entry is one VOD. The field names are the on-disk format, so don't rename them.
 */
@Serializable
data class WatchHistoryEntry(
    val kind: WatchKind,
    val login: String,
    val displayName: String = "",
    /** The broadcaster's numeric id, which the archive lookup needs. Blank when unknown. */
    val userId: String = "",
    val title: String = "",
    val game: String = "",
    val thumbnailUrl: String = "",
    /** When the viewer last had it on screen, epoch ms. */
    val lastSeen: Long = 0,
    // Live only.
    /** Helix StreamInfo.id; the archive VOD carries the same value as stream_id. */
    val streamId: String = "",
    /** When the broadcast started, epoch ms. 0 when unknown. */
    val startedAt: Long = 0,
    /** How far into the broadcast the viewer had got: now - startedAt - latency, in seconds. */
    val offsetSeconds: Long = 0,
    // Video only: the same position the resume prompt uses.
    val video: WatchProgress? = null,
) {
    /** Unique per broadcast or per video; what [WatchHistory.remove] takes. */
    val key: String get() = when (kind) {
        WatchKind.LIVE -> "live:${streamId.ifBlank { "$login@$startedAt" }}"
        WatchKind.VIDEO -> "video:${video?.vodId.orEmpty()}"
    }
}

/**
 * What the viewer watched, live and past broadcasts, newest first. Local only:
 * kept in one JSON file through [TextStore] and never sent anywhere. Capped at
 * [cap] entries so it stays small; the oldest fall off.
 *
 * The apps call [recordLive] every so often while a stream plays (and when it
 * stops), [recordVideo] wherever they save a VOD's resume position, and show
 * [entries]. Opening an entry again goes through
 * [com.puretv.twitch.core.link.OpenTargetResolver.forHistory].
 */
class WatchHistory(
    private val store: TextStore,
    private val clock: () -> Long,
    private val cap: Int = DEFAULT_CAP,
) {
    private val lock = Mutex()
    private var loaded = false
    // The file was there but would not parse: kept aside before it is first written over.
    private var corrupt = false
    private val _entries = MutableStateFlow<List<WatchHistoryEntry>>(emptyList())

    /** Newest first. Empty until [load] (or the first record) has read the file. */
    val entries: StateFlow<List<WatchHistoryEntry>> = _entries.asStateFlow()

    /** Reads the file once. Safe to call repeatedly; every write calls it first too. */
    suspend fun load() = lock.withLock { ensureLoaded() }

    /**
     * The viewer is watching [stream] live, [behindLiveMs] behind the live edge
     * (the player's own measure when it has one, else an estimate). Records how far
     * into the broadcast they are, so an ended broadcast can resume in its VOD.
     */
    suspend fun recordLive(stream: StreamInfo, behindLiveMs: Long, displayName: String = stream.userName) {
        val now = clock()
        val started = StreamUptime.startedAtMs(stream.startedAt) ?: 0L
        val entry = WatchHistoryEntry(
            kind = WatchKind.LIVE,
            login = stream.userLogin.lowercase(),
            displayName = displayName.ifBlank { stream.userLogin },
            userId = stream.userId,
            title = stream.title,
            game = stream.gameName,
            thumbnailUrl = stream.thumbnailUrl,
            lastSeen = now,
            streamId = stream.id,
            startedAt = started,
            offsetSeconds = liveOffsetSeconds(started, now, behindLiveMs),
        )
        upsert(entry)
    }

    /** The viewer watched a VOD up to [progress]. [video] adds the channel's name and game when known. */
    suspend fun recordVideo(progress: WatchProgress, video: VideoInfo? = null, displayName: String = "") {
        val previous = lock.withLock { ensureLoaded(); _entries.value.firstOrNull { it.video?.vodId == progress.vodId } }
        val entry = WatchHistoryEntry(
            kind = WatchKind.VIDEO,
            login = progress.channelLogin.lowercase(),
            displayName = displayName.ifBlank { video?.userName ?: previous?.displayName ?: progress.channelLogin },
            userId = video?.userId ?: previous?.userId.orEmpty(),
            title = progress.title,
            game = previous?.game.orEmpty(),
            thumbnailUrl = progress.thumbnailUrl,
            lastSeen = clock(),
            video = progress,
        )
        upsert(entry)
    }

    suspend fun remove(key: String) = lock.withLock {
        ensureLoaded()
        val next = _entries.value.filterNot { it.key == key }
        if (next.size != _entries.value.size) publish(next)
    }

    suspend fun clear() = lock.withLock {
        ensureLoaded()
        publish(emptyList())
    }

    private suspend fun upsert(entry: WatchHistoryEntry) = lock.withLock {
        ensureLoaded()
        val rest = _entries.value.filterNot { it.key == entry.key }
        publish((listOf(entry) + rest).take(cap))
    }

    private suspend fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val text = store.read(FILE) ?: return
        val parsed = runCatching { json.decodeFromString(serializer, text) }.getOrNull()
        if (parsed == null) {
            corrupt = true
            return
        }
        _entries.value = parsed.sortedByDescending { it.lastSeen }.take(cap)
    }

    private suspend fun publish(next: List<WatchHistoryEntry>) {
        _entries.value = next
        // A history that failed to parse (a bad disk write, a downgrade) was silently
        // replaced by the next entry. Keep it as <name>.bad, one copy, so it can still be
        // looked at or recovered.
        if (corrupt) {
            corrupt = false
            store.rename(FILE, "$FILE$BAD_SUFFIX")
        }
        store.write(FILE, json.encodeToString(serializer, next))
    }

    companion object {
        const val DEFAULT_CAP = 200
        const val FILE = "watch-history.json"
        const val BAD_SUFFIX = ".bad"
        private val serializer = ListSerializer(WatchHistoryEntry.serializer())
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /**
         * How far into a broadcast that started at [startedAtMs] the viewer is at
         * [nowMs], when they are [behindLiveMs] behind live. 0 when the start is unknown.
         */
        fun liveOffsetSeconds(startedAtMs: Long, nowMs: Long, behindLiveMs: Long): Long {
            if (startedAtMs <= 0) return 0
            return ((nowMs - startedAtMs - behindLiveMs.coerceAtLeast(0)) / 1000).coerceAtLeast(0)
        }
    }
}

/** The History screen's sections. The label is read when drawn, so it follows the UI language. */
enum class HistoryGroup(private val key: Str) {
    TODAY(Str.HistoryToday), THIS_WEEK(Str.HistoryThisWeek), EARLIER(Str.HistoryEarlier);

    val label: String get() = tr(key)
}

/** The History screen's filter chips. */
enum class HistoryFilter(private val key: Str) {
    ALL(Str.FilterAll), LIVE(Str.FilterLive), VIDEOS(Str.FilterVideos);

    val label: String get() = tr(key)
}

object WatchHistoryView {
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /**
     * [entries] filtered and grouped into Today, This week (the six days before
     * today) and Earlier, newest first, empty groups left out. [startOfTodayMs] is
     * local midnight, which only the platform knows.
     */
    fun grouped(
        entries: List<WatchHistoryEntry>,
        filter: HistoryFilter,
        startOfTodayMs: Long,
    ): List<Pair<HistoryGroup, List<WatchHistoryEntry>>> {
        val weekStart = startOfTodayMs - 6 * DAY_MS
        return entries
            .filter {
                when (filter) {
                    HistoryFilter.ALL -> true
                    HistoryFilter.LIVE -> it.kind == WatchKind.LIVE
                    HistoryFilter.VIDEOS -> it.kind == WatchKind.VIDEO
                }
            }
            .sortedByDescending { it.lastSeen }
            .groupBy {
                when {
                    it.lastSeen >= startOfTodayMs -> HistoryGroup.TODAY
                    it.lastSeen >= weekStart -> HistoryGroup.THIS_WEEK
                    else -> HistoryGroup.EARLIER
                }
            }
            .toList()
            .sortedBy { it.first.ordinal }
    }
}

/** The words on a history row, shared so every app says the same thing. */
object WatchHistoryText {
    /** "Forsen · Chess", or just the name when the game is unknown. */
    fun subtitle(entry: WatchHistoryEntry): String =
        listOf(entry.displayName.ifBlank { entry.login }, entry.game).filter { it.isNotBlank() }.joinToString(" · ")

    /** "Live, 1:02:03 in" or "Video, 1:02:03 of 3:00:00". */
    fun progress(entry: WatchHistoryEntry): String = when (entry.kind) {
        WatchKind.LIVE ->
            if (entry.offsetSeconds > 0) {
                tr(Str.HistoryLiveAt, "time" to VodFormat.timecode(entry.offsetSeconds * 1000))
            } else {
                tr(Str.HistoryLive)
            }
        WatchKind.VIDEO -> {
            val v = entry.video
            when {
                v == null -> tr(Str.HistoryVideo)
                v.durationMs > 0 -> tr(
                    Str.HistoryVideoOf,
                    "time" to VodFormat.timecode(v.positionMs),
                    "total" to VodFormat.timecode(v.durationMs),
                )
                else -> tr(Str.HistoryVideoAt, "time" to VodFormat.timecode(v.positionMs))
            }
        }
    }

    /** The title, or a stand-in when Twitch gave none. */
    fun title(entry: WatchHistoryEntry): String =
        entry.title.ifBlank { tr(if (entry.kind == WatchKind.LIVE) Str.HistoryUntitledLive else Str.HistoryUntitledVideo) }

}
