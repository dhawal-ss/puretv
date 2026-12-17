package com.puretv.twitch.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.vod.MutedStretches
import com.puretv.twitch.core.vod.VodSpeed
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.platform.AppRestart
import com.puretv.twitch.desktop.player.DesktopPlayerProvider
import com.puretv.twitch.desktop.player.VlcPlayerView
import com.puretv.twitch.desktop.player.WindowPlayback
import com.puretv.twitch.desktop.player.formatTimecode
import com.puretv.twitch.desktop.ui.AddOutcome
import com.puretv.twitch.desktop.ui.AppWindows
import com.puretv.twitch.desktop.ui.HeldKey
import com.puretv.twitch.desktop.ui.LocalAppShell
import com.puretv.twitch.desktop.ui.LocalAwtWindow
import com.puretv.twitch.desktop.ui.LocalWindowPlayback
import com.puretv.twitch.desktop.ui.MultiSession
import com.puretv.twitch.desktop.ui.NativePointerActivity
import com.puretv.twitch.desktop.ui.PlayerMode
import com.puretv.twitch.desktop.ui.PlayerShortcuts
import com.puretv.twitch.desktop.ui.ShortcutAction
import com.puretv.twitch.desktop.ui.VodChatViewModel
import com.puretv.twitch.desktop.ui.VodLaunch
import com.puretv.twitch.desktop.ui.VodPlayerViewModel
import com.puretv.twitch.desktop.ui.clipByline
import com.puretv.twitch.desktop.ui.components.ChatSidePanel
import com.puretv.twitch.desktop.ui.components.CoverImage
import com.puretv.twitch.desktop.ui.components.ExpressiveButton
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonSize
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.desktop.ui.components.ExpressiveIconButton
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.ExpressiveSlider
import com.puretv.twitch.desktop.ui.components.PlayerGate
import com.puretv.twitch.desktop.ui.components.PlayerOverlayContent
import com.puretv.twitch.desktop.ui.components.PlayerSettingsMenu
import com.puretv.twitch.desktop.ui.components.RtxMenuState
import com.puretv.twitch.desktop.ui.components.SeekPreview
import com.puretv.twitch.desktop.ui.components.VideoOverlay
import com.puretv.twitch.desktop.ui.components.VideoOverlayWindow
import com.puretv.twitch.desktop.ui.components.anchoredBy
import com.puretv.twitch.desktop.ui.components.expressiveClickable
import com.puretv.twitch.desktop.ui.components.rememberChatWidth
import com.puretv.twitch.desktop.ui.components.rememberScreenAnchor
import com.puretv.twitch.desktop.ui.components.topBarChannelLink
import com.puretv.twitch.desktop.ui.fullVideoLaunch
import com.puretv.twitch.desktop.ui.note
import com.puretv.twitch.desktop.ui.rememberDesktopViewModel
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import com.puretv.twitch.desktop.ui.theme.fadeInOnEnter
import com.puretv.twitch.desktop.ui.toTileSource
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf

/** The player-chrome card radius. Fixed rather than [PureTvTheme.shapes] because the
 *  live and VOD players share this exact silhouette regardless of the user's shape
 *  intensity setting -- it is a player-surface convention, not a content-card one. */
private val PlayerCardShape = RoundedCornerShape(24.dp)

/** Arrow-key skip distances. Shift takes the coarse step, matching most players. */
private const val SeekStepMs = 10_000L
private const val SeekStepLargeMs = 30_000L

/**
 * VOD player with the same immersive modes as the live screen: Default / Theater /
 * Fullscreen via the shared [LocalAppShell], auto-hiding chrome in immersive modes,
 * and the shortcuts below. Preserves resume prompt, scrub preview, transport,
 * quality, and the synced chat-replay panel.
 *
 *   F, F11 toggle fullscreen      T          toggle theater
 *   C      toggle chat            Space      play/pause
 *   Esc    exit immersive         Left/Right skip 10s (Shift: 30s)
 */
@Composable
fun VodPlayerContent(
    koin: Koin,
    launch: VodLaunch,
    onBack: () -> Unit,
    onOpenChannel: () -> Unit = {},
    // A clip's "Watch full video at this moment": its broadcast, from where the clip starts.
    onWatchVod: (VodLaunch) -> Unit = {},
) {
    val windowPlayback = LocalWindowPlayback.current ?: remember { koin.get<WindowPlayback>() }
    // Never wait for the player on the UI thread (see PlayerGate).
    PlayerGate(windowPlayback, onBack) { VodPlayerScreen(koin, launch, windowPlayback, onBack, onOpenChannel, onWatchVod) }
}

@Composable
private fun VodPlayerScreen(
    koin: Koin,
    launch: VodLaunch,
    windowPlayback: WindowPlayback,
    onBack: () -> Unit,
    onOpenChannel: () -> Unit,
    onWatchVod: (VodLaunch) -> Unit,
) {
    // A clip plays here in clip mode: no chat replay, multi-stream or pop out (those are
    // a broadcast's), and an end card in place of the last frame.
    val clip = launch.clip
    val viewModel = rememberDesktopViewModel(launch.playerKey) { koin.get<VodPlayerViewModel> { parametersOf(launch, windowPlayback) } }
    val state by viewModel.state.collectAsState()
    // Only the error branch below reads `status` at this level; the position slider
    // lives in VodControls, which collects the full status itself. Project away the
    // volatile position fields + de-dup so the per-second time ticks don't recompose
    // this whole screen (including the chat-replay LazyColumn), the dominant VOD
    // stutter. VodControls remains the one place that sees the live position.
    val status by remember(viewModel) {
        viewModel.status
            .map { it.copy(positionMs = 0L, durationMs = 0L) }
            .distinctUntilChanged()
    }.collectAsState(initial = viewModel.status.value.copy(positionMs = 0L, durationMs = 0L))
    val chatViewModel = if (clip == null) {
        rememberDesktopViewModel(launch.vodId) { koin.get<VodChatViewModel> { parametersOf(launch.vodId, launch.channelLogin, windowPlayback) } }
    } else {
        null
    }
    val chatMessages = chatViewModel?.messages?.collectAsState()?.value.orEmpty()
    val settingsStore = remember { koin.get<DesktopSettingsStore>() }
    val playerProvider = remember { koin.get<DesktopPlayerProvider>() }
    val appSettings by settingsStore.settings.collectAsState()
    val rtxStatus by viewModel.player.rtxStatus.collectAsState()
    var settingsMenuOpen by remember { mutableStateOf(false) }
    val multiSession = remember { koin.get<MultiSession>() }
    // Shown in place of the channel name for a few seconds when multi-stream refused the video.
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(note) {
        if (note != null) {
            delay(3_000)
            note = null
        }
    }
    val shell = LocalAppShell.current
    val mode = shell.playerMode
    val isChatOpen = shell.isChatOpen
    val c = PureTvTheme.colors
    val chatWidth = rememberChatWidth(settingsStore)

    var controlsVisible by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    var hideJob by remember { mutableStateOf<Job?>(null) }
    val currentMode by rememberUpdatedState(mode)
    // The pointer resting on the floating bars, or the playback menu open, keeps them up
    // (kept apart, so closing the menu under the pointer does not start the hide timer).
    var barsHovered by remember { mutableStateOf(false) }
    var menuHeld by remember { mutableStateOf(false) }
    fun resetControls() {
        controlsVisible = true
        hideJob?.cancel()
        if (currentMode != PlayerMode.DEFAULT && !barsHovered && !menuHeld) {
            hideJob = scope.launch {
                delay(PureTvMotion.ControlsAutoHideMs)
                controlsVisible = false
            }
        }
    }
    LaunchedEffect(mode) { resetControls() }

    val latestMode = rememberUpdatedState(mode)
    val latestMenuOpen = rememberUpdatedState(settingsMenuOpen)
    val myWindow = LocalAwtWindow.current
    DisposableEffect(Unit) {
        // A held key sends a KEY_PRESSED per auto-repeat. Through the live player's table,
        // toggles fire once per press (a held F used to flip fullscreen about 30 times a
        // second) and Ctrl or Alt combinations are left to the system.
        val held = HeldKey()
        val dispatcher = KeyEventDispatcher { e ->
            // A key pressed in another PureTV window (a popped-out tile, a second window) is that window's.
            if (!AppWindows.handlesKeys(myWindow)) {
                held.clear()
                return@KeyEventDispatcher false
            }
            if (e.id == KeyEvent.KEY_RELEASED) held.released(e.keyCode)
            if (e.id != KeyEvent.KEY_PRESSED) return@KeyEventDispatcher false
            val isRepeat = held.pressed(e.keyCode)
            val m = latestMode.value
            val ctrlOrAlt = e.isControlDown || e.isMetaDown || e.isAltDown
            // Any key brings hidden controls back; the key itself still does its own job below.
            if (m != PlayerMode.DEFAULT) resetControls()
            // Skip back / forward: the one thing here that repeats, so holding an arrow
            // scrubs. resetControls() rides along so a seek in an immersive mode brings
            // the timecode back rather than leaving the viewer jumping around behind
            // hidden chrome.
            if ((e.keyCode == KeyEvent.VK_LEFT || e.keyCode == KeyEvent.VK_RIGHT) && !ctrlOrAlt) {
                val step = if (e.isShiftDown) SeekStepLargeMs else SeekStepMs
                val delta = if (e.keyCode == KeyEvent.VK_RIGHT) step else -step
                // Unconsumed when the media cannot seek yet, so a still-resolving
                // VOD leaves the arrows to normal focus traversal.
                return@KeyEventDispatcher if (viewModel.seekBy(delta)) { resetControls(); true } else false
            }
            val action = PlayerShortcuts.actionFor(
                keyCode = e.keyCode,
                keyChar = e.keyChar,
                ctrlOrAlt = ctrlOrAlt,
                immersive = m != PlayerMode.DEFAULT,
                isRepeat = isRepeat,
                menuOpen = latestMenuOpen.value,
                vod = true,
            ) ?: return@KeyEventDispatcher false
            when (action) {
                ShortcutAction.ToggleFullscreen -> shell.toggleFullscreen()
                ShortcutAction.ToggleTheater -> shell.setPlayerMode(if (m == PlayerMode.THEATER) PlayerMode.DEFAULT else PlayerMode.THEATER)
                ShortcutAction.ToggleChat -> {
                    // A clip has no chat replay to show; the key is left alone.
                    if (clip != null) return@KeyEventDispatcher false
                    shell.toggleChat()
                }
                ShortcutAction.TogglePlayPause -> viewModel.togglePlayPause()
                ShortcutAction.ExitImmersive -> shell.exitImmersive()
                // A: even out loud and quiet audio, as on the live player.
                ShortcutAction.ToggleAudioNormalizer -> viewModel.toggleAudioNormalizer()
                // Esc closes the playback menu before it leaves fullscreen.
                ShortcutAction.CloseMenu -> settingsMenuOpen = false
                // < and >: one speed slower or faster; the controls come back to show it.
                ShortcutAction.SpeedDown, ShortcutAction.SpeedUp -> {
                    viewModel.stepSpeed(up = action == ShortcutAction.SpeedUp)
                    resetControls()
                }
                // The rest belong to the live player only; leave the key alone here.
                else -> return@KeyEventDispatcher false
            }
            true
        }
        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        kfm.addKeyEventDispatcher(dispatcher)
        onDispose { kfm.removeKeyEventDispatcher(dispatcher) }
    }

    // Compose never hears the mouse over the native video, which in fullscreen is everywhere.
    NativePointerActivity(enabled = mode != PlayerMode.DEFAULT) { resetControls() }

    // The bars float over the video in a see-through window (see VideoOverlay),
    // so in theater and fullscreen they fade over the picture and the video keeps its size.
    val overlaySupported = remember(myWindow) { myWindow != null && VideoOverlay.supportedOn(myWindow) }
    val overlayWindow = myWindow?.takeIf { overlaySupported }
    val floatBars = overlayWindow != null && mode != PlayerMode.DEFAULT
    val videoAnchor = rememberScreenAnchor(overlayWindow)
    LaunchedEffect(settingsMenuOpen) {
        menuHeld = settingsMenuOpen
        resetControls()
    }
    val toggleFullscreen = { shell.toggleFullscreen() }
    val topBar: @Composable (Boolean) -> Unit = { floating ->
        VodTopBar(
            mode = mode,
            title = when {
                clip != null -> clip.title.ifBlank { tr(Str.Clip) }
                else -> launch.title.ifBlank { state.videoTitle ?: tr(Str.HistoryUntitledVideo) }
            },
            channelLogin = note ?: clip?.let(::clipByline) ?: launch.channelLogin,
            // While a note stands in for the channel line it is a message, not a link.
            onOpenChannel = onOpenChannel.takeIf { note == null && launch.channelLogin.isNotBlank() },
            broadcastActions = clip == null,
            onAddToMulti = {
                val outcome = multiSession.addVod(launch.toTileSource(viewModel.status.value.positionMs))
                if (outcome == AddOutcome.Full) note = outcome.note(popped = false)
                // Moved over: the multi-stream screen replaces this one, which stops this player once.
                else multiSession.requestGrid()
            },
            onPopOut = {
                val outcome = multiSession.popOutVod(launch.toTileSource(viewModel.status.value.positionMs))
                if (outcome == AddOutcome.Full) note = outcome.note(popped = true) else onBack()
            },
            isChatOpen = isChatOpen,
            onBack = onBack,
            onToggleChat = { shell.toggleChat() },
            onToggleTheater = { shell.setPlayerMode(if (mode == PlayerMode.THEATER) PlayerMode.DEFAULT else PlayerMode.THEATER) },
            onToggleFullscreen = toggleFullscreen,
            floating = floating,
        )
    }
    val controls: @Composable (Boolean) -> Unit = { floating ->
        VodControls(
            koin = koin,
            viewModel = viewModel,
            settingsOpen = settingsMenuOpen,
            onToggleSettings = { settingsMenuOpen = !settingsMenuOpen },
            floating = floating,
        )
    }
    // Playback menu: in the Column (not over the video Canvas) above the controls, or
    // floating above them when the bars float.
    val settingsMenu: @Composable () -> Unit = {
        AnimatedVisibility(
            visible = settingsMenuOpen,
            enter = PureTvMotion.panelEnter(),
            exit = PureTvMotion.panelExit(),
        ) {
            PlayerSettingsMenu(
                currentQuality = state.quality,
                onQualitySelected = viewModel::setQuality,
                upscalingMode = appSettings.upscalingMode,
                onUpscalingSelected = viewModel::setUpscaling,
                scalingEnabled = viewModel.player.supportsUpscaling,
                backend = appSettings.playbackBackend,
                onBackendSelected = viewModel::setPlaybackBackend,
                rtx = if (viewModel.player.supportsRtxVideo) RtxMenuState(
                    status = rtxStatus,
                    superResolution = appSettings.rtxSuperResolution,
                    onSuperResolutionChange = viewModel::setRtxSuperResolution,
                    hdr = appSettings.rtxHdr.takeIf { viewModel.player.supportsRtxHdr },
                    onHdrChange = viewModel::setRtxHdr,
                ) else null,
                engineNeedsRestart = playerProvider.runningBackend(appSettings.playbackBackend) != appSettings.playbackBackend,
                onRestart = if (AppRestart.isAvailable) AppRestart::restart else null,
                audioNormalizer = appSettings.audioNormalizer,
                onAudioNormalizerChange = viewModel::setAudioNormalizer,
                audioLevelling = appSettings.audioLevelling,
                onAudioLevellingSelected = viewModel::setAudioLevelling,
                speed = state.speed,
                onSpeedSelected = viewModel::setSpeed,
            )
        }
    }

    if (overlayWindow != null) {
        VideoOverlayWindow(owner = overlayWindow, anchor = videoAnchor) {
            PlayerOverlayContent(
                floating = floatBars,
                controlsVisible = controlsVisible,
                buffering = status.isBuffering,
                isPlaying = status.isPlaying,
                onActivity = { if (mode != PlayerMode.DEFAULT) resetControls() },
                onHold = { held ->
                    barsHovered = held
                    resetControls()
                },
                // An open menu closes rather than the video pausing.
                onVideoPress = {
                    if (settingsMenuOpen) {
                        settingsMenuOpen = false
                        true
                    } else {
                        false
                    }
                },
                onTogglePlayPause = viewModel::togglePlayPause,
                onToggleFullscreen = toggleFullscreen,
                // The wheel over the video sets the volume, as on the live player.
                onWheel = { up ->
                    val s = viewModel.status.value
                    if (s.isMuted) {
                        if (up) viewModel.toggleMute()
                    } else {
                        viewModel.setVolume(PlayerShortcuts.steppedVolume(s.volume, up))
                    }
                    resetControls()
                },
                topBar = { topBar(true) },
                notices = { settingsMenu() },
                controls = { controls(true) },
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // Edge to edge in theater and fullscreen, as on the live screen.
            .background(if (mode != PlayerMode.DEFAULT) Color.Black else c.surfaceLowest)
            .padding(if (mode != PlayerMode.DEFAULT) 0.dp else 8.dp)
            .pointerInput(mode) {
                var lastPos: Offset? = null
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Move) {
                            val pos = event.changes.firstOrNull()?.position
                            if (pos != null && pos != lastPos) {
                                lastPos = pos
                                resetControls()
                            }
                        }
                    }
                }
            },
    ) {
        Row(Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimatedVisibility(
                    visible = !floatBars && (controlsVisible || mode == PlayerMode.DEFAULT),
                    enter = PureTvMotion.barEnter(fromTop = true),
                    // Handing the bar to the overlay: gone at once, so the video grows in one step.
                    exit = PureTvMotion.barExit(fromTop = true, instant = floatBars),
                ) {
                    topBar(false)
                }

                // The AWT Canvas is a heavyweight surface: it paints above every Compose
                // layer and ignores clipping, so this slot stays an unrounded rectangle:
                // no card radius here, unlike its siblings above and below.
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f).background(Color.Black).anchoredBy(videoAnchor),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        // Show a player error whenever playback isn't active, which covers an
                        // unavailable engine, an mpv init failure, and a failed start.
                        // Self-clears on recovery (file-loaded/playing resets error).
                        status.error != null && !status.isPlaying && !status.isBuffering ->
                            Text(status.error!!, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(24.dp))
                        // The clip ended: the card takes the video's place (nothing Compose draws can sit
                        // over the native surface), offering it again or the broadcast it came from.
                        clip != null && state.clipEnded -> ClipEndCard(
                            clip = clip,
                            onReplay = { viewModel.replayClip() },
                            onWatchVod = clip.fullVideoLaunch()?.let { full -> { onWatchVod(full) } },
                        )
                        state.error != null ->
                            Text(state.error!!, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(24.dp))
                        else -> VlcPlayerView(
                            vlcPlayer = viewModel.player,
                            modifier = Modifier.fillMaxSize(),
                            onUserActivity = { resetControls() },
                        )
                    }
                    if (state.loading && state.error == null) {
                        Text(tr(Str.LoadingShort), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                // Over the video in its see-through window when there is one, so opening the
                // menu never resizes the video; otherwise between the video and the controls.
                if (overlayWindow == null) settingsMenu()

                AnimatedVisibility(
                    visible = !floatBars && (controlsVisible || mode == PlayerMode.DEFAULT),
                    enter = PureTvMotion.barEnter(fromTop = false),
                    exit = PureTvMotion.barExit(fromTop = false, instant = floatBars),
                ) {
                    controls(false)
                }
            }

            // The live screen's chat column: its width, handle and motion, and its list
            // (read only: a replay has nothing to click through to).
            ChatSidePanel(open = isChatOpen && clip == null, width = chatWidth, gap = 8.dp) { panelModifier ->
                Box(panelModifier.clip(PlayerCardShape).background(c.surfaceContainer)) {
                    ChatMessageList(messages = chatMessages, actions = null, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun VodTopBar(
    mode: PlayerMode,
    title: String,
    channelLogin: String,
    onOpenChannel: (() -> Unit)?,
    isChatOpen: Boolean,
    // Multi-stream, pop out and chat belong to a broadcast; a clip shows none of them.
    broadcastActions: Boolean = true,
    onBack: () -> Unit,
    onAddToMulti: () -> Unit,
    onPopOut: () -> Unit,
    onToggleChat: () -> Unit,
    onToggleTheater: () -> Unit,
    onToggleFullscreen: () -> Unit,
    floating: Boolean = false,
) {
    val c = PureTvTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(PlayerCardShape)
            .background(if (floating) Color.Transparent else c.surfaceContainer)
            .padding(start = if (mode == PlayerMode.DEFAULT) 8.dp else 20.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (mode == PlayerMode.DEFAULT) {
            ExpressiveIconButton(
                icon = ExpressiveIcons.Back,
                contentDescription = tr(Str.Back),
                onClick = onBack,
                boxSize = 48.dp,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = c.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (channelLogin.isNotBlank()) {
                // The channel line opens the channel page. Its hover surface reaches a little
                // past the text, pulled back by the same amount so it stays under the title.
                Text(
                    channelLogin,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (onOpenChannel == null) Modifier else Modifier
                        .offset(x = (-6).dp)
                        .topBarChannelLink(onOpenChannel, floating)
                        .padding(horizontal = 6.dp),
                )
            }
        }
        if (broadcastActions) {
            ExpressiveIconButton(
                icon = ExpressiveIcons.Grid,
                contentDescription = tr(Str.AddToMulti),
                onClick = onAddToMulti,
                boxSize = 48.dp,
            )
            ExpressiveIconButton(
                icon = ExpressiveIcons.OpenInNew,
                contentDescription = tr(Str.PopOutOwnWindow),
                onClick = onPopOut,
                boxSize = 48.dp,
            )
            ExpressiveIconButton(
                icon = ExpressiveIcons.Chat,
                contentDescription = tr(Str.ToggleChat),
                onClick = onToggleChat,
                style = if (isChatOpen) ExpressiveButtonStyle.Tonal else ExpressiveButtonStyle.Text,
                boxSize = 48.dp,
            )
        }
        ExpressiveIconButton(
            icon = ExpressiveIcons.AspectRatio,
            contentDescription = tr(Str.TheaterMode),
            onClick = onToggleTheater,
            style = if (mode == PlayerMode.THEATER) ExpressiveButtonStyle.Tonal else ExpressiveButtonStyle.Text,
            boxSize = 48.dp,
        )
        ExpressiveIconButton(
            icon = if (mode == PlayerMode.FULLSCREEN) ExpressiveIcons.FullscreenExit else ExpressiveIcons.Fullscreen,
            contentDescription = tr(Str.Fullscreen),
            onClick = onToggleFullscreen,
            style = if (mode == PlayerMode.FULLSCREEN) ExpressiveButtonStyle.Tonal else ExpressiveButtonStyle.Text,
            boxSize = 48.dp,
        )
    }
}

@Composable
private fun VodControls(
    koin: Koin,
    viewModel: VodPlayerViewModel,
    settingsOpen: Boolean,
    onToggleSettings: () -> Unit,
    floating: Boolean = false,
) {
    val state by viewModel.state.collectAsState()
    val status by viewModel.status.collectAsState()
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes

    Column(
        Modifier
            .fillMaxWidth()
            .clip(PlayerCardShape)
            .background(if (floating) Color.Transparent else c.surfaceContainer)
            .padding(horizontal = if (floating) 20.dp else 16.dp),
    ) {
        state.resumeOfferMs?.let { at ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr(Str.ResumeFrom, "time" to formatTimecode(at)), style = PureTvType.data, color = c.onSurface, modifier = Modifier.weight(1f))
                ExpressiveButton(text = tr(Str.Resume), onClick = viewModel::resume, style = ExpressiveButtonStyle.Filled, size = ExpressiveButtonSize.Small)
                Spacer(Modifier.width(8.dp))
                ExpressiveButton(text = tr(Str.StartOver), onClick = viewModel::startOver, style = ExpressiveButtonStyle.Outlined, size = ExpressiveButtonSize.Small)
            }
        }

        var dragMs by remember { mutableStateOf<Long?>(null) }
        val duration = status.durationMs.coerceAtLeast(1)
        val shown = dragMs ?: status.positionMs
        if (dragMs != null) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                val frac = (dragMs!!.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                val x = (maxWidth - 160.dp) * frac
                SeekPreview(
                    koin = koin,
                    storyboard = state.storyboard,
                    positionSeconds = dragMs!! / 1000,
                    modifier = Modifier.offset(x = x),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().height(80.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val playInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(width = 64.dp, height = 56.dp)
                    .expressiveClickable(
                        interaction = playInteraction,
                        onClick = viewModel::togglePlayPause,
                        restRadius = 28.dp,
                        hoverRadius = shapes.thumb,
                        color = c.primary,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (status.isPlaying) ExpressiveIcons.Pause else ExpressiveIcons.Play,
                    contentDescription = tr(if (status.isPlaying) Str.Pause else Str.Play),
                    tint = c.onPrimary,
                    modifier = Modifier.size(26.dp),
                )
            }

            ExpressiveIconButton(
                icon = if (status.isMuted || status.volume == 0) ExpressiveIcons.VolumeOff else ExpressiveIcons.VolumeUp,
                contentDescription = tr(if (status.isMuted) Str.Unmute else Str.Mute),
                onClick = viewModel::toggleMute,
                style = ExpressiveButtonStyle.Tonal,
                boxSize = 52.dp,
                iconSize = 22.dp,
            )
            ExpressiveSlider(
                value = status.volume / 100f,
                onValueChange = { viewModel.setVolume((it * 100f).roundToInt()) },
                modifier = Modifier.width(110.dp),
            )

            Text(formatTimecode(shown), style = PureTvType.data, color = c.onSurfaceVariant)
            // Stretches Twitch muted for copyright, as a band on the bar: a silent patch
            // then reads as the video's, not a broken player. Recomputed only when the
            // length or the segments change, never per time tick.
            val mutedMarks = remember(state.mutedSegments, status.durationMs) {
                MutedStretches.onBar(state.mutedSegments, status.durationMs)
            }
            ExpressiveSlider(
                value = (shown.toFloat() / duration.toFloat()).coerceIn(0f, 1f),
                onValueChange = { f -> dragMs = (f * duration).toLong() },
                onValueChangeFinished = { dragMs?.let { viewModel.seekTo(it) }; dragMs = null },
                enabled = status.isSeekable,
                marks = mutedMarks,
                modifier = Modifier.weight(1f),
            )
            Text(formatTimecode(status.durationMs), style = PureTvType.data, color = c.onSurfaceVariant)

            // A speed other than normal stays in sight, so a forgotten 2x is no mystery.
            // Clicking it opens the menu where it is changed.
            if (state.speed != VodSpeed.NORMAL) {
                val speedInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .expressiveClickable(
                            interaction = speedInteraction,
                            onClick = onToggleSettings,
                            restRadius = 18.dp,
                            hoverRadius = shapes.thumb,
                            color = c.surfaceHigh,
                            hoverColor = c.surfaceHighest,
                        )
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(VodSpeed.label(state.speed), style = PureTvType.data, color = c.primary)
                }
            }

            Box(Modifier.size(56.dp).clip(shapes.pillShape).background(c.surfaceHigh)) {
                val settingsInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .expressiveClickable(
                            interaction = settingsInteraction,
                            onClick = onToggleSettings,
                            restRadius = 0.dp,
                            hoverRadius = 0.dp,
                            color = Color.Transparent,
                            hoverColor = c.surfaceHighest,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        ExpressiveIcons.Settings,
                        contentDescription = tr(Str.PlaybackSettings),
                        tint = if (settingsOpen) c.primary else c.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

/**
 * What a clip shows once it has played through: its thumbnail, dimmed, with Replay and,
 * when Twitch knows where the clip sits in its broadcast, the way into that broadcast
 * at that moment. [onWatchVod] is null when there is no such broadcast.
 */
@Composable
private fun ClipEndCard(clip: ClipInfo, onReplay: () -> Unit, onWatchVod: (() -> Unit)?) {
    val c = PureTvTheme.colors
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CoverImage(imageUrl = clip.thumbnailUrl, seed = clip.slug, contentDescription = null, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)))
        Column(
            modifier = Modifier.padding(32.dp).fadeInOnEnter(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                clip.title.ifBlank { tr(Str.Clip) },
                style = MaterialTheme.typography.headlineSmall,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ExpressiveButton(
                    text = tr(Str.Replay),
                    onClick = onReplay,
                    style = ExpressiveButtonStyle.Filled,
                    icon = ExpressiveIcons.Play,
                )
                if (onWatchVod != null) {
                    ExpressiveButton(
                        text = tr(Str.WatchFullVideo),
                        onClick = onWatchVod,
                        style = ExpressiveButtonStyle.Tonal,
                        icon = ExpressiveIcons.OpenInNew,
                    )
                }
            }
            if (onWatchVod == null) {
                Text(tr(Str.FullBroadcastGone), style = PureTvType.data, color = c.onSurfaceVariant)
            }
        }
    }
}
