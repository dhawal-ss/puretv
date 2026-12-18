package com.puretv.twitch.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.puretv.twitch.core.adblock.AdBlockStatus
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.platform.NativeFullscreenExit
import com.puretv.twitch.desktop.platform.SettleWatch
import com.puretv.twitch.desktop.platform.ShortcutKey
import com.puretv.twitch.desktop.platform.WindowChrome
import com.puretv.twitch.desktop.platform.WindowTransitions
import com.puretv.twitch.desktop.platform.WindowsNative
import com.puretv.twitch.desktop.player.VlcPlayerView
import com.puretv.twitch.desktop.ui.components.AdBlockPill
import com.puretv.twitch.desktop.ui.components.Avatar
import com.puretv.twitch.desktop.ui.components.ExpressiveIconButton
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.ExpressiveSlider
import com.puretv.twitch.desktop.ui.components.VodTransportRow
import com.puretv.twitch.desktop.ui.theme.PureTvDesktopTheme
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.ShapeIntensity
import com.puretv.twitch.desktop.ui.theme.ThemeVariant
import java.awt.Dimension
import java.awt.Frame
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.KeyEvent
import javax.swing.SwingUtilities
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.koin.core.Koin

private val VIDEO_FRAME = 2.dp

/** How long after the last move or resize a popped-out window's place is written to disk. */
private const val FLUSH_DELAY_MS = 800

/**
 * The windows of the tiles that were popped out of the multi-stream grid, one OS window per
 * tile. Called from the application, outside the main window, so they stay up when the main
 * window goes to another screen. [visible] follows the main window; hiding it to the tray
 * ends the session (App), so they close with it. [frontRequests] counts requests to bring
 * everything forward (a second launch, the tray's Open PureTV).
 *
 * Each window plays the tile's own [com.puretv.twitch.desktop.player.VlcPlayer], which is
 * not recreated: only the video surface moves, and the stream rebuffers for a second or two.
 */
@Composable
fun PoppedStreamWindows(koin: Koin, visible: Boolean, frontRequests: Int, icon: Painter?) {
    val session = remember { koin.get<MultiSession>() }
    val host by session.current.collectAsState()
    val settings by remember { koin.get<DesktopSettingsStore>() }.settings.collectAsState()

    // The timer ends the whole session, popped-out windows included, even when the main
    // window is on a screen that does not watch it.
    LaunchedEffect(session.sleep.ui.running) {
        while (session.sleep.ui.running) {
            delay(1_000)
            if (session.sleep.tick().expired) session.end()
        }
    }

    val viewModel = host ?: return
    val state by viewModel.state.collectAsState()
    PureTvDesktopTheme(ThemeVariant.fromKey(settings.theme), ShapeIntensity.fromKey(settings.shapeIntensity)) {
        state.layout.popped.forEach { tile ->
            key(tile.id) {
                val info = state.info[tile.id]
                if (info != null) {
                    PoppedStreamWindow(
                        session = session,
                        viewModel = viewModel,
                        tile = tile,
                        info = info,
                        layout = state.layout,
                        visible = visible,
                        frontRequests = frontRequests,
                        icon = icon,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PoppedStreamWindow(
    session: MultiSession,
    viewModel: MultiViewViewModel,
    tile: MultiTile,
    info: TileInfo,
    layout: MultiViewState,
    visible: Boolean,
    frontRequests: Int,
    icon: Painter?,
) {
    val c = PureTvTheme.colors
    // Where it opens is decided once, when the tile is popped out.
    val initial = remember(tile.id) { session.placementFor(tile.id, tile.placeKey, layout.popped.size - 1) }
    val windowState = rememberWindowState(
        position = initial?.let { WindowPosition(it.x.dp, it.y.dp) } ?: WindowPosition.PlatformDefault,
        size = initial?.let { DpSize(it.width.dp, it.height.dp) }
            ?: DpSize(PopoutLayout.DEFAULT_WIDTH.dp, PopoutLayout.heightFor(PopoutLayout.DEFAULT_WIDTH).dp),
    )
    var fullscreen by remember { mutableStateOf(false) }
    val gate = remember { PopoutSaveGate() }
    val latestLayout = rememberUpdatedState(layout)
    val tileId = tile.id

    fun dockBack() {
        // The grid is on the main window's multi-stream screen: bring it up to show the tile.
        session.dock(tileId)
        session.requestGrid()
    }

    Window(
        onCloseRequest = { session.closeTile(tileId) },
        visible = visible,
        state = windowState,
        title = "${tile.vod?.title?.ifBlank { null } ?: info.displayName} - PureTV",
        icon = icon,
        undecorated = WindowChrome.customFrame(),
    ) {
        val awtWindow = window
        remember(awtWindow) { WindowChrome.styleNativeFrame(awtWindow); WindowChrome.darkGround(awtWindow) }
        // Borderless fullscreen on the monitor the window is on, the way the main window does it.
        val fs = remember(awtWindow) { PopoutFullscreen(awtWindow, windowState, gate) { fullscreen = it } }
        DisposableEffect(fs) { onDispose { fs.dispose() } }
        // The OS can end its fullscreen on its own (green button, a window manager shortcut).
        val nativeExit = remember { NativeFullscreenExit() }
        LaunchedEffect(Unit) {
            if (!WindowChrome.nativeFullscreen()) return@LaunchedEffect
            snapshotFlow { windowState.placement }.collect { placement ->
                if (nativeExit.left(fs.isOn, placement)) fs.osLeft()
            }
        }

        // Windows-native edge resize and snapping for the borderless frame, once it is shown.
        LaunchedEffect(visible) {
            if (!visible) return@LaunchedEffect
            if (!WindowsNative.enableBorderlessSnap(awtWindow)) {
                SwingUtilities.invokeLater { WindowsNative.enableBorderlessSnap(awtWindow) }
            }
        }
        LaunchedEffect(frontRequests) {
            if (frontRequests == 0) return@LaunchedEffect
            if (awtWindow.extendedState and Frame.ICONIFIED != 0) awtWindow.extendedState = awtWindow.extendedState and Frame.ICONIFIED.inv()
            awtWindow.toFront()
        }

        DisposableEffect(awtWindow) {
            PoppedWindows.add(awtWindow)
            awtWindow.minimumSize = Dimension(PopoutLayout.MIN_WIDTH, PopoutLayout.heightFor(PopoutLayout.MIN_WIDTH))
            // Where the window is left is remembered for this channel (fullscreen is not a place).
            val flushSoon = javax.swing.Timer(FLUSH_DELAY_MS) { session.boundsStore.flush() }.apply { isRepeats = false }
            val track = object : ComponentAdapter() {
                override fun componentMoved(e: ComponentEvent) = save()
                override fun componentResized(e: ComponentEvent) = save()
                private fun save() {
                    if (!gate.shouldSave(awtWindow.extendedState and Frame.MAXIMIZED_BOTH != 0)) return
                    session.boundsStore.remember(tile.placeKey,MiniRect(awtWindow.x, awtWindow.y, awtWindow.width, awtWindow.height))
                    // Written a moment after the last change, so a crash does not lose the position.
                    flushSoon.restart()
                }
            }
            awtWindow.addComponentListener(track)
            onDispose {
                awtWindow.removeComponentListener(track)
                flushSoon.stop()
                PoppedWindows.remove(awtWindow)
                session.boundsStore.flush()
            }
        }

        // Keys are read at the AWT level like the other player screens, because the video
        // surface is a native window. They only act while this window is the active one.
        DisposableEffect(awtWindow) {
            val held = HeldKey()
            val dispatcher = KeyEventDispatcher { e ->
                if (KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow !== awtWindow) {
                    // Another window has the keyboard: its key releases never reach here.
                    held.clear()
                    return@KeyEventDispatcher false
                }
                if (e.id == KeyEvent.KEY_PRESSED) session.sleep.onActivity()
                if (e.id == KeyEvent.KEY_RELEASED) held.released(e.keyCode)
                if (e.id != KeyEvent.KEY_PRESSED) return@KeyEventDispatcher false
                val isRepeat = held.pressed(e.keyCode)
                // A popped-out window has no text box, so there is no typing to stand down for.
                val action = PopoutShortcuts.actionFor(
                    keyCode = e.keyCode,
                    ctrl = ShortcutKey.isDown(e),
                    alt = e.isAltDown,
                    fullscreen = fs.isOn,
                    isRepeat = isRepeat,
                    shift = e.isShiftDown,
                    vod = tile.isVod,
                ) ?: return@KeyEventDispatcher false
                action.seekDeltaMs()?.let { delta ->
                    // Unconsumed while the video cannot seek yet.
                    return@KeyEventDispatcher viewModel.seekBy(tileId, delta)
                }
                when (action) {
                    PopoutShortcutAction.TogglePlayPause -> viewModel.togglePlay(tileId)
                    PopoutShortcutAction.SeekBack, PopoutShortcutAction.SeekForward,
                    PopoutShortcutAction.SeekBackLarge, PopoutShortcutAction.SeekForwardLarge,
                    PopoutShortcutAction.JumpBack, PopoutShortcutAction.JumpForward,
                    -> {}
                    PopoutShortcutAction.VolumeUp -> viewModel.nudgeVolume(tileId, up = true)
                    PopoutShortcutAction.VolumeDown -> viewModel.nudgeVolume(tileId, up = false)
                    PopoutShortcutAction.ToggleMute -> viewModel.toggleMute(tileId)
                    PopoutShortcutAction.ToggleFullscreen -> fs.toggle()
                    PopoutShortcutAction.ExitFullscreen -> fs.set(false)
                    PopoutShortcutAction.CloseTile -> session.closeTile(tileId)
                    PopoutShortcutAction.Dock -> dockBack()
                }
                true
            }
            val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
            kfm.addKeyEventDispatcher(dispatcher)
            onDispose { kfm.removeKeyEventDispatcher(dispatcher) }
        }

        val doubleClick = remember { DoubleClickDetector() }
        val active = layout.activeId == tileId
        val audible = layout.isAudible(tileId)
        Column(modifier = Modifier.fillMaxSize().background(c.surfaceLowest)) {
            // The outline is a frame of padding around the video, as in the grid. The video is
            // never scaled or faded: it is a native surface.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(if (active && !fullscreen) c.primary else Color.Black)
                    .padding(if (fullscreen) 0.dp else VIDEO_FRAME)
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val player = info.player
                when {
                    player == null && info.message != null -> Text(
                        info.message,
                        color = c.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                    player == null -> Text(tr(Str.Starting), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    else -> VlcPlayerView(
                        vlcPlayer = player,
                        modifier = Modifier.fillMaxSize(),
                        onUserActivity = { session.sleep.onActivity() },
                        onClick = {
                            viewModel.setActive(tileId)
                            if (doubleClick.click(System.currentTimeMillis())) SwingUtilities.invokeLater { fs.toggle() }
                        },
                    )
                }
            }
            // A past video's seek bar sits between the picture and the strip, outside the video.
            if (tile.isVod) {
                VodTransportRow(
                    info.player,
                    onTogglePlay = { viewModel.togglePlay(tileId) },
                    onSeek = { viewModel.seekTo(tileId, it) },
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PopoutLayout.STRIP_HEIGHT.dp)
                    .background(c.surfaceContainer)
                    .windowDrag(awtWindow, enabled = !fullscreen, onClick = { viewModel.setActive(tileId) }, onDoubleClick = { fs.toggle() })
                    .padding(start = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Avatar(displayName = info.displayName, imageUrl = info.avatarUrl, size = 28)
                TooltipArea(
                    tooltip = {
                        Text(
                            if (tile.isVod) PopoutShortcuts.VOD_HINT else PopoutShortcuts.HINT,
                            style = MaterialTheme.typography.labelSmall,
                            color = c.onSurface,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(c.surfaceHigh).padding(8.dp),
                        )
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Column {
                        Text(tile.vod?.title?.ifBlank { null } ?: info.displayName, style = MaterialTheme.typography.titleSmall, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = when {
                            info.message != null -> info.message
                            audible -> tr(Str.TileListening)
                            tile.silent -> tr(if (active) Str.TileSelectedSoundOff else Str.TileSoundOff)
                            info.isBuffering -> tr(Str.Loading)
                            active -> tr(Str.TileSelected)
                            else -> tr(Str.TileClickToSelect)
                        }
                        Text(
                            sub,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (info.message == null && (audible || active)) c.primary else c.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!tile.isVod && (info.adBlockStatus != AdBlockStatus.UNKNOWN || info.player != null)) AdBlockPill(info.adBlockStatus, breakEndsAtMs = info.adBreakEndsAtMs)
                ExpressiveIconButton(
                    icon = if (tile.silent) ExpressiveIcons.VolumeOff else ExpressiveIcons.VolumeUp,
                    contentDescription = tr(if (tile.silent) Str.UnmuteName else Str.MuteName, "name" to info.displayName),
                    onClick = { viewModel.toggleMute(tileId) },
                    boxSize = 36.dp,
                    iconSize = 18.dp,
                )
                ExpressiveSlider(
                    value = if (tile.silent) 0f else tile.volume / 100f,
                    onValueChange = { viewModel.setVolume(tileId, (it * 100f).roundToInt()) },
                    modifier = Modifier.width(72.dp),
                )
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Chat,
                    contentDescription = tr(Str.PopChatInMain),
                    onClick = { session.requestGrid() },
                    boxSize = 36.dp,
                    iconSize = 18.dp,
                )
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Add,
                    contentDescription = tr(Str.AddAnotherChannel),
                    onClick = { session.requestGrid() },
                    boxSize = 36.dp,
                    iconSize = 18.dp,
                    enabled = layout.canAdd,
                )
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Grid,
                    contentDescription = tr(Str.PopDockBack),
                    onClick = ::dockBack,
                    boxSize = 36.dp,
                    iconSize = 18.dp,
                )
                ExpressiveIconButton(
                    icon = if (fullscreen) ExpressiveIcons.FullscreenExit else ExpressiveIcons.Fullscreen,
                    contentDescription = tr(if (fullscreen) Str.LeaveFullscreen else Str.PopFullscreenHere),
                    onClick = { fs.toggle() },
                    boxSize = 36.dp,
                    iconSize = 18.dp,
                )
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Close,
                    contentDescription = tr(Str.CloseName, "name" to info.displayName),
                    onClick = { session.closeTile(tileId) },
                    boxSize = 36.dp,
                    iconSize = 18.dp,
                )
            }
        }
    }
}

/**
 * Drags the window while the pointer is held on this element and calls [onDoubleClick] for a
 * double click. A press a button or the slider already took is left alone, and a plain click
 * (not a drag) calls [onClick]. The drag is handed to Windows once the pointer travels past
 * the touch slop, so snapping and moving across monitors work like any other window.
 */
private fun Modifier.windowDrag(
    window: java.awt.Window,
    enabled: Boolean,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
): Modifier = composed {
    val doubleClick = remember { DoubleClickDetector() }
    val latestClick by rememberUpdatedState(onClick)
    val latestDouble by rememberUpdatedState(onDoubleClick)
    val latestEnabled by rememberUpdatedState(enabled)
    pointerInput(window) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.none { it.pressed }) break
                if (event.changes.any { it.isConsumed }) return@awaitEachGesture
                val travelled = (event.changes.first().position - down.position).getDistance()
                if (latestEnabled && event.type == PointerEventType.Move && travelled > viewConfiguration.touchSlop) {
                    // Blocks in the OS move loop until the button is released (Windows).
                    if (WindowsNative.startWindowDrag(window)) return@awaitEachGesture
                    // Elsewhere there is no OS move loop to hand over to: follow the pointer.
                    val start = java.awt.MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
                    val origin = window.location
                    while (true) {
                        val move = awaitPointerEvent()
                        if (move.changes.none { it.pressed }) break
                        val p = java.awt.MouseInfo.getPointerInfo()?.location ?: break
                        window.setLocation(origin.x + p.x - start.x, origin.y + p.y - start.y)
                    }
                    return@awaitEachGesture
                }
            }
            latestClick()
            if (doubleClick.click(System.currentTimeMillis())) latestDouble()
        }
    }
}

/**
 * Fullscreen for a popped-out window, paced like the main window's (see AppShellController):
 * one change at a time, the last request wins, and the next waits for the window to settle.
 * On Windows it is the same single-step native borderless fullscreen as the main window
 * ([WindowsNative.enterFullscreen]), which gives back the maximized state on the way out.
 * [gate] keeps the bounds saver away until a change has settled. UI thread only.
 */
private class PopoutFullscreen(
    private val window: Frame,
    private val windowState: androidx.compose.ui.window.WindowState,
    private val gate: PopoutSaveGate,
    private val onChanged: (Boolean) -> Unit,
) {
    private val pacing = TransitionGate<Boolean>(POPOUT_FS_INTERVAL_MS) { from, to -> from != to }
    private var on = false
    private var transitionName = ""
    private var nativeTarget: Boolean? = null

    // Windows' fallback when the native step fails: where the window was.
    private var restore: MiniRect? = null

    private val settle = SettleWatch(
        window,
        maxMs = if (WindowChrome.nativeFullscreen()) 2_500 else 1_500,
        reached = { nativeTarget?.let { (windowState.placement == WindowPlacement.Fullscreen) == it } ?: true },
        onSettled = ::settled,
    )
    private val deferred = javax.swing.Timer(0) { pacing.takeDue()?.let(::set) }.apply { isRepeats = false }

    val isOn: Boolean get() = on

    /** On or off, against what was asked for last (a change still on its way included). */
    fun toggle() = set(!(pacing.pending ?: on))

    fun set(want: Boolean) {
        if (!window.isShowing) {
            abandon()
            apply(want)
            return
        }
        when (val d = pacing.request(want, on, System.currentTimeMillis())) {
            TransitionGate.Decision.Apply -> apply(want)
            is TransitionGate.Decision.Deferred -> {
                deferred.initialDelay = d.delayMs.toInt().coerceAtLeast(1)
                deferred.restart()
            }
            else -> Unit
        }
    }

    /** The OS ended its own fullscreen (macOS, Linux): the window is already back. */
    fun osLeft() {
        on = false
        gate.fullscreen = false
        onChanged(false)
    }

    fun dispose() {
        abandon()
        deferred.stop()
    }

    private fun apply(want: Boolean) {
        if (want == on) return
        val showing = window.isShowing
        transitionName = if (want) "popout.fs.enter" else "popout.fs.exit"
        nativeTarget = null
        if (showing) WindowTransitions.begin(window, transitionName)
        on = want
        // Before the bounds change: the resize events that follow must not be saved as a place.
        if (want) gate.fullscreen = true
        when {
            WindowChrome.nativeFullscreen() -> {
                nativeTarget = want
                windowState.placement = if (want) WindowPlacement.Fullscreen else WindowPlacement.Floating
            }
            want -> {
                WindowsNative.suppressTransitions(window)
                if (WindowsNative.enterFullscreen(window) == null) {
                    restore = MiniRect(window.x, window.y, window.width, window.height)
                    windowState.placement = WindowPlacement.Floating
                    window.extendedState = Frame.NORMAL
                    window.bounds = window.graphicsConfiguration.bounds
                }
            }
            else -> {
                WindowsNative.suppressTransitions(window)
                val saved = WindowsNative.exitFullscreen(window)
                if (saved != null) {
                    if (!showing) windowState.placement = if (saved.maximized) WindowPlacement.Maximized else WindowPlacement.Floating
                } else {
                    val back = restore
                    restore = null
                    window.extendedState = Frame.NORMAL
                    if (back != null) window.setBounds(back.x, back.y, back.width, back.height)
                }
            }
        }
        onChanged(want)
        if (showing) {
            WindowTransitions.nativeDone(window, transitionName)
            settle.start()
        } else if (!want) {
            gate.fullscreen = false
        }
    }

    private fun settled() {
        // Only now: the way back has reached its place, so the saver may look again.
        if (!on) gate.fullscreen = false
        nativeTarget = null
        WindowTransitions.end(window, transitionName)
        pacing.settled(on)?.let(::set)
    }

    private fun abandon() {
        settle.cancel()
        deferred.stop()
        pacing.reset()
        nativeTarget = null
        if (!on) gate.fullscreen = false
        WindowTransitions.end(window, transitionName)
    }
}

private const val POPOUT_FS_INTERVAL_MS = 300L
