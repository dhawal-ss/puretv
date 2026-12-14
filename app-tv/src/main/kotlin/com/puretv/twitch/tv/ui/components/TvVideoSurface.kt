package com.puretv.twitch.tv.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.puretv.twitch.tv.player.TvPlayer
import com.puretv.twitch.tv.ui.theme.LocalReducedMotion
import com.puretv.twitch.tv.ui.theme.PureTvTvMotion
import kotlinx.coroutines.delay

/**
 * The video, as both TV players show it: Media3's PlayerView on black, with
 * no controller and no focus (the screen's root owns every remote key).
 *
 * Two things soften what used to cut:
 *  - Each stream (a channel flip included, through [streamKey]) fades up out of
 *    black when its first frame lands, instead of popping in.
 *  - A thin ring shows while the stream loads or stalls. It waits a moment, so a
 *    short hiccup never flashes it, fades in and out, and is composed only while
 *    shown, so its spin never runs alongside playing video.
 */
@UnstableApi
@Composable
fun TvVideoSurface(
    tvPlayer: TvPlayer,
    playableUrl: String?,
    streamKey: Any?,
    modifier: Modifier = Modifier,
    showBuffering: Boolean = true,
) {
    val context = LocalContext.current
    val player = tvPlayer.exoPlayer
    var stalled by remember { mutableStateOf(isStalled(player)) }
    var framed by remember { mutableStateOf(false) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                framed = true
            }

            override fun onEvents(player: Player, events: Player.Events) {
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
        player.addListener(listener)
        stalled = isStalled(player)
        onDispose { player.removeListener(listener) }
    }

    // A new stream starts behind the veil. If no picture comes (audio only, a
    // long stall), the veil lifts anyway: the black under it is the same.
    LaunchedEffect(streamKey, playableUrl != null) {
        framed = false
        if (playableUrl == null) return@LaunchedEffect
        delay(VEIL_TIMEOUT_MS)
        framed = true
    }

    Box(modifier = modifier.background(Color.Black)) {
        if (playableUrl != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = {
                    PlayerView(context).apply {
                        useController = false
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        this.player = tvPlayer.exoPlayer
                        // The player surface must never take D-pad focus: the root
                        // Box owns every remote key via onKeyEvent (incl. BACK). If
                        // PlayerView grabbed focus, key events would bypass that
                        // handler and BACK/quality/chat would stop responding.
                        isFocusable = false
                        isFocusableInTouchMode = false
                        descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    }
                },
                // The player is an app-wide singleton, and a PlayerView only unhooks
                // its listeners (and its Activity) in setPlayer: without this every
                // stream opened left its view attached to the player for good.
                onRelease = { view -> view.player = null },
                update = { view -> view.player = tvPlayer.exoPlayer },
            )
        }

        val reduced = LocalReducedMotion.current
        // Read in the layer, not here: reading it in composition re-ran this whole
        // surface, AndroidView update included, on every frame of the fade.
        val veil = animateFloatAsState(
            targetValue = if (framed) 0f else 1f,
            // Back to black at once for a new stream; up out of it gently.
            animationSpec = if (!framed || reduced) snap() else tween(PureTvTvMotion.FirstFrameFadeMs, easing = PureTvTvMotion.Standard),
            label = "tvFirstFrameVeil",
        )
        val veiled by remember { derivedStateOf { veil.value > 0f } }
        if (veiled) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = veil.value }.background(Color.Black))
        }

        TvBufferingIndicator(
            active = showBuffering && (playableUrl == null || stalled),
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

/** The ring itself, shown after [PureTvTvMotion.LoadingDelayMs] of [active]. */
@Composable
private fun TvBufferingIndicator(active: Boolean, modifier: Modifier = Modifier, size: Dp = 72.dp) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (active) {
            delay(PureTvTvMotion.LoadingDelayMs)
            shown = true
        } else {
            shown = false
        }
    }
    AnimatedVisibility(
        visible = shown,
        enter = PureTvTvMotion.LoadingEnter,
        exit = PureTvTvMotion.LoadingExit,
        modifier = modifier,
    ) {
        // The arc is drawn once and turned in a graphics layer, so each frame of
        // the spin is a matrix change, not a redraw (a Fire TV stick has one
        // slow core). With animations off it holds still.
        val reduced = LocalReducedMotion.current
        val spin = if (reduced) {
            null
        } else {
            rememberInfiniteTransition(label = "tvBuffering").animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(tween(SPIN_MS, easing = LinearEasing)),
                label = "tvBufferingSpin",
            )
        }
        Canvas(Modifier.size(size).graphicsLayer { rotationZ = spin?.value ?: 0f }) {
            val stroke = 4.dp.toPx()
            val inset = stroke / 2f
            val arcSize = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke)
            val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
            drawArc(Color.Black.copy(alpha = 0.35f), 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            drawArc(Color.White.copy(alpha = 0.9f), -90f, 110f, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
    }
}

/** Waiting on the network: playback is wanted and the player is buffering or between retries. */
private fun isStalled(player: Player): Boolean =
    player.playWhenReady && (
        player.playbackState == Player.STATE_BUFFERING ||
            (player.playbackState == Player.STATE_IDLE && player.playerError != null)
        )

private const val VEIL_TIMEOUT_MS = 1_500L
private const val SPIN_MS = 900
