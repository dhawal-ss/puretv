package com.puretv.twitch.desktop.ui

import com.puretv.twitch.desktop.platform.NativeFullscreenExit
import com.puretv.twitch.desktop.platform.SettleWatch
import com.puretv.twitch.desktop.platform.WindowChrome
import com.puretv.twitch.desktop.platform.WindowTransitions
import com.puretv.twitch.desktop.platform.WindowsNative
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import java.awt.Frame
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Toolkit
import java.awt.Window
import javax.swing.SwingUtilities

/** Distance, in px, from a screen edge that counts as a "drag-to-snap" drop. */
private const val SNAP_EDGE_PX = 14

/** The least time between the starts of two fullscreen or mini player changes. */
private const val MIN_TRANSITION_INTERVAL_MS = 300L

/**
 * How long a change may take to settle before the next one goes ahead anyway. The system
 * fullscreen of macOS animates into its own Space for most of a second.
 */
private const val SETTLE_MAX_MS = 1_500L
private const val NATIVE_SETTLE_MAX_MS = 2_500L

/**
 * MINI is the mini player: the window itself shrunk into an always-on-top corner player
 * (see [MiniPlayerController]). It starts only when the viewer asks.
 */
enum class PlayerMode { DEFAULT, THEATER, FULLSCREEN, MINI }

/** Whether going from [from] to [to] moves or resizes the window itself (theater only relays it out). */
internal fun movesWindow(from: PlayerMode, to: PlayerMode): Boolean =
    from != to && (from == PlayerMode.FULLSCREEN || to == PlayerMode.FULLSCREEN || from == PlayerMode.MINI || to == PlayerMode.MINI)

/**
 * Owns window-chrome state (player mode, chat, maximize/minimize/fullscreen).
 *
 * FULLSCREEN on Windows: we deliberately do NOT use `WindowPlacement.Fullscreen`. On an
 * undecorated window that combination drives Windows *exclusive* fullscreen,
 * whose Direct3D surface fights the heavyweight VLC video Canvas and leaves a
 * blank/white screen, most reliably when entered from a maximized window.
 *
 * Instead it is *borderless windowed* fullscreen, done natively in one step each way (see
 * [WindowsNative.enterFullscreen]): the window's placement and styles are saved, the frame
 * styles dropped and the monitor rectangle set with a single SetWindowPos; leaving gives the
 * styles back and the saved placement (maximized or not, and the size it un-maximizes to)
 * with a single SetWindowPlacement. Compose's [WindowState] is never told a size or a
 * place for this; it follows the window, as it does for any other move.
 *
 * On macOS and Linux the window has the system's frame, so fullscreen is the system's
 * (`WindowPlacement.Fullscreen`, see [WindowChrome.nativeFullscreen]); when the OS ends it
 * on its own, [onPlacementChanged] brings the player back to its normal layout.
 *
 * Every change that moves the window goes through a [TransitionGate]: one at a time, the
 * last request wins, and never faster than [MIN_TRANSITION_INTERVAL_MS]. Each one resizes
 * several GPU surfaces at once (the window's, the video's with RTX Video in it, the
 * controls window over the video), and a burst of them (a held F, a stuck key, quick
 * double clicks) is what took a whole PC down. A change counts as done once the window
 * has held still (see [SettleWatch]).
 */
class AppShellController(
    private val windowState: WindowState,
    private val window: Window,
    // Chat open or closed as it was left last time, and told when it changes so it is kept.
    initialChatOpen: Boolean = true,
    private val onChatOpenChanged: (Boolean) -> Unit = {},
) {

    private var playerModeState by mutableStateOf(PlayerMode.DEFAULT)
    val playerMode: PlayerMode get() = playerModeState

    private var isChatOpenState by mutableStateOf(initialChatOpen)
    val isChatOpen: Boolean get() = isChatOpenState

    /** Pre-fullscreen geometry, captured on entry and replayed on exit (macOS, Linux, and Windows' fallback). */
    private data class FullscreenRestore(
        val placement: WindowPlacement,
        val position: WindowPosition,
        val size: androidx.compose.ui.unit.DpSize,
    )

    private var fullscreenRestore: FullscreenRestore? = null

    // Snapping or maximizing the mini window (Win+Up) ends mini mode rather than fight it.
    private val miniPlayer = MiniPlayerController(
        window,
        onMaximized = { SwingUtilities.invokeLater { exitMini() } },
        onVideoDoubleClick = { exitMini() },
        onVideoActivity = { miniActivity() },
    )

    /** The geometry to give back when the mini player closes (the window before it, or before fullscreen). */
    private var miniRestore: FullscreenRestore? = null

    /** On Windows: where the window was before the mini player, as Windows keeps it (see [WindowsNative.SavedPlacement]). */
    private var miniNative: WindowsNative.SavedPlacement? = null

    private val nativeExit = NativeFullscreenExit()

    private val gate = TransitionGate<PlayerMode>(MIN_TRANSITION_INTERVAL_MS, ::movesWindow)

    // What the running change is called in timing.log, and what the OS must show for it to count as done.
    private var transitionName = ""
    private var nativeTarget: WindowPlacement? = null

    private val settle = SettleWatch(
        window,
        maxMs = if (WindowChrome.nativeFullscreen()) NATIVE_SETTLE_MAX_MS else SETTLE_MAX_MS,
        reached = { nativeTarget?.let { target -> placementReached(target) } ?: true },
        onSettled = ::settled,
    )

    private val deferred = javax.swing.Timer(0) { gate.takeDue()?.let(::setPlayerMode) }.apply { isRepeats = false }

    private fun placementReached(target: WindowPlacement): Boolean =
        if (target == WindowPlacement.Fullscreen) windowState.placement == WindowPlacement.Fullscreen
        else windowState.placement != WindowPlacement.Fullscreen

    /** Fed every window placement (see App): follows the OS leaving its fullscreen. */
    fun onPlacementChanged(placement: WindowPlacement) {
        if (!WindowChrome.nativeFullscreen()) return
        if (nativeExit.left(playerModeState == PlayerMode.FULLSCREEN, placement)) {
            // The OS already put the window back; only the player's layout follows.
            fullscreenRestore = null
            playerModeState = PlayerMode.DEFAULT
            WindowTransitions.setHeld(window, false)
        }
    }

    fun setPlayerMode(mode: PlayerMode) {
        val previous = playerModeState
        // From the mini player the only ways on are back to the normal window or staying put.
        if (previous == PlayerMode.MINI && mode != PlayerMode.MINI && mode != PlayerMode.DEFAULT) return
        // A hidden window (gone to the tray) has nothing to animate or wait for: put it straight.
        if (!window.isShowing) {
            abandonTransition()
            apply(previous, mode)
            return
        }
        when (val decision = gate.request(mode, previous, System.currentTimeMillis())) {
            TransitionGate.Decision.Apply -> apply(previous, mode)
            is TransitionGate.Decision.Deferred -> {
                deferred.initialDelay = decision.delayMs.toInt().coerceAtLeast(1)
                deferred.restart()
            }
            TransitionGate.Decision.Queued, TransitionGate.Decision.Ignored -> Unit
        }
    }

    /** Fullscreen on or off, against what was asked for last (a change still on its way included). */
    fun toggleFullscreen() {
        val heading = gate.pending ?: playerModeState
        setPlayerMode(if (heading == PlayerMode.FULLSCREEN) PlayerMode.DEFAULT else PlayerMode.FULLSCREEN)
    }

    private fun apply(previous: PlayerMode, mode: PlayerMode) {
        if (previous == mode) return
        val moves = movesWindow(previous, mode) && window.isShowing
        playerModeState = mode
        WindowTransitions.setHeld(window, mode == PlayerMode.FULLSCREEN || mode == PlayerMode.MINI)
        if (moves) {
            transitionName = when {
                mode == PlayerMode.FULLSCREEN -> "fs.enter"
                previous == PlayerMode.FULLSCREEN && mode == PlayerMode.MINI -> "fs.exit.mini"
                previous == PlayerMode.FULLSCREEN -> "fs.exit"
                mode == PlayerMode.MINI -> "mini.enter"
                else -> "mini.exit"
            }
            nativeTarget = null
            WindowTransitions.begin(window, transitionName)
        }
        when {
            // Fullscreen straight into mini: the window to come back to is the one from
            // before fullscreen, so hand that over instead of restoring it only to shrink it.
            mode == PlayerMode.MINI && previous == PlayerMode.FULLSCREEN -> {
                leaveFullscreenForMini()
                enterMini()
            }
            mode == PlayerMode.FULLSCREEN && previous != PlayerMode.FULLSCREEN -> enterFullscreen()
            mode != PlayerMode.FULLSCREEN && previous == PlayerMode.FULLSCREEN -> exitFullscreen()
            mode == PlayerMode.MINI && previous != PlayerMode.MINI -> {
                miniNative = WindowsNative.placementOf(window)
                miniRestore = if (miniNative == null) currentGeometry() else null
                enterMini()
            }
            mode != PlayerMode.MINI && previous == PlayerMode.MINI -> leaveMiniWindow()
        }
        if (moves) {
            WindowTransitions.nativeDone(window, transitionName)
            settle.start()
        }
    }

    /** The running change is done: let everything that waited act, then take the next request. */
    private fun settled() {
        WindowTransitions.end(window, transitionName)
        nativeTarget = null
        gate.settled(playerModeState)?.let(::setPlayerMode)
    }

    private fun abandonTransition() {
        settle.cancel()
        deferred.stop()
        gate.reset()
        nativeTarget = null
        WindowTransitions.end(window, transitionName)
    }

    // A window never moved by the user can still be at PlatformDefault; read where it
    // really is, so restoring puts it back there instead of somewhere new.
    private fun currentGeometry() = FullscreenRestore(
        placement = windowState.placement,
        position = if (windowState.position.isSpecified) windowState.position else WindowPosition(window.x.dp, window.y.dp),
        size = windowState.size,
    )

    private fun enterMini() {
        if (window is Frame && window.extendedState and Frame.MAXIMIZED_BOTH != 0) {
            // Leaving maximized for the corner: no restore animation on the way.
            WindowsNative.suppressTransitions(window)
        }
        windowState.placement = WindowPlacement.Floating
        (window as? Frame)?.extendedState = Frame.NORMAL
        miniPlayer.enter()
    }

    private fun leaveMiniWindow() {
        miniPlayer.exit()
        val native = miniNative
        miniNative = null
        if (native != null) {
            WindowsNative.suppressTransitions(window)
            if (WindowsNative.restorePlacement(window, native)) {
                // Hidden, the placement only moved it; it shows maximized when it comes back.
                if (!window.isShowing) windowState.placement = if (native.maximized) WindowPlacement.Maximized else WindowPlacement.Floating
                return
            }
        }
        val restore = miniRestore ?: return
        miniRestore = null
        (window as? Frame)?.extendedState = Frame.NORMAL
        windowState.position = restore.position
        windowState.size = restore.size
        windowState.placement = restore.placement
    }

    /** Fullscreen handing the window to the mini player: what fullscreen saved becomes what mini restores. */
    private fun leaveFullscreenForMini() {
        if (WindowChrome.nativeFullscreen()) {
            miniRestore = fullscreenRestore
            fullscreenRestore = null
            windowState.placement = WindowPlacement.Floating
            return
        }
        val saved = WindowsNative.exitFullscreen(window, restore = false)
        if (saved != null) {
            miniNative = saved
            miniRestore = null
        } else {
            miniRestore = fullscreenRestore
            miniNative = null
        }
        fullscreenRestore = null
    }

    /** Back to the normal window if the mini player is up; anything else is left alone. */
    fun exitMini() {
        if (playerModeState == PlayerMode.MINI) setPlayerMode(PlayerMode.DEFAULT)
    }

    /** The mini strip moves the window by hand; the controller does the moving. */
    fun startMiniDrag() = miniPlayer.startDrag()
    fun dragMiniTo() = miniPlayer.dragTo()
    fun endMiniDrag() = miniPlayer.settle()

    /** Set by the stream screen: the viewer moved the pointer over the mini player's video. */
    var miniActivity: () -> Unit = {}

    private fun enterFullscreen() {
        // macOS and Linux: the system's fullscreen, which hides their window frame too.
        if (WindowChrome.nativeFullscreen()) {
            fullscreenRestore = currentGeometry()
            nativeTarget = WindowPlacement.Fullscreen
            windowState.placement = WindowPlacement.Fullscreen
            return
        }
        // No animation in between: the switch is a single frame.
        WindowsNative.suppressTransitions(window)
        if (WindowsNative.enterFullscreen(window) != null) return
        // The native step failed: stretch the frame the AWT way, and put it back the same way.
        fullscreenRestore = currentGeometry()
        windowState.placement = WindowPlacement.Floating
        (window as? Frame)?.let { frame ->
            frame.extendedState = Frame.NORMAL
            frame.bounds = frame.graphicsConfiguration.bounds
        }
    }

    private fun exitFullscreen() {
        if (WindowChrome.nativeFullscreen()) {
            val restore = fullscreenRestore ?: return
            fullscreenRestore = null
            // The system puts the window back where it was; sizing it mid-transition fights that.
            nativeTarget = restore.placement
            windowState.placement = restore.placement
            return
        }
        // Coming back to a maximized window is a maximize, which Windows animates from the
        // fullscreen bounds: keep it to one frame, as on the way in.
        WindowsNative.suppressTransitions(window)
        val saved = WindowsNative.exitFullscreen(window)
        if (saved != null) {
            // Hidden (gone to the tray), the placement only moved it; it shows maximized later.
            if (!window.isShowing) windowState.placement = if (saved.maximized) WindowPlacement.Maximized else WindowPlacement.Floating
            return
        }
        val restore = fullscreenRestore ?: return
        fullscreenRestore = null
        (window as? Frame)?.extendedState = Frame.NORMAL
        windowState.position = restore.position
        windowState.size = restore.size
        windowState.placement = restore.placement
    }

    fun toggleChat() {
        isChatOpenState = !isChatOpenState
        onChatOpenChanged(isChatOpenState)
    }

    fun exitImmersive() {
        // Also drops a fullscreen still waiting its turn.
        if (playerMode != PlayerMode.DEFAULT || gate.pending != null) setPlayerMode(PlayerMode.DEFAULT)
    }

    val isImmersive: Boolean get() = playerMode != PlayerMode.DEFAULT

    // Window chrome helpers used by the custom title bar
    fun minimize() { windowState.isMinimized = true }

    fun toggleMaximize() {
        windowState.placement = if (windowState.placement == WindowPlacement.Maximized) {
            WindowPlacement.Floating
        } else {
            WindowPlacement.Maximized
        }
    }

    val isMaximized: Boolean get() = windowState.placement == WindowPlacement.Maximized

    /**
     * DIY Aero Snap, invoked when a title-bar drag is released near a screen edge.
     * Windows' own snap engine never engages for our synthesized (HTCAPTION) move
     * loop, so we replicate the essentials ourselves:
     *   - top edge    → maximize (fill the work area, taskbar visible)
     *   - left edge   → left half
     *   - right edge  → right half
     * [cursor] is the screen-space drop point. No-op when it isn't at an edge.
     */
    fun snapForDrop(cursor: Point) {
        val frame = window as? Frame ?: return
        val gc = screenContaining(cursor) ?: frame.graphicsConfiguration ?: return
        val b = gc.bounds
        when {
            cursor.y <= b.y + SNAP_EDGE_PX -> windowState.placement = WindowPlacement.Maximized
            cursor.x <= b.x + SNAP_EDGE_PX -> tileHalf(frame, gc, left = true)
            cursor.x >= b.x + b.width - SNAP_EDGE_PX -> tileHalf(frame, gc, left = false)
        }
    }

    private fun screenContaining(p: Point): GraphicsConfiguration? =
        GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            .map { it.defaultConfiguration }
            .firstOrNull { it.bounds.contains(p) }

    /** Tiles [frame] to the left or right half of [gc]'s work area (taskbar-aware). */
    private fun tileHalf(frame: Frame, gc: GraphicsConfiguration, left: Boolean) {
        val b = gc.bounds
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
        val wx = b.x + insets.left
        val wy = b.y + insets.top
        val ww = b.width - insets.left - insets.right
        val wh = b.height - insets.top - insets.bottom
        val halfW = ww / 2
        // Leave any maximized state first, then place the floating half-window.
        frame.extendedState = Frame.NORMAL
        windowState.placement = WindowPlacement.Floating
        frame.setBounds(if (left) wx else wx + halfW, wy, halfW, wh)
    }
}

val LocalAppShell = compositionLocalOf<AppShellController> {
    error("LocalAppShell not provided")
}

@Composable
fun rememberAppShellController(
    windowState: WindowState,
    window: Window,
    initialChatOpen: Boolean = true,
    onChatOpenChanged: (Boolean) -> Unit = {},
): AppShellController =
    remember(windowState, window) { AppShellController(windowState, window, initialChatOpen, onChatOpenChanged) }
