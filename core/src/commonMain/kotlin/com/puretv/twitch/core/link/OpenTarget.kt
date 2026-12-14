package com.puretv.twitch.core.link

import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.model.VideoInfo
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
) {
    suspend fun resolve(link: TwitchLink): OpenTarget = when (link) {
        is TwitchLink.Channel -> channel(link.login)
        is TwitchLink.Video -> video(link.id, link.startSeconds)
        // Clips don't play here yet; the clip's channel is the closest thing.
        is TwitchLink.Clip -> link.login?.let { channel(it) } ?: OpenTarget.Unavailable(CLIPS_UNSUPPORTED)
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
        const val CLIPS_UNSUPPORTED = "PureTV can't play clips yet, and this link doesn't say whose clip it is."
        const val VIDEO_GONE = "This video can't be found. It may have been deleted."
        const val VIDEO_LOOKUP_FAILED = "Couldn't look up this video. Check your connection and try again."

        fun from(streams: StreamRepository, vods: VodRepository) = OpenTargetResolver(
            liveStream = { login -> streams.streamsForChannels(listOf(login)).firstOrNull { it.userLogin.equals(login, ignoreCase = true) } },
            videoById = { id -> vods.videoById(id) },
        )
    }
}
