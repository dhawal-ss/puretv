package com.puretv.twitch.tv.ui

import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.emotes.EmoteRepository
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.model.MutedSegment
import com.puretv.twitch.core.model.PlayableClip
import com.puretv.twitch.core.repository.ClipRepository
import com.puretv.twitch.core.link.OpenTargetResolver
import com.puretv.twitch.core.vod.VodFormat
import kotlin.coroutines.cancellation.CancellationException
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.history.WatchHistory
import com.puretv.twitch.core.repository.ChannelRepository
import com.puretv.twitch.core.repository.VodRepository
import com.puretv.twitch.core.stream.Storyboard
import com.puretv.twitch.core.vod.ResumePolicy
import com.puretv.twitch.core.vod.VodChatReplayController
import com.puretv.twitch.core.vod.VodFailures
import com.puretv.twitch.core.vod.loadVodEmoteIndex
import com.puretv.twitch.core.vod.WatchProgress
import com.puretv.twitch.core.vod.VodSpeed
import com.puretv.twitch.tv.data.db.VodProgressDao
import com.puretv.twitch.tv.data.db.toCore
import com.puretv.twitch.tv.data.db.toEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import com.puretv.twitch.tv.data.AppSettingsStore
import com.puretv.twitch.tv.player.TvPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything the VOD player needs at launch: the id to play, plus display
 * metadata so a resume entry needs no extra API call. Same fields as the phone
 * and Windows `VodLaunch`.
 */
data class VodLaunch(
    val vodId: String,
    val channelLogin: String,
    val title: String,
    val thumbnailUrl: String,
    /** Where to start, from a link's `t` or a history entry. Null starts at the top and offers Resume. */
    val startAtMs: Long? = null,
    /**
     * Set for a clip: the player runs in clip mode (its mp4, no chat replay, no
     * resume or history, an end card). Clips reuse this player so the remote works
     * the same way on both.
     */
    val clipSlug: String? = null,
) {
    val isClip: Boolean get() = clipSlug != null

    companion object {
        fun forClip(clip: ClipInfo) = VodLaunch(
            vodId = "",
            channelLogin = clip.broadcasterLogin,
            title = clip.title,
            thumbnailUrl = clip.thumbnailUrl,
            clipSlug = clip.slug,
        )
    }
}

/**
 * A clip's broadcast from the moment the clip starts, for "Watch full video at
 * this moment"; null when the broadcast is gone or the moment unknown. The title
 * is left for the player to look up: the clip's own is not the broadcast's.
 */
fun ClipInfo.fullVideoLaunch(): VodLaunch? {
    val offset = vodOffsetSeconds ?: return null
    if (vodId.isBlank()) return null
    return VodLaunch(vodId = vodId, channelLogin = broadcasterLogin, title = "", thumbnailUrl = "", startAtMs = offset.coerceAtLeast(0) * 1000)
}

data class TvVodUiState(
    /** The usher master being played; null until it resolves. */
    val playableUrl: String? = null,
    /** Why the video will not play, or null while it is fine. */
    val error: String? = null,
    /** True when trying again cannot help (deleted, subscribers only). */
    val errorIsPermanent: Boolean = false,
    /** Where a saved watch left off, offered as "Resume". Null when there is none worth resuming. */
    val resumeOfferMs: Long? = null,
    /** Seek preview frames, loaded once per video; null when it has none. */
    val storyboard: Storyboard? = null,
    /** How fast the video plays (see [VodSpeed]); the saved choice on open. */
    val speed: Float = VodSpeed.NORMAL,
    /** Where the audio was muted for copyright, marked on the seek bar. Display only. */
    val mutedSegments: List<MutedSegment> = emptyList(),
    /** Clip mode: the clip, once Twitch has answered (its byline, and where its broadcast is). */
    val clip: ClipInfo? = null,
    /** The video's title once looked up, for a launch that came without one (a clip's full video). */
    val videoTitle: String? = null,
)

/**
 * Plays one past broadcast on the shared [TvPlayer]. The usher master goes
 * straight to [TvPlayer.playVod]: VOD manifests carry no ads, so nothing here
 * touches the live ad pipeline, and every seek is a plain seekTo.
 *
 * Unlike the live screen, this view model owns the player's teardown, so the
 * position can still be read when the viewer leaves.
 */
@OptIn(UnstableApi::class)
class TvVodViewModel(
    private val launch: VodLaunch,
    private val vodRepository: VodRepository,
    private val tvPlayer: TvPlayer,
    private val settingsStore: AppSettingsStore,
    private val progressDao: VodProgressDao,
    channelRepository: ChannelRepository,
    emoteRepository: EmoteRepository,
    private val watchHistory: WatchHistory,
    // Where a clip launch gets its signed mp4s (see [VodLaunch.clipSlug]).
    private val clips: ClipRepository? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(TvVodUiState())
    val state: StateFlow<TvVodUiState> = _state.asStateFlow()

    /** Chat as it was said, following the playback position (fed by [onChatPosition]). */
    private val chatReplay = VodChatReplayController(
        scope = viewModelScope,
        fetch = { offsetSeconds -> vodRepository.videoComments(launch.vodId, offsetSeconds) },
        loadEmoteIndex = { loadVodEmoteIndex(launch.channelLogin, channelRepository, emoteRepository) },
    )
    val chatMessages: StateFlow<List<ChatMessage>> = chatReplay.messages
    val chatError: StateFlow<String?> = chatReplay.error

    /** The screen ticks this about once a second, and only while the chat pane is showing. */
    fun onChatPosition(seconds: Long) = chatReplay.onPosition(seconds)

    private val gaveUpListener: (PlaybackException) -> Unit = { onPlaybackGaveUp() }
    private var freshSessionRetries = 0

    // Where to start once the video resolves, when Resume was tapped before it had.
    private var startAtMs: Long? = launch.startAtMs

    // The video'"'"'s Helix details, once looked up; null until then or if that fails.
    @Volatile private var videoInfo: VideoInfo? = null

    // Where the viewer was when something else (a go-live stream) took the player.
    private var lastPositionMs = 0L
    private var quality = StreamQuality.AUTO

    // The clip's signed encodings, minted once; a playback failure marks them stale.
    @Volatile private var playableClip: PlayableClip? = null
    @Volatile private var clipTokenStale = false

    init {
        tvPlayer.onGaveUp = gaveUpListener
        // A clip keeps no place, has no storyboard or muted stretches, and leaves no
        // history: a 30 second clip has nothing to resume, and the history can't reopen one.
        if (!launch.isClip) {
            viewModelScope.launch {
                val saved = runCatching { progressDao.get(launch.vodId)?.toCore() }.getOrNull()
                // A link or history entry that says where to start has already answered "resume?".
                if (launch.startAtMs != null) return@launch
                _state.update { it.copy(resumeOfferMs = saved?.let(ResumePolicy::resumePositionMs)) }
            }
            viewModelScope.launch {
                runCatching { vodRepository.loadStoryboard(launch.vodId) }
                    .onSuccess { sb -> _state.update { it.copy(storyboard = sb) } }
            }
            viewModelScope.launch {
                // For the muted marks and the history entry's channel name, so a failed
                // lookup just leaves the bar plain.
                videoInfo = runCatching { vodRepository.videoById(launch.vodId) }.getOrNull()
                videoInfo?.title?.takeIf { it.isNotBlank() }?.let { t -> _state.update { it.copy(videoTitle = t) } }
                videoInfo?.mutedSegments
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { segments -> _state.update { it.copy(mutedSegments = segments) } }
            }
        }
        // Save every 10 s while playing. Each save is guarded, so one failed write
        // does not end the loop for the rest of the video.
        viewModelScope.launch {
            while (true) {
                delay(SAVE_EVERY_MS)
                // A video that played to here has recovered: give the next hiccup its retry again.
                if (playerIsOurs() && tvPlayer.exoPlayer.isPlaying) freshSessionRetries = 0
                val progress = snapshot() ?: continue
                runCatching { progressDao.upsert(progress.toEntity()) }
                runCatching { watchHistory.recordVideo(progress, videoInfo) }
            }
        }
        viewModelScope.launch {
            // Audio only is a live-stream choice: a VOD always opens with its picture.
            val settings = settingsStore.flow.first()
            val preferred = StreamQuality.fromSetting(settings.preferredQuality)
                .takeIf { it != StreamQuality.AUDIO_ONLY } ?: StreamQuality.AUTO
            quality = preferred
            _state.update { it.copy(speed = VodSpeed.coerce(settings.vodPlaybackSpeed)) }
            runCatching { tvPlayer.setQuality(preferred) }
            play(startPositionMs = 0L)
        }
    }

    /** Resolves the video (anonymous token, see [VodFailures]) and starts it at [startPositionMs]. */
    private suspend fun play(startPositionMs: Long) {
        _state.update { it.copy(error = null, errorIsPermanent = false) }
        if (launch.clipSlug != null) return playClip(launch.clipSlug, startPositionMs)
        runCatching { vodRepository.resolvePlayableVod(launch.vodId) }
            .onSuccess { master ->
                // A Resume tapped before the video loaded takes over the start.
                val start = startAtMs ?: startPositionMs
                startAtMs = null
                tvPlayer.playVod(master.masterUrl, start, _state.value.speed)
                tvPlayer.onGaveUp = gaveUpListener
                _state.update { it.copy(playableUrl = master.masterUrl) }
            }
            .onFailure { e ->
                var message = VodFailures.message(e)
                // A deleted video can never be resumed, so its Continue watching card goes too.
                if (VodFailures.isConfirmedGone(e)) {
                    val removed = runCatching {
                        val had = progressDao.get(launch.vodId) != null
                        if (had) progressDao.delete(launch.vodId)
                        had
                    }.getOrDefault(false)
                    if (removed) message += " It has been removed from Continue watching."
                }
                _state.update { it.copy(error = message, errorIsPermanent = VodFailures.isPermanent(e)) }
            }
    }

    /**
     * Clip mode: mints the clip's token (anonymously, in core) on first play, then
     * plays the mp4 for the preferred quality. After a failure it mints again: an
     * expired signature is the likeliest reason it stopped.
     */
    private suspend fun playClip(slug: String, startPositionMs: Long) {
        val clip = try {
            playableClip.takeUnless { clipTokenStale } ?: clips?.playableClip(slug)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _state.update { it.copy(error = OpenTargetResolver.CLIP_LOOKUP_FAILED, errorIsPermanent = false) }
            return
        }
        clipTokenStale = false
        playableClip = clip
        val url = clip?.urlFor(quality)
        if (clip == null || url == null) {
            _state.update { it.copy(error = OpenTargetResolver.CLIP_GONE, errorIsPermanent = true) }
            return
        }
        tvPlayer.playVod(url, startPositionMs, _state.value.speed, progressive = true)
        tvPlayer.onGaveUp = gaveUpListener
        _state.update { it.copy(playableUrl = url, clip = clip.info) }
    }

    /** Clip mode, from the end card: the clip again from its start. */
    fun replayClip() {
        if (!launch.isClip || !playerIsOurs()) return
        runCatching {
            tvPlayer.exoPlayer.seekTo(0L)
            tvPlayer.exoPlayer.play()
        }
    }

    /** Jumps to the saved position. A plain seek: the video is already playing. */
    fun resume() {
        val at = _state.value.resumeOfferMs ?: return
        _state.update { it.copy(resumeOfferMs = null) }
        if (_state.value.playableUrl == null) {
            startAtMs = at
        } else {
            runCatching { tvPlayer.exoPlayer.seekTo(at) }
        }
    }

    /** The screen is leaving the foreground: remember where we were in case a stream takes the player. */
    fun onScreenPaused() {
        if (playerIsOurs()) lastPositionMs = currentPositionMs()
    }

    /**
     * The screen is back in front. If a stream stacked on top (a go-live alert) has
     * taken the player and emptied it on its way out, start this video again where it
     * was. A plain seek is not enough: the media is gone, so it is a fresh playVod.
     */
    fun onScreenResumed() {
        val url = _state.value.playableUrl ?: return
        if (_state.value.error != null || playerIsOurs()) return
        tvPlayer.playVod(url, lastPositionMs, _state.value.speed, progressive = launch.isClip)
        runCatching { tvPlayer.setQuality(quality) }
        tvPlayer.onGaveUp = gaveUpListener
    }

    fun startOver() = _state.update { it.copy(resumeOfferMs = null) }

    /** A speed picked in the player: applied now and kept for the next video. */
    fun setSpeed(speed: Float) {
        val s = VodSpeed.coerce(speed)
        if (playerIsOurs()) tvPlayer.setVodSpeed(s)
        _state.update { it.copy(speed = s) }
        viewModelScope.launch { settingsStore.update { it.copy(vodPlaybackSpeed = s) } }
    }

    /** After a failure (OK on the remote): a fresh session, picking up where playback stopped. */
    fun retry() {
        clipTokenStale = true
        freshSessionRetries = 0
        val at = currentPositionMs()
        viewModelScope.launch { play(at) }
    }

    /**
     * The player spent its backed-off retries. The signed URL may have expired
     * during a long pause, so resolve a fresh one once and carry on from the
     * same spot; if that fails too, say so instead of staying black.
     */
    private fun onPlaybackGaveUp() {
        clipTokenStale = true
        val at = currentPositionMs()
        viewModelScope.launch {
            if (freshSessionRetries < MAX_FRESH_SESSION_RETRIES) {
                freshSessionRetries++
                play(at)
            } else {
                _state.update {
                    it.copy(
                        error = "This video stopped playing. PureTV tried to reconnect but couldn't. " +
                            "Check your connection, then press OK to try again.",
                        errorIsPermanent = false,
                    )
                }
            }
        }
    }

    private fun currentPositionMs(): Long =
        runCatching { tvPlayer.exoPlayer.currentPosition }.getOrDefault(0L).coerceAtLeast(0L)

    /** True while the shared player still holds this video (a new screen may already own it). */
    private fun playerIsOurs(): Boolean {
        val url = _state.value.playableUrl ?: return false
        return tvPlayer.isVod && tvPlayer.exoPlayer.currentMediaItem?.localConfiguration?.uri?.toString() == url
    }

    /**
     * Where the viewer is now, or null when there is nothing worth saving yet
     * (still loading, or this video no longer owns the player). Main thread only.
     */
    private fun snapshot(): WatchProgress? {
        // A clip keeps no place and adds nothing to the history.
        if (launch.isClip) return null
        if (!playerIsOurs()) return null
        val player = tvPlayer.exoPlayer
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return null
        val position = player.currentPosition
        if (position <= 0) return null
        // An unanswered "Resume from ..." still points at the saved spot: playing the
        // first seconds must not overwrite it before the viewer has chosen.
        val offer = _state.value.resumeOfferMs
        if (offer != null && position <= offer) return null
        return WatchProgress(
            vodId = launch.vodId,
            positionMs = position,
            durationMs = duration,
            updatedAt = System.currentTimeMillis(),
            // A launch from a clip's "Watch full video" has no title; the lookup does.
            title = launch.title.ifBlank { videoInfo?.title.orEmpty() },
            channelLogin = launch.channelLogin,
            thumbnailUrl = launch.thumbnailUrl.ifBlank { videoInfo?.thumbnailUrl?.let(VodFormat::thumbnail).orEmpty() },
        )
    }

    override fun onCleared() {
        super.onCleared()
        // Read the position BEFORE stopping: stop() clears the media items and with
        // them the position. viewModelScope is already cancelled here, so the write
        // goes through a scope that outlives this view model.
        val last = snapshot()
        if (last != null) {
            val dao = progressDao
            val history = watchHistory
            val info = videoInfo
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching {
                    dao.upsert(last.toEntity())
                    dao.prune()
                }
                runCatching {
                    history.recordVideo(last, info)
                }
            }
        }
        // Leaving must stop the singleton (it plays with playWhenReady=true), but
        // only if it is still ours: a screen opened right after may own it now.
        if (playerIsOurs()) tvPlayer.stop()
        if (tvPlayer.onGaveUp === gaveUpListener) tvPlayer.onGaveUp = null
    }

    private companion object {
        const val MAX_FRESH_SESSION_RETRIES = 1
        const val SAVE_EVERY_MS = 10_000L
    }
}
