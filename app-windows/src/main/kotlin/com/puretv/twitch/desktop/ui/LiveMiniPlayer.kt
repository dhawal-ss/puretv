package com.puretv.twitch.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.material3.Icon
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import com.puretv.twitch.desktop.ui.components.VideoOverlay
import com.puretv.twitch.desktop.ui.components.VideoOverlayWindow
import com.puretv.twitch.desktop.ui.components.anchoredBy
import com.puretv.twitch.desktop.ui.components.rememberScreenAnchor
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.player.SharedVideoView
import com.puretv.twitch.desktop.player.textEntryActive
import com.puretv.twitch.desktop.ui.components.Avatar
import com.puretv.twitch.desktop.ui.components.ExpressiveIconButton
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.expressiveClickable
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The mini player's video, 16:9. */
private val VIDEO_WIDTH = 320.dp
private val VIDEO_HEIGHT = 180.dp

/** The black frame between the card's rounded edge and the square video inside it. */
private val VIDEO_INSET = 6.dp

/**
 * The live stream docked in the corner of the window while the viewer looks around the
 * rest of the app (see LivePlayerHost): the video, and under it a slim bar with the channel,
 * play and pause, back to the stream, and close.
 *
 * A click on the video or the bar goes back to the stream, close stops it. Space plays and
 * pauses it while no text field has the keyboard; Esc is left alone, since there is nothing
 * immersive to leave.
 *
 * The video is a native surface that paints over anything drawn here, so it sits square inside
 * a rounded card (a rounded clip would only round what is under it), and it appears in one
 * step: a native surface can be neither faded nor scaled. Only the bar eases in.
 */
@Composable
internal fun LiveMiniPlayer(
    host: LivePlayerHost<StreamViewModel>,
    session: StreamViewModel,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    sleepWarning: String? = null,
    sleepRunning: Boolean = false,
    onActivity: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val state by session.state.collectAsState()
    // Only what the bar shows: the player reports its position several times a second.
    val status by remember(session) {
        session.playerStatus.map { it.isPlaying to it.isBuffering }.distinctUntilChanged()
    }.collectAsState(initial = session.playerStatus.value.let { it.isPlaying to it.isBuffering })
    val (playing, buffering) = status
    val name = state.channel?.displayName ?: session.login

    val window = LocalAwtWindow.current
    val latestSession by rememberUpdatedState(session)
    val latestOnActivity by rememberUpdatedState(onActivity)
    // As on the stream screen, any key or mouse move in the window counts as the viewer
    // still being there: in the sleep timer's last minute it buys more time.
    NativePointerActivity(enabled = sleepRunning) { latestOnActivity() }
    DisposableEffect(window) {
        var held = false
        val dispatcher = KeyEventDispatcher { e ->
            if (e.id == KeyEvent.KEY_PRESSED && AppWindows.handlesKeys(window)) latestOnActivity()
            if (e.keyCode != KeyEvent.VK_SPACE) return@KeyEventDispatcher false
            if (e.id == KeyEvent.KEY_RELEASED) held = false
            if (e.id != KeyEvent.KEY_PRESSED) return@KeyEventDispatcher false
            val repeat = held
            held = true
            val toggles = MiniPlayerKeys.togglesPlay(
                keyCode = e.keyCode,
                modifiers = e.isControlDown || e.isAltDown || e.isMetaDown || e.isShiftDown,
                isRepeat = repeat,
                typing = textEntryActive(window),
                windowHasKeys = AppWindows.handlesKeys(window),
            )
            if (toggles) latestSession.togglePlayPause()
            toggles
        }
        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        kfm.addKeyEventDispatcher(dispatcher)
        onDispose { kfm.removeKeyEventDispatcher(dispatcher) }
    }

    // The native video swallows the mouse (the player draws into its own child window), so
    // clicks on it are caught by a see-through window laid over it, as the stream screen's are.
    val videoAnchor = rememberScreenAnchor(window)
    val overlay = remember(window) { window != null && VideoOverlay.supportedOn(window) }
    if (overlay && window != null) {
        VideoOverlayWindow(owner = window, anchor = videoAnchor) { MiniVideoClicks(onExpand) }
    }

    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .width(VIDEO_WIDTH + VIDEO_INSET * 2)
            .shadow(12.dp, shape)
            .clip(shape)
            .background(c.surfaceHigh),
    ) {
        Box(
            modifier = Modifier
                .padding(start = VIDEO_INSET, end = VIDEO_INSET, top = VIDEO_INSET)
                .size(VIDEO_WIDTH, VIDEO_HEIGHT)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black)
                .anchoredBy(videoAnchor),
        ) {
            SharedVideoView(
                surface = remember(host) { host.surface() },
                modifier = Modifier.fillMaxSize(),
                onClick = onExpand,
            )
        }
        // The bar fades in under a video that cannot. Only fades: easing its height open grew
        // the card upwards under the native video, which does not follow such a move by itself.
        val bar = remember { MutableTransitionState(false).apply { targetState = true } }
        AnimatedVisibility(visibleState = bar, enter = PureTvMotion.swapEnter()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                    .expressiveClickable(
                        interaction = remember { MutableInteractionSource() },
                        onClick = onExpand,
                        restRadius = 14.dp,
                        hoverRadius = 18.dp,
                        color = Color.Transparent,
                        hoverColor = c.surfaceHighest,
                    )
                    .padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Avatar(displayName = name, imageUrl = state.channel?.profileImageUrl, size = 32)
                Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
                    // The sleep timer's last minute takes the bar's text, in place, so the card
                    // keeps its size (growing it would shift the native video under it).
                    if (sleepWarning != null) {
                        Text(
                            sleepWarning,
                            style = MaterialTheme.typography.labelSmall,
                            color = c.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        return@Column
                    }
                    Text(
                        name,
                        style = MaterialTheme.typography.titleSmall,
                        color = c.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        when {
                            buffering -> tr(Str.Loading)
                            !playing -> tr(Str.Paused)
                            else -> state.streamInfo?.gameName?.ifBlank { null } ?: tr(Str.FilterLive)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = c.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ExpressiveIconButton(
                    icon = if (playing) ExpressiveIcons.Pause else ExpressiveIcons.Play,
                    contentDescription = tr(if (playing) Str.Pause else Str.Play),
                    onClick = { session.togglePlayPause() },
                    boxSize = 40.dp,
                    iconSize = 20.dp,
                )
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Expand,
                    contentDescription = tr(Str.MiniBackToStream),
                    onClick = onExpand,
                    boxSize = 40.dp,
                    iconSize = 18.dp,
                )
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Close,
                    contentDescription = tr(Str.MiniClose),
                    onClick = onClose,
                    boxSize = 40.dp,
                    iconSize = 20.dp,
                )
            }
        }
    }
}

/**
 * What the see-through window over the mini player's video holds: a click anywhere goes back
 * to the stream, and the pointer over it dims the picture a little and shows where it leads.
 * Never fully clear, or the desktop would pass the clicks through to the video below.
 */
@Composable
private fun MiniVideoClicks(onExpand: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scrim by animateFloatAsState(if (hovered) 0.35f else 0f, PureTvMotion.effects(), label = "miniScrim")
    val latest by rememberUpdatedState(onExpand)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrim.coerceAtLeast(2f / 255f)))
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) { detectTapGestures(onTap = { latest() }) },
        contentAlignment = Alignment.Center,
    ) {
        if (scrim > 0f) {
            Icon(
                ExpressiveIcons.Expand,
                contentDescription = tr(Str.MiniBackToStream),
                tint = Color.White.copy(alpha = (scrim / 0.35f).coerceIn(0f, 1f)),
                modifier = Modifier.size(28.dp),
            )
        }
    }
}
