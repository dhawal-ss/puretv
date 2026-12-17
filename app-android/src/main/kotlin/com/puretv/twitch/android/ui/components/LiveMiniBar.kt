package com.puretv.twitch.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.puretv.twitch.android.player.PlayerSurface
import com.puretv.twitch.android.player.TwitchPlayer
import com.puretv.twitch.android.ui.StreamViewModel
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import kotlin.math.abs
import org.koin.compose.koinInject

/** The mini player's picture, 16:9. */
private val THUMB_WIDTH = 112.dp
private val THUMB_HEIGHT = 63.dp

/**
 * The live stream docked above the tabs while the viewer looks around the app: the video
 * (the same shared player, so nothing reloads), the channel, play and pause, and close.
 * A tap anywhere else on it goes back to the stream.
 *
 * The picture is a SurfaceView, which a rounded clip cannot round, so it sits square in
 * the card's padding. Leaving the app with it up follows the stream screen's rules: the
 * surface reports the Activity stopping to BackgroundPlayback, which pauses or plays on.
 */
@Composable
fun LiveMiniBar(
    viewModel: StreamViewModel,
    login: String,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val state by viewModel.state.collectAsStateWithLifecycle()
    val twitchPlayer = koinInject<TwitchPlayer>()
    var playing by remember { mutableStateOf(twitchPlayer.isPlayingIfBuilt) }
    DisposableEffect(twitchPlayer) {
        val player = twitchPlayer.exoPlayer
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        player.addListener(listener)
        playing = player.isPlaying
        onDispose { player.removeListener(listener) }
    }
    val name = state.channel?.displayName ?: login
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .clip(PureTvTheme.shapes.paneShape)
            .background(c.surfaceHigh)
            .expressiveClickable(
                interaction = interaction,
                onClick = onOpen,
                restRadius = PureTvTheme.shapes.pane,
                pressRadius = PureTvTheme.shapes.pillMorph,
            )
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(modifier = Modifier.width(THUMB_WIDTH).height(THUMB_HEIGHT).background(Color.Black)) {
            PlayerSurface(
                playableUrl = state.playableUrl,
                useController = false,
                // The stream is already playing: this only shows it.
                startsPlayback = false,
                showBuffering = state.playbackError == null,
                bufferingSize = 24.dp,
                modifier = Modifier.width(THUMB_WIDTH).height(THUMB_HEIGHT),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.titleSmall,
                color = c.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    state.playbackError != null -> tr(Str.Stopped)
                    !playing -> tr(Str.Paused)
                    else -> state.streamInfo?.gameName?.ifBlank { null } ?: tr(Str.FilterLive)
                },
                style = PureTvType.data,
                color = c.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ExpressiveIconButton(
            icon = if (playing) ExpressiveIcons.Pause else ExpressiveIcons.Play,
            contentDescription = tr(if (playing) Str.Pause else Str.Play),
            onClick = {
                val player = twitchPlayer.exoPlayer
                if (player.isPlaying) player.pause() else player.play()
            },
        )
        ExpressiveIconButton(
            icon = ExpressiveIcons.Close,
            contentDescription = tr(Str.MiniClose),
            onClick = onClose,
        )
    }
}

/**
 * A downward swipe calls [onMinimise] once the finger lifts past [threshold] (the full
 * player's swipe down to the mini player). Read on the Initial pass, as the brightness and
 * volume swipes are, so it sees touches before the video view; it sits inside them and
 * takes only a swipe they left alone (they win anywhere they apply). Taps, sideways and
 * upward drags pass through untouched.
 */
fun Modifier.swipeDownToMinimise(enabled: Boolean, onMinimise: () -> Unit, threshold: Dp = 56.dp): Modifier =
    if (!enabled) {
        this
    } else {
        composed {
            // The latest callback, without restarting the gesture each time the screen recomposes.
            val latest by rememberUpdatedState(onMinimise)
            pointerInput(threshold) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val slop = viewConfiguration.touchSlop
                    var pan = Offset.Zero
                    var claimed = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } > 1) break
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (claimed) {
                                change.consume()
                                if (pan.y > threshold.toPx()) latest()
                            }
                            break
                        }
                        // Something outside this took the touch first (a brightness or volume swipe).
                        if (!claimed && change.isConsumed) break
                        pan += change.positionChangeIgnoreConsumed()
                        if (!claimed) {
                            when {
                                MinimiseSwipe.claims(pan.x, pan.y, slop) -> claimed = true
                                MinimiseSwipe.rejects(pan.x, pan.y, slop) -> break
                                else -> continue
                            }
                        }
                        // Claimed: the video view underneath gets a cancel, so no tap toggles its controls.
                        change.consume()
                    }
                }
            }
        }
    }

/** When a drag on the full player is the swipe down to the mini player. */
internal object MinimiseSwipe {
    /** Clearly downward: past the touch slop and well more down than sideways. */
    fun claims(dx: Float, dy: Float, slop: Float): Boolean = dy > slop && dy > abs(dx) * 1.5f

    /** Clearly something else: upward, or sideways past the slop. */
    fun rejects(dx: Float, dy: Float, slop: Float): Boolean = dy < -slop || (abs(dx) > slop && abs(dx) * 1.5f >= dy)
}
