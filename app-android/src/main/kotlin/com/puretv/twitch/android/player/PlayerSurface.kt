package com.puretv.twitch.android.player

import android.annotation.SuppressLint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.puretv.twitch.android.ui.theme.LocalReducedMotion
import com.puretv.twitch.android.ui.theme.PureTvMotion
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

/**
 * SECTION 06.3: Compose host for the [TwitchPlayer]/ExoPlayer surface.
 * Wrapped in [AndroidView] since Media3's `PlayerView` has no Compose-native
 * equivalent yet.
 *
 * The ExoPlayer instance is a Koin singleton shared across navigation so PiP
 * and background play keep the same session. Teardown (stop + clearMediaItems)
 * lives in `StreamViewModel.onCleared`, NOT here, because this surface leaves
 * composition on rotation and PiP branch switches too, and stopping there would
 * re-buffer playback on every rotation. onCleared fires only on a real
 * back-stack pop, i.e. truly leaving the stream.
 *
 * This surface only reports the Activity's stop/resume to [BackgroundPlayback],
 * which decides whether leaving pauses (background play off, no PiP) or keeps
 * playing under the media notification (background play on).
 */
@OptIn(UnstableApi::class)
@SuppressLint("ClickableViewAccessibility")
@Composable
fun PlayerSurface(
    playableUrl: String?,
    useController: Boolean = true,
    // AspectRatioFrameLayout.RESIZE_MODE_*: FIT letterboxes to preserve aspect;
    // ZOOM crops-to-fill so a 16:9 stream covers a taller phone screen (and the
    // camera cutout) with no black bars.
    resizeMode: Int = AspectRatioFrameLayout.RESIZE_MODE_FIT,
    // Fired on a double-tap of the video (used to toggle fill/fit in fullscreen).
    onDoubleTap: (() -> Unit)? = null,
    // Reports the player controller's show/hide so overlay chrome (back button,
    // pills, badges) can auto-hide in sync instead of persisting over the video.
    onControlsVisibilityChanged: ((Boolean) -> Unit)? = null,
    // Title, channel and artwork for the media notification and lock screen.
    metadata: MediaMetadata = MediaMetadata.EMPTY,
    // Settings > Low latency, applied when a new stream starts.
    lowLatency: Boolean = false,
    // The stream view model's claim on the shared player (see PlayOwnership).
    ticket: TwitchPlayer.PlayTicket? = null,
    modifier: Modifier = Modifier,
    // False when the caller already started [playableUrl] itself: a VOD is
    // played by its view model through TwitchPlayer.playVod, never playUrl.
    startsPlayback: Boolean = true,
    // The buffering ring over the picture. Off while the caller shows an error
    // in its place.
    showBuffering: Boolean = true,
    // The ring's diameter: big enough to circle the play button in the full
    // player, small in the PiP window.
    bufferingSize: Dp = 80.dp,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val twitchPlayer = koinInject<TwitchPlayer>()
    val backgroundPlayback = koinInject<BackgroundPlayback>()
    val currentMetadata by rememberUpdatedState(metadata)
    val currentLowLatency by rememberUpdatedState(lowLatency)

    // Keep live handles to the latest callbacks so the listeners installed once in
    // factory{} always call the current ones (fullscreen/state changes).
    val currentOnDoubleTap by rememberUpdatedState(onDoubleTap)
    val currentOnControlsVis by rememberUpdatedState(onControlsVisibilityChanged)

    LaunchedEffect(playableUrl) {
        val url = playableUrl ?: return@LaunchedEffect
        val player = twitchPlayer.exoPlayer
        // Idempotent: if the player is already on this URL (e.g. the surface just
        // re-mounted after a rotation or PiP branch switch), do not re-prepare, or
        // playback would needlessly re-buffer. Only a genuinely new URL prepares
        // (which also resets the transient-error retry budget for the new stream).
        val currentUri = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (startsPlayback && currentUri != url) {
            twitchPlayer.playUrl(url, currentMetadata, currentLowLatency, ticket)
        }
        // Still in the foreground here, which is the only place Android 12+ lets
        // the foreground service start. No-op when background play is off.
        backgroundPlayback.startService()
    }

    val sharedPlayer = twitchPlayer.exoPlayer

    // Issue #42: keep the display awake while the video is meant to be playing,
    // as every video app does, so a short system screen timeout does not blank a
    // stream nobody is touching. Held through buffering too (a stall would
    // otherwise let the screen go dark mid-stream); released on pause, error or
    // end so the normal timeout applies again. It is set on the PlayerView, so
    // Android drops it on its own once the video leaves the screen.
    var keepScreenOn by remember { mutableStateOf(shouldKeepScreenOn(sharedPlayer)) }
    // Waiting on the network while meant to be playing (see isStalled).
    var stalled by remember { mutableStateOf(isStalled(sharedPlayer)) }
    // Whether this surface has shown a picture yet. Until it has, a black veil
    // covers it; the veil then fades, so the stream eases in rather than cutting
    // from black. Remembered per surface: the watch screens keep one surface
    // through rotation and fullscreen, so this only resets when a stream opens.
    var framed by remember { mutableStateOf(false) }

    // Playback can restart without a lifecycle event: Stop in the notification
    // shade tears the session down without pausing the Activity, then a tap on
    // play would run with no notification behind it and keep going unseen once
    // the viewer leaves. Re-raise the session whenever playback actually starts;
    // startService is idempotent and gated on the setting. The same listener
    // keeps [keepScreenOn] in step with the player.
    DisposableEffect(sharedPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) backgroundPlayback.startService()
            }

            override fun onRenderedFirstFrame() {
                framed = true
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                    keepScreenOn = shouldKeepScreenOn(player)
                }
                if (events.containsAny(
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_PLAYER_ERROR,
                    )
                ) {
                    stalled = isStalled(player)
                }
            }
        }
        sharedPlayer.addListener(listener)
        keepScreenOn = shouldKeepScreenOn(sharedPlayer)
        stalled = isStalled(sharedPlayer)
        onDispose { sharedPlayer.removeListener(listener) }
    }

    // Leaving the app pauses only when background play is off and no PiP window
    // is showing the video; coming back resumes only a pause we made ourselves.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    val activity = context as? android.app.Activity
                    backgroundPlayback.onAppStopped(
                        inPip = activity?.isInPictureInPictureMode == true,
                        changingConfigurations = activity?.isChangingConfigurations == true,
                    )
                }
                Lifecycle.Event.ON_RESUME -> backgroundPlayback.onAppResumed()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // A picture that never comes (audio only, or a stall right at the start)
    // must not keep the veil up for good: by then the black behind it is the
    // player's own, so lifting it changes nothing on screen.
    LaunchedEffect(playableUrl) {
        if (playableUrl == null) return@LaunchedEffect
        delay(VEIL_TIMEOUT_MS)
        framed = true
    }

    // Black whatever the theme: the area behind and around the video, the
    // letterbox bars included, never shows a surface colour while the stream
    // starts, resizes or rotates.
    Box(modifier = modifier.background(Color.Black)) {
        if (playableUrl != null) {
            VideoView(
                context = context,
                twitchPlayer = twitchPlayer,
                useController = useController,
                resizeMode = resizeMode,
                keepScreenOn = keepScreenOn,
                onDoubleTap = { currentOnDoubleTap?.invoke() },
                onControlsVisibilityChanged = { currentOnControlsVis?.invoke(it) },
            )
        }

        val reduced = LocalReducedMotion.current
        // Read in the layer, not here: reading it in composition re-ran this whole
        // surface, AndroidView update included, on every frame of the fade.
        val veil = animateFloatAsState(
            targetValue = if (framed) 0f else 1f,
            animationSpec = tween(if (reduced) 0 else PureTvMotion.FirstFrameFadeMs, easing = PureTvMotion.Standard),
            label = "firstFrameVeil",
        )
        val veiled by remember { derivedStateOf { veil.value > 0f } }
        if (veiled) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = veil.value }.background(Color.Black))
        }

        PlayerBufferingIndicator(
            active = showBuffering && (playableUrl == null || stalled),
            size = bufferingSize,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

/** Media3's PlayerView, hosted in Compose and bound to the shared player. */
@OptIn(UnstableApi::class)
@SuppressLint("ClickableViewAccessibility")
@Composable
private fun VideoView(
    context: android.content.Context,
    twitchPlayer: TwitchPlayer,
    useController: Boolean,
    resizeMode: Int,
    keepScreenOn: Boolean,
    onDoubleTap: () -> Unit,
    onControlsVisibilityChanged: (Boolean) -> Unit,
) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            PlayerView(context).apply {
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                this.useController = useController
                this.resizeMode = resizeMode
                player = twitchPlayer.exoPlayer

                // Auto-hide the controls ~3s after they are shown (default is longer),
                // and mirror their show/hide to the Compose overlay chrome so the
                // pills fade out with the controller instead of persisting.
                controllerShowTimeoutMs = 3_000
                setControllerVisibilityListener(
                    PlayerView.ControllerVisibilityListener { visibility ->
                        onControlsVisibilityChanged(visibility == View.VISIBLE)
                    },
                )

                // Observe touches for a double-tap without stealing single taps:
                // the listener returns false so the PlayerView still handles the
                // single tap (show/hide its controller), while the detector fires
                // onDoubleTap out of band. The caller's callback reads its current
                // handler live, so the fullscreen-gated one is always used.
                val detector = GestureDetector(
                    context,
                    object : GestureDetector.SimpleOnGestureListener() {
                        override fun onDoubleTap(e: MotionEvent): Boolean {
                            onDoubleTap()
                            return true
                        }
                    },
                )
                setOnTouchListener { _, event ->
                    detector.onTouchEvent(event)
                    false
                }
            }
        },
        // The player is an app-wide singleton, and a PlayerView only unhooks its
        // listeners (and its Activity) from the player in setPlayer. Without this
        // every PiP switch and stream open left the old view attached.
        // Safe even if the new view is already attached: the player only clears
        // a surface that is still its current one.
        onRelease = { view -> view.player = null },
        update = { view ->
            view.player = twitchPlayer.exoPlayer
            view.keepScreenOn = keepScreenOn
            // Hide the controller in PiP (the tiny window should be video only).
            view.useController = useController
            view.resizeMode = resizeMode
        },
    )
}

/**
 * A thin ring over the picture while the stream is loading or has stalled. It
 * waits [PureTvMotion.LoadingDelayMs] before showing, so a short hiccup never
 * flashes it, then fades in; it fades out as soon as playback moves again. The
 * faint dark track keeps it readable over a bright frozen frame. It is composed
 * only while shown, so its spin never runs alongside playing video.
 */
@Composable
private fun PlayerBufferingIndicator(active: Boolean, size: Dp, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (active) {
            delay(PureTvMotion.LoadingDelayMs)
            shown = true
        } else {
            shown = false
        }
    }
    AnimatedVisibility(
        visible = shown,
        enter = PureTvMotion.LoadingEnter,
        exit = PureTvMotion.LoadingExit,
        modifier = modifier,
    ) {
        CircularProgressIndicator(
            color = Color.White.copy(alpha = 0.9f),
            trackColor = Color.Black.copy(alpha = 0.35f),
            strokeWidth = if (size < 48.dp) 2.5.dp else 3.dp,
            modifier = Modifier.size(size),
        )
    }
}

/**
 * Whether the viewer is waiting on the network: playback is wanted and the
 * player is buffering, or is between automatic retries after a load error.
 */
private fun isStalled(player: Player): Boolean =
    player.playWhenReady && (
        player.playbackState == Player.STATE_BUFFERING ||
            (player.playbackState == Player.STATE_IDLE && player.playerError != null)
        )

/** How long the black veil waits for a first frame before lifting anyway. */
private const val VEIL_TIMEOUT_MS = 1_500L

private fun shouldKeepScreenOn(player: Player): Boolean =
    shouldKeepScreenOn(player.playWhenReady, player.playbackState)

/**
 * Whether the screen should stay on: the viewer has asked to play and the player
 * is either playing or buffering toward it. Paused, failed (IDLE) and finished
 * (ENDED) all let the device's own screen timeout apply.
 */
internal fun shouldKeepScreenOn(playWhenReady: Boolean, playbackState: Int): Boolean =
    playWhenReady && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)
