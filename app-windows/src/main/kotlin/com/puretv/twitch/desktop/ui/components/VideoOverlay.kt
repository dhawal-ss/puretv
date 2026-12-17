package com.puretv.twitch.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.platform.WindowTransitions
import com.puretv.twitch.desktop.platform.WindowsNative
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import java.awt.Dialog
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.image.BufferedImage
import javax.swing.RootPaneContainer
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Controls that float over the video, the way Twitch's do.
 *
 * The video is a native surface (a child window, or on macOS a heavyweight canvas) that paints above everything Compose draws in the
 * same window, so the player's bars used to live beside the picture: showing them in
 * theater or fullscreen shrank the video and hiding them grew it back, a visible jolt on
 * every mouse move. Here the bars live in a second, see-through window laid exactly over
 * the video. The desktop's compositor blends it over the picture, so the bars fade in and out
 * on top while the video never changes size.
 *
 * The window never takes keyboard focus (the player's keys stay with the main window)
 * and follows the video box as the main window moves or resizes.
 */
object VideoOverlay {
    private val turnedOff = System.getProperty("puretv.videoOverlay") == "false"

    /**
     * Whether the desktop [window] is on can blend a see-through window over the video:
     * Windows (DWM), macOS, and Linux under a compositor (GNOME, KDE, any Wayland session).
     * A bare X11 server reports no per-pixel translucency, and there the bars stay beside
     * the video as before rather than float as a black box. The mini player's glass relies
     * on the same capability. `-Dpuretv.videoOverlay=false` turns it off everywhere.
     */
    fun supportedOn(window: Window): Boolean = !turnedOff && runCatching {
        val device = window.graphicsConfiguration?.device
            ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
        device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)
    }.getOrDefault(false)
}

/** Where a composable sits on screen, in AWT units: what the overlay window lines up with. */
class ScreenAnchor internal constructor() {
    internal var boundsInWindow by mutableStateOf<Rect?>(null)
    internal var density by mutableStateOf(1f)
    internal var windowMoves by mutableIntStateOf(0)

    /** The anchored box on screen, or null before it is laid out or while [window] is hidden. */
    fun screenBounds(window: Window): Rectangle? {
        @Suppress("UNUSED_VARIABLE") val moves = windowMoves // re-read when the window moves
        val r = boundsInWindow ?: return null
        if (!window.isShowing || r.width <= 0f || r.height <= 0f) return null
        val origin: Point = runCatching {
            ((window as? RootPaneContainer)?.contentPane ?: window).locationOnScreen
        }.getOrNull() ?: return null
        val d = density
        val left = floor(r.left / d).toInt()
        val top = floor(r.top / d).toInt()
        return Rectangle(origin.x + left, origin.y + top, ceil(r.right / d).toInt() - left, ceil(r.bottom / d).toInt() - top)
    }
}

/** A [ScreenAnchor] that keeps up with [window] moving (layout changes come through [anchoredBy]). */
@Composable
fun rememberScreenAnchor(window: Window?): ScreenAnchor {
    val anchor = remember { ScreenAnchor() }
    anchor.density = LocalDensity.current.density
    DisposableEffect(window) {
        if (window == null) return@DisposableEffect onDispose {}
        val listener = object : ComponentAdapter() {
            override fun componentMoved(e: ComponentEvent) { anchor.windowMoves++ }
            override fun componentResized(e: ComponentEvent) { anchor.windowMoves++ }
            override fun componentShown(e: ComponentEvent) { anchor.windowMoves++ }
        }
        window.addComponentListener(listener)
        // A fullscreen or mini change holds the overlay still until it settles: look again then.
        val stopWatching = WindowTransitions.onSettled { if (it === window) anchor.windowMoves++ }
        onDispose {
            window.removeComponentListener(listener)
            stopWatching()
        }
    }
    return anchor
}

/** Reports this element's place in the window to [anchor]. */
fun Modifier.anchoredBy(anchor: ScreenAnchor): Modifier = onGloballyPositioned { anchor.boundsInWindow = it.boundsInWindow() }

/**
 * A see-through window over [anchor]'s box in [owner], hosting [content]. Shown while the
 * box is on screen. It never takes focus; mouse input over it goes to [content].
 *
 * [region] narrows it to part of the box (null hides it): the controls step aside for chat
 * floating over the video, so the two windows never overlap.
 */
@Composable
fun VideoOverlayWindow(
    owner: Window,
    anchor: ScreenAnchor,
    region: ((Rectangle) -> Rectangle?)? = null,
    content: @Composable BoxScope.() -> Unit,
) = AnchoredOverlayWindow(
    owner = owner,
    anchor = anchor,
    region = region,
    show = true,
    focusable = false,
    title = tr(Str.OverlayControlsTitle),
    content = content,
)

/**
 * Chat floating over the video: a see-through window over [region] of [anchor]'s box,
 * shown while [show]. Unlike the controls it can take the keyboard, so the composer can be
 * typed in, but it never takes it by itself: showing it, moving it or resizing it leaves
 * the main window active until the viewer clicks into it.
 */
@Composable
fun ChatOverlayWindow(
    owner: Window,
    anchor: ScreenAnchor,
    show: Boolean,
    region: (Rectangle) -> Rectangle?,
    content: @Composable BoxScope.() -> Unit,
) = AnchoredOverlayWindow(
    owner = owner,
    anchor = anchor,
    region = region,
    show = show,
    focusable = true,
    title = tr(Str.OverlayChatTitle),
    content = content,
)

@Composable
private fun AnchoredOverlayWindow(
    owner: Window,
    anchor: ScreenAnchor,
    region: ((Rectangle) -> Rectangle?)?,
    show: Boolean,
    focusable: Boolean,
    title: String,
    content: @Composable BoxScope.() -> Unit,
) {
    val latestRegion = rememberUpdatedState(region)
    // Worked out from the anchor (and whatever the region reads) only when one of them
    // changes: on every recomposition of the screen this read the window's place on
    // screen, which takes AWT's tree lock on the UI thread.
    val bounds = remember(anchor, owner) {
        derivedStateOf {
            val box = anchor.screenBounds(owner) ?: return@derivedStateOf null
            val narrow = latestRegion.value
            if (narrow == null) box else narrow(box)
        }
    }
    val onScreen by remember(bounds) { derivedStateOf { bounds.value != null } }
    // Set while the overlay is kept cloaked through a change of the window under it.
    val heldCloaked = remember { BooleanArray(1) }
    DialogWindow(
        visible = show && onScreen,
        onPreviewKeyEvent = { false },
        onKeyEvent = { false },
        create = {
            ComposeDialog(owner, Dialog.ModalityType.MODELESS).apply {
                isUndecorated = true
                isTransparent = true
                isResizable = false
                // The controls never take the keyboard (the player's keys stay with the main
                // window) and clicking them must not pull activation away from it either.
                // Chat takes it when clicked into, never on its own.
                focusableWindowState = focusable
                isAutoRequestFocus = false
                this.title = title
                bounds.value?.let { setBounds(it) }
            }
        },
        dispose = { it.dispose() },
        update = update@{ dialog ->
            // Read first, every time: this block runs again when what it read changes, and
            // the anchor's nudge when a change settles must reach it. The nudge is read
            // directly: through the derived bounds alone it is lost whenever the box already
            // had its final place before the change settled (equal bounds invalidate
            // nothing), and the overlay would stay cloaked.
            @Suppress("UNUSED_VARIABLE") val settled = anchor.windowMoves
            val b = bounds.value
            // While the window under it goes in or out of fullscreen (or the mini player),
            // the video box passes through several sizes. Following each would resize this
            // see-through window, and its GPU surface, as often: stay cloaked at the old
            // size and take the final bounds once, when the change settles.
            if (WindowTransitions.isMoving(owner)) {
                if (dialog.isShowing && !heldCloaked[0]) {
                    WindowsNative.holdCloaked(dialog)
                    heldCloaked[0] = true
                }
                return@update
            }
            if (b != null && dialog.bounds != b) {
                // A resized see-through window shows its new area undrawn for a frame (a
                // light strip along the video when leaving fullscreen): keep it off screen
                // until Compose has drawn it at the new size. A plain move needs no cover.
                if (heldCloaked[0] || dialog.isShowing && (dialog.width != b.width || dialog.height != b.height)) {
                    WindowsNative.cloakBriefly(dialog)
                }
                dialog.bounds = b
            } else if (heldCloaked[0]) {
                // Back where it was: only the cloak has to come off.
                WindowsNative.cloakBriefly(dialog)
            }
            heldCloaked[0] = false
        },
    ) {
        Box(Modifier.fillMaxSize(), content = content)
    }
}

/** A cursor with nothing in it: fullscreen hides the pointer while the viewer is just watching. */
private val BlankCursor: PointerIcon by lazy {
    PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "blank"))
}

/** Soft show and hide for the floating bars: a short fade with a few dp of travel. */
private fun floatEnter(fromTop: Boolean): EnterTransition =
    fadeIn(tween(PureTvMotion.Medium, easing = PureTvMotion.Decelerate)) +
        if (PureTvMotion.reduced) EnterTransition.None
        else slideInVertically(tween(PureTvMotion.Medium, easing = PureTvMotion.Decelerate)) { (if (fromTop) -1 else 1) * it / 6 }

// Leaving is quicker than arriving: bars that linger after the viewer looked away read as lag.
private fun floatExit(fromTop: Boolean): ExitTransition =
    fadeOut(tween(FLOAT_EXIT_MS, easing = PureTvMotion.Standard)) +
        if (PureTvMotion.reduced) ExitTransition.None
        else slideOutVertically(tween(FLOAT_EXIT_MS, easing = PureTvMotion.Accelerate)) { (if (fromTop) -1 else 1) * it / 8 }

private const val FLOAT_EXIT_MS = 180

/** How long a double click may wait for the first click's play or pause to show before it is undone anyway. */
private const val UNDO_TOGGLE_WAIT_MS = 400L

/** How long playback must stall before the spinner shows: a blip never flashes one. */
private const val BUFFERING_SPINNER_DELAY_MS = 450L

/**
 * What the overlay window shows over the video.
 *
 * Always: a click on the picture plays or pauses (with a brief icon so the click reads),
 * a double click toggles fullscreen, and a spinner while playback is stalled.
 * When [floating]: the top bar and the controls over soft scrims, shown while
 * [controlsVisible] and hidden with the pointer otherwise.
 *
 * [onActivity] runs on any pointer movement over the video; [onHold] reports the pointer
 * resting on the bars, which keeps them up. [onVideoPress] sees a click on the picture
 * first and returns true when it dealt with it (leaving chat, closing a menu), so the
 * click does not also play or pause.
 */
@Composable
fun BoxScope.PlayerOverlayContent(
    floating: Boolean,
    controlsVisible: Boolean,
    buffering: Boolean,
    isPlaying: Boolean,
    onActivity: () -> Unit,
    onHold: (Boolean) -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onVideoPress: () -> Boolean = { false },
    /** The mouse wheel over the video, one call per notch: true for up (louder). Null leaves the wheel alone. */
    onWheel: ((up: Boolean) -> Unit)? = null,
    topBar: @Composable () -> Unit,
    notices: @Composable ColumnScope.() -> Unit,
    controls: @Composable () -> Unit,
) {
    val latestActivity by rememberUpdatedState(onActivity)
    val latestToggle by rememberUpdatedState(onTogglePlayPause)
    val latestFullscreen by rememberUpdatedState(onToggleFullscreen)
    val latestVideoPress by rememberUpdatedState(onVideoPress)
    val latestWheel by rememberUpdatedState(onWheel)
    // The icon that answers a click: which one is decided when the click lands.
    var flashIcon by remember { mutableStateOf<ImageVector?>(null) }
    var flashes by remember { mutableIntStateOf(0) }
    val latestPlaying by rememberUpdatedState(isPlaying)
    val tapScope = rememberCoroutineScope()

    // The picture itself: movement, clicks, double clicks.
    Box(
        Modifier
            .fillMaxSize()
            // Windows passes the mouse through wherever a see-through window is fully clear,
            // so a bare overlay would never hear a click or a move over the video. A tint no
            // eye can see (2/255, as the mini player's glass does) makes all of it hit.
            .background(Color.Black.copy(alpha = 2f / 255f))
            .pointerHoverIcon(if (floating && !controlsVisible) BlankCursor else PointerIcon.Default)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    // A touchpad scrolls in small fractions: add them up to whole notches, so
                    // one swipe is a few steps of volume rather than dozens.
                    var wheel = 0f
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type == PointerEventType.Move || e.type == PointerEventType.Enter) latestActivity()
                        val onWheel = latestWheel
                        if (e.type == PointerEventType.Scroll && onWheel != null) {
                            wheel += e.changes.sumOf { it.scrollDelta.y.toDouble() }.toFloat()
                            while (wheel <= -1f) { wheel += 1f; onWheel(true) }
                            while (wheel >= 1f) { wheel -= 1f; onWheel(false) }
                            e.changes.forEach { it.consume() }
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                // A click plays or pauses at once. Listening for a double click with
                // onDoubleTap would hold every single click back by the double-click
                // timeout, so the second click of a double instead undoes the first one's
                // play or pause and toggles fullscreen.
                var lastTapMs = Long.MIN_VALUE
                var playingBeforeTap = false
                detectTapGestures(
                    onTap = {
                        if (latestVideoPress()) {
                            lastTapMs = Long.MIN_VALUE
                            return@detectTapGestures
                        }
                        val now = System.currentTimeMillis()
                        if (lastTapMs != Long.MIN_VALUE && now - lastTapMs <= viewConfiguration.doubleTapTimeoutMillis) {
                            lastTapMs = Long.MIN_VALUE
                            val wasPlaying = playingBeforeTap
                            // The first click's toggle reaches the player on its own thread; wait
                            // until it shows before toggling back, or both would pause.
                            tapScope.launch {
                                withTimeoutOrNull(UNDO_TOGGLE_WAIT_MS) {
                                    snapshotFlow { latestPlaying }.first { it != wasPlaying }
                                }
                                if (latestPlaying != wasPlaying) latestToggle()
                            }
                            latestFullscreen()
                        } else {
                            lastTapMs = now
                            playingBeforeTap = latestPlaying
                            flashIcon = if (latestPlaying) ExpressiveIcons.Pause else ExpressiveIcons.Play
                            flashes++
                            latestToggle()
                        }
                    },
                )
            },
    )

    ClickFlash(icon = flashIcon, trigger = flashes, modifier = Modifier.align(Alignment.Center))
    BufferingSpinner(buffering = buffering, modifier = Modifier.align(Alignment.Center))

    if (!floating) {
        // The playback menu, notices and the shortcuts list float over the picture in the
        // normal window too: opening one never resizes the video.
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) { notices() }
        return
    }

    val barsHover = remember { MutableInteractionSource() }
    val hovered by barsHover.collectIsHoveredAsState()
    LaunchedEffect(hovered) { onHold(hovered) }

    AnimatedVisibility(
        visible = controlsVisible,
        enter = floatEnter(fromTop = true),
        exit = floatExit(fromTop = true),
        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.72f), 1f to Color.Transparent))
                .hoverable(barsHover),
        ) {
            topBar()
            Spacer(Modifier.height(28.dp))
        }
    }

    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
        // Notices, the playback menu and the shortcuts list sit above the controls and
        // stay up on their own; they are not part of the auto-hiding bars.
        notices()
        AnimatedVisibility(
            visible = controlsVisible,
            enter = floatEnter(fromTop = false),
            exit = floatExit(fromTop = false),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.78f)))
                    .hoverable(barsHover),
            ) {
                Spacer(Modifier.height(36.dp))
                controls()
            }
        }
    }
}

/** A play or pause glyph that swells and fades in the middle of the picture after a click. */
@Composable
private fun ClickFlash(icon: ImageVector?, trigger: Int, modifier: Modifier) {
    if (icon == null || trigger == 0) return
    val progress = remember { Animatable(1f) }
    LaunchedEffect(trigger) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(520, easing = PureTvMotion.Decelerate))
    }
    val c = PureTvTheme.colors
    Box(
        modifier
            .size(76.dp)
            .graphicsLayer {
                val p = progress.value
                alpha = (1f - p) * 0.95f
                val s = if (PureTvMotion.reduced) 1f else 0.85f + 0.35f * p
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = c.onSurface, modifier = Modifier.size(36.dp))
    }
}

/** Twitch-style wait indicator, after a short grace period so a momentary stall shows nothing. */
@Composable
private fun BufferingSpinner(buffering: Boolean, modifier: Modifier) {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(buffering) {
        if (buffering) {
            delay(BUFFERING_SPINNER_DELAY_MS)
            show = true
        } else {
            show = false
        }
    }
    AnimatedVisibility(
        visible = show,
        enter = fadeIn(tween(PureTvMotion.Medium, easing = PureTvMotion.Decelerate)),
        exit = fadeOut(tween(PureTvMotion.Fast, easing = PureTvMotion.Accelerate)),
        modifier = modifier,
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = PureTvTheme.colors.primary, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
        }
    }
}
