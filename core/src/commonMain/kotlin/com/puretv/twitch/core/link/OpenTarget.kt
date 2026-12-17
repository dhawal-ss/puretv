package com.puretv.twitch.core.link

import com.puretv.twitch.core.history.WatchHistoryEntry
import com.puretv.twitch.core.history.WatchKind
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.model.StreamUptime
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.model.VideoType
import com.puretv.twitch.core.repository.ClipRepository
import com.puretv.twitch.core.repository.StreamRepository
import com.puretv.twitch.core.repository.VodRepository
import kotlin.coroutines.cancellation.CancellationException

/** The screen a link (or a history entry) should land on, once looked up. */
sealed interface OpenTarget {
    /** The channel is live: watch it. */
    data class Stream(val login: String) : OpenTarget

    /** The channel page: offline, or nothing more specific to open. */
    data class Channel(val login: String) : OpenTarget

    /** A past broadcast from [startSeconds] in. [video] carries what the player shows. */
    data class Vod(val video: VideoInfo, val startSeconds: Long) : OpenTarget

    /** A clip, for the clip player. [clip] carries its title and channel for the screen. */
    data class Clip(val clip: ClipInfo) : OpenTarget

    /** Nothing can be opened; [message] says why, in words for the viewer. */
    data class Unavailable(val message: String) : OpenTarget
}

/**
 * Turns a parsed [TwitchLink] into an [OpenTarget], asking Twitch only what it
 * must: whether a channel is live, and a video's channel and title. The lookups
 * are plain functions so this is tested without a network.
 */
class OpenTargetResolver(
    private val liveStream: suspend (login: String) -> StreamInfo?,
    private val videoById: suspend (id: String) -> VideoInfo?,
    /** A channel's recent past broadcasts (archives), newest first, for matching an ended live session. */
    private val archives: suspend (userId: String) -> List<VideoInfo> = { emptyList() },
    /**
     * A clip's details by slug. Null leaves clips unplayable here (tools and tests
     * that never wire a clip source), and the link falls back to the clip's channel.
     */
    private val clipBySlug: (suspend (slug: String) -> ClipInfo?)? = null,
) {
    suspend fun resolve(link: TwitchLink): OpenTarget = when (link) {
        is TwitchLink.Channel -> channel(link.login)
        is TwitchLink.Video -> video(link.id, link.startSeconds)
        is TwitchLink.Clip -> clip(link)
    }

    /**
     * The clip player, once Twitch confirms the clip exists. Looking it up first
     * means a deleted clip says so here, instead of a player that never starts.
     */
    suspend fun clip(link: TwitchLink.Clip): OpenTarget {
        val lookup = clipBySlug
            ?: return link.login?.let { channel(it) } ?: OpenTarget.Unavailable(CLIPS_UNSUPPORTED)
        val info = try {
            lookup(link.slug)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return OpenTarget.Unavailable(CLIP_LOOKUP_FAILED)
        }
        return info?.let { OpenTarget.Clip(it) } ?: OpenTarget.Unavailable(CLIP_GONE)
    }

    /** Live opens the stream; offline, or when the check fails, the channel page. */
    suspend fun channel(login: String): OpenTarget {
        val live = try {
            liveStream(login)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return if (live != null) OpenTarget.Stream(login) else OpenTarget.Channel(login)
    }

    /**
     * Where a history entry picks up. A live entry whose broadcast is still on opens
     * the stream; once it has ended, its archive VOD at the saved offset (matched by
     * stream_id, or failing that by start time), or the channel when there is no
     * archive (VODs off, deleted, or not processed yet). A video entry reopens the
     * video where it was left, or the channel if the video is gone.
     */
    suspend fun forHistory(entry: WatchHistoryEntry): OpenTarget = when (entry.kind) {
        WatchKind.LIVE -> liveSession(entry)
        WatchKind.VIDEO -> {
            val progress = entry.video
            if (progress == null) {
                channel(entry.login)
            } else {
                when (val target = video(progress.vodId, progress.positionMs / 1000)) {
                    is OpenTarget.Unavailable -> if (target.message == VIDEO_GONE) channel(entry.login) else target
                    else -> target
                }
            }
        }
    }

    private suspend fun liveSession(entry: WatchHistoryEntry): OpenTarget {
        val live = quietly { liveStream(entry.login) }
        if (live != null && (entry.streamId.isBlank() || live.id == entry.streamId)) return OpenTarget.Stream(entry.login)
        val userId = entry.userId.ifBlank { live?.userId.orEmpty() }
        val archive = if (userId.isBlank()) null else quietly { archives(userId) }?.let { matchArchive(entry, it) }
        if (archive != null) {
            val start = entry.offsetSeconds.takeIf { it in 0 until archive.durationSeconds.coerceAtLeast(1) } ?: 0
            return OpenTarget.Vod(archive, start)
        }
        return if (live != null) OpenTarget.Stream(entry.login) else OpenTarget.Channel(entry.login)
    }

    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    suspend fun video(id: String, startSeconds: Long): OpenTarget {
        val info = try {
            videoById(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return OpenTarget.Unavailable(VIDEO_LOOKUP_FAILED)
        }
        info ?: return OpenTarget.Unavailable(VIDEO_GONE)
        // A t past the end (a stale link to a trimmed video) starts from the top instead.
        val start = startSeconds.takeIf { it in 0 until info.durationSeconds.coerceAtLeast(1) } ?: 0
        return OpenTarget.Vod(info, start)
    }

    companion object {
        private const val ARCHIVE_LOOKUP = 20

        // Getters, not constants: each read words the message in the current UI language.
        val CLIPS_UNSUPPORTED: String get() = tr(Str.LinkClipsUnsupported)
        val CLIP_GONE: String get() = tr(Str.LinkClipGone)
        val CLIP_LOOKUP_FAILED: String get() = tr(Str.LinkClipLookupFailed)
        val VIDEO_GONE: String get() = tr(Str.LinkVideoGone)
        val VIDEO_LOOKUP_FAILED: String get() = tr(Str.LinkVideoLookupFailed)


        private fun clipLookup(repo: ClipRepository): suspend (String) -> ClipInfo? = { slug -> repo.playableClip(slug)?.info }

        fun from(streams: StreamRepository, vods: VodRepository, clips: ClipRepository? = null) = OpenTargetResolver(
            liveStream = { login -> streams.streamsForChannels(listOf(login)).firstOrNull { it.userLogin.equals(login, ignoreCase = true) } },
            videoById = { id -> vods.videoById(id) },
            archives = { userId -> vods.videosFor(userId, VideoType.ARCHIVE, first = ARCHIVE_LOOKUP).videos },
            clipBySlug = clips?.let(::clipLookup),
        )
    }
}

/**
 * The archive recorded from [entry]'s broadcast: the one carrying its stream_id, or,
 * when the list has no stream ids, the one created within a few minutes of its start.
 */
internal fun matchArchive(entry: WatchHistoryEntry, archives: List<VideoInfo>): VideoInfo? {
    if (entry.streamId.isNotBlank()) archives.firstOrNull { it.streamId == entry.streamId }?.let { return it }
    if (entry.startedAt <= 0) return null
    return archives
        .filter { it.streamId.isBlank() }
        .mapNotNull { v -> StreamUptime.startedAtMs(v.createdAt)?.let { v to kotlin.math.abs(it - entry.startedAt) } }
        // A few minutes either way: Twitch starts recording as the stream starts, but the
        // two clocks are not the same one. Used only when stream_id is missing (signed
        // out, the anonymous directory leaves it out).
        .filter { it.second <= START_MATCH_MS }
        .minByOrNull { it.second }
        ?.first
}
private const val START_MATCH_MS = 15 * 60_000L
