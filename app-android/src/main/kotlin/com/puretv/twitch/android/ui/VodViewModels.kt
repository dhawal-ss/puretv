package com.puretv.twitch.android.ui

import android.net.Uri
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import com.puretv.twitch.android.data.AppSettingsStore
import com.puretv.twitch.android.data.db.VodProgressDao
import com.puretv.twitch.android.data.db.toCore
import com.puretv.twitch.android.data.db.toEntity
import com.puretv.twitch.android.player.BackgroundPlayback
import com.puretv.twitch.android.player.TwitchPlayer
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.emotes.EmoteRepository
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.model.MutedSegment
import com.puretv.twitch.core.model.PlayableClip
import com.puretv.twitch.core.repository.ClipRepository
import com.puretv.twitch.core.link.OpenTargetResolver
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.history.WatchHistory
import com.puretv.twitch.core.repository.ChannelRepository
import com.puretv.twitch.core.repository.VodRepository
import com.puretv.twitch.core.stream.Storyboard
import com.puretv.twitch.core.vod.ResumePolicy
import com.puretv.twitch.core.vod.VodChatReplayController
import com.puretv.twitch.core.vod.VodFailures
import com.puretv.twitch.core.vod.VodFormat
import com.puretv.twitch.core.vod.loadVodEmoteIndex
import com.puretv.twitch.core.vod.WatchProgress
import com.puretv.twitch.core.vod.VodSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * Everything the VOD player needs at launch: the id to play, plus display
 * metadata so the notification and a resume entry need no extra API call.
 * Same fields as the Windows `VodLaunch`.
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
     * resume or history, an end card). Clips reuse this player so they keep its
     * gestures, seek bar, speed and PiP without a second screen to keep in step.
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

data class VodPlayerUiState(
    /** The usher master being played; null until it resolves. */
    val playableUrl: String? = null,
    /** Why the video will not play, or null while it is fine. */
    val error: String? = null,
    /** True when trying again cannot help (deleted, subscribers only). */
    val errorIsPermanent: Boolean = false,
    /** What the player plays at: the saved preference on open, then the viewer's pick. */
    val quality: StreamQuality = StreamQuality.AUTO,
    /** Where a saved watch left off, offered as "Resume from ...". Null when there is none worth resuming. */
    val resumeOfferMs: Long? = null,
    /** Seek preview frames, loaded once per video; null when it has none. */
    val storyboard: Storyboard? = null,
    /** Settings > Even out loud and quiet audio, also switchable from the player controls. */
    val audioNormalizer: Boolean = false,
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
 * Plays one past broadcast on the shared [TwitchPlayer]. The usher master is
 * played directly through [TwitchPlayer.playVod]: VOD manifests carry no ads,
 * so nothing here touches the live ad pipeline, and every seek is a plain
 * seekTo on the player.
 */
@OptIn(UnstableApi::class)
class VodPlayerViewModel(
    private val launch: VodLaunch,
    private val vodRepository: VodRepository,
    private val twitchPlayer: TwitchPlayer,
    private val backgroundPlayback: BackgroundPlayback,
    private val settingsStore: AppSettingsStore,
    private val progressDao: VodProgressDao,
    channelRepository: ChannelRepository,
    emoteRepository: EmoteRepository,
    private val watchHistory: WatchHistory,
    // Where a clip launch gets its signed mp4s (see [VodLaunch.clipSlug]).
    private val clips: ClipRepository? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(VodPlayerUiState())
    val state: StateFlow<VodPlayerUiState> = _state.asStateFlow()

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

    /** Identifies this video to the shared player (see [TwitchPlayer.ownsVod]). */
    private val owner = Any()

    // Where to start once the video resolves, when Resume was tapped before it had.
    private var startAtMs: Long? = launch.startAtMs

    // The video'"'"'s Helix details, once looked up; null until then or if that fails.
    @Volatile private var videoInfo: VideoInfo? = null

    // Where the viewer was when something else (a go-live stream) took the player.
    private var lastPositionMs = 0L

    /** What the media notification and lock screen show. */
    private val metadata: MediaMetadata = MediaMetadata.Builder()
        .setTitle(launch.title.ifBlank { if (launch.isClip) "Clip" else "Past broadcast" })
        .setArtist(launch.channelLogin)
        .setArtworkUri(launch.thumbnailUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
        .build()

    // The clip's signed encodings, minted once: a quality change picks another of them.
    @Volatile private var playableClip: PlayableClip? = null

    // Set when playback failed, so the next attempt mints a fresh signature.
    @Volatile private var clipTokenStale = false

    init {
        twitchPlayer.onGaveUp = gaveUpListener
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
        viewModelScope.launch {
            settingsStore.flow.map { it.audioNormalizer }.distinctUntilChanged().collect { on ->
                _state.update { it.copy(audioNormalizer = on) }
            }
        }
        // Save every 10 s while playing. Each save is guarded, so one failed write
        // (full disk) does not end the loop for the rest of the video.
        viewModelScope.launch {
            while (true) {
                delay(SAVE_EVERY_MS)
                // A video that played to here has recovered: give the next hiccup its retry again.
                if (twitchPlayer.ownsVod(owner) && twitchPlayer.exoPlayer.isPlaying) freshSessionRetries = 0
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
            twitchPlayer.setQuality(preferred)
            _state.update { it.copy(quality = preferred, speed = VodSpeed.coerce(settings.vodPlaybackSpeed)) }
            play(startPositionMs = 0L)
        }
    }

    /**
     * Resolves the video and starts it at [startPositionMs]. The playback token
     * is minted anonymously, like every other one in the app, which is why a
     * subscriber-only video cannot be opened (see [VodFailures]).
     */
    private suspend fun play(startPositionMs: Long) {
        _state.update { it.copy(error = null, errorIsPermanent = false) }
        if (launch.clipSlug != null) return playClip(launch.clipSlug, startPositionMs)
        runCatching { vodRepository.resolvePlayableVod(launch.vodId) }
            .onSuccess { master ->
                // A Resume tapped before the video loaded takes over the start.
                val start = startAtMs ?: startPositionMs
                startAtMs = null
                twitchPlayer.playVod(master.masterUrl, metadata, start, owner, _state.value.speed)
                twitchPlayer.onGaveUp = gaveUpListener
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
     * plays the mp4 for the chosen quality. After the player gave up, or a retry,
     * it mints again: an expired signature is the likeliest reason it stopped.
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
        val url = clip?.urlFor(_state.value.quality)
        if (clip == null || url == null) {
            _state.update { it.copy(error = OpenTargetResolver.CLIP_GONE, errorIsPermanent = true) }
            return
        }
        twitchPlayer.playVod(url, metadata, startPositionMs, owner, _state.value.speed, progressive = true)
        twitchPlayer.onGaveUp = gaveUpListener
        _state.update { it.copy(playableUrl = url, clip = clip.info) }
    }

    /** Jumps to the saved position. A plain seek: the video is already playing. */
    fun resume() {
        val at = _state.value.resumeOfferMs ?: return
        _state.update { it.copy(resumeOfferMs = null) }
        if (_state.value.playableUrl == null) {
            startAtMs = at
        } else {
            runCatching { twitchPlayer.exoPlayer.seekTo(at) }
        }
    }

    /** The screen is leaving the foreground: remember where we were in case a stream takes the player. */
    fun onScreenPaused() {
        if (twitchPlayer.ownsVod(owner)) lastPositionMs = currentPositionMs()
    }

    /**
     * The screen is back in front. If a stream stacked on top has taken the player
     * (and then emptied it on its way out), start this video again where it was.
     * A plain seek is not enough: the media is gone, so it is a fresh playVod.
     */
    fun onScreenResumed() {
        val url = _state.value.playableUrl ?: return
        if (_state.value.error != null || twitchPlayer.ownsVod(owner)) return
        twitchPlayer.playVod(url, metadata, lastPositionMs, owner, _state.value.speed, progressive = launch.isClip)
        twitchPlayer.setQuality(_state.value.quality)
        twitchPlayer.onGaveUp = gaveUpListener
        backgroundPlayback.startService()
    }

    fun startOver() = _state.update { it.copy(resumeOfferMs = null) }

    /** After a failure: a fresh session, picking up where playback stopped. */
    fun retry() {
        freshSessionRetries = 0
        clipTokenStale = true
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
                _state.update { it.copy(error = STOPPED_PLAYING, errorIsPermanent = false) }
            }
        }
    }

    /** A quality picked in the player: applied now and kept for next time (see [StreamQuality.preferenceFor]). */
    fun setQuality(quality: StreamQuality) {
        twitchPlayer.setQuality(quality)
        _state.update { it.copy(quality = quality) }
        StreamQuality.preferenceFor(quality)?.let { preference ->
            viewModelScope.launch { settingsStore.update { it.copy(preferredQuality = preference) } }
        }
        // A clip's qualities are separate files, not an HLS ladder: switch to the
        // other file, from where the viewer was.
        if (launch.isClip && _state.value.error == null && playableClip != null) {
            val at = currentPositionMs()
            viewModelScope.launch { play(at) }
        }
    }

    /** A speed picked in the player: applied now and kept for the next video. */
    fun setSpeed(speed: Float) {
        val s = VodSpeed.coerce(speed)
        if (twitchPlayer.ownsVod(owner)) twitchPlayer.setVodSpeed(s)
        _state.update { it.copy(speed = s) }
        viewModelScope.launch { settingsStore.update { it.copy(vodPlaybackSpeed = s) } }
    }

    /** The player's audio levelling button: flips the saved setting, applied live by the app. */
    fun toggleAudioNormalizer() = viewModelScope.launch {
        settingsStore.update { it.copy(audioNormalizer = !it.audioNormalizer) }
    }

    private fun currentPositionMs(): Long =
        runCatching { twitchPlayer.exoPlayer.currentPosition }.getOrDefault(0L).coerceAtLeast(0L)

    /**
     * Where the viewer is now, or null when there is nothing worth saving yet
     * (still loading, or not a VOD). Main thread only, like every player call.
     */
    private fun snapshot(): WatchProgress? {
        // A clip keeps no place and adds nothing to the history.
        if (launch.isClip) return null
        val player = runCatching { twitchPlayer.exoPlayer }.getOrNull() ?: return null
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return null
        val position = player.currentPosition
        if (position <= 0 || !twitchPlayer.ownsVod(owner)) return null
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
        // Teardown lives here, as for live streams: onCleared fires only when
        // the viewer leaves the video, not on rotation or PiP.
        // Only when this video still owns the player: another one (or a stream) may
        // have started since, and clearing here must not stop it.
        if (twitchPlayer.stopIfVodOwner(owner)) backgroundPlayback.onStreamClosed()
        if (twitchPlayer.onGaveUp === gaveUpListener) twitchPlayer.onGaveUp = null
    }

    private companion object {
        const val MAX_FRESH_SESSION_RETRIES = 1
        const val SAVE_EVERY_MS = 10_000L
        const val STOPPED_PLAYING =
            "This video stopped playing. PureTV tried to reconnect but couldn't. Check your connection, then try again."
    }
}
