package com.puretv.twitch.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.adblock.AdBlockStatus
import com.puretv.twitch.core.chat.ChatRoomModes
import com.puretv.twitch.core.chat.ComposerSuggestion
import com.puretv.twitch.core.chat.TabCompletion
import com.puretv.twitch.core.chat.completeWord
import com.puretv.twitch.core.chat.composerSuggestions
import com.puretv.twitch.core.chat.insertAtCursor
import com.puretv.twitch.core.chat.isCurrent
import com.puretv.twitch.core.chat.labels
import com.puretv.twitch.core.chat.mentionNameFor
import com.puretv.twitch.core.chat.recentChatters
import com.puretv.twitch.core.chat.suggestionsUseChatters
import com.puretv.twitch.core.chat.tabComplete
import com.puretv.twitch.core.chat.wordAtCursor
import com.puretv.twitch.core.emotes.PickableEmote
import com.puretv.twitch.core.emotes.emoteHealthNotice
import com.puretv.twitch.core.model.EmoteProvider
import com.puretv.twitch.core.emotes.SevenTvPaint
import com.puretv.twitch.core.i18n.L10n
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import com.puretv.twitch.core.model.AppSettings
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.ChatTextSize
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.model.UpscalingMode
import com.puretv.twitch.core.notify.LiveFollowsMonitor
import com.puretv.twitch.core.playback.ChannelFlip
import com.puretv.twitch.core.playback.FlipDirection
import com.puretv.twitch.core.playback.FlipOrigin
import com.puretv.twitch.core.playback.PendingFlip
import com.puretv.twitch.core.playback.PrewarmGate
import com.puretv.twitch.core.stream.PlayableStreamCache
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.platform.AppRestart
import com.puretv.twitch.desktop.player.DesktopPlayer
import com.puretv.twitch.desktop.player.DesktopPlayerProvider
import com.puretv.twitch.desktop.player.SharedVideoView
import com.puretv.twitch.desktop.player.VlcPlayerView
import com.puretv.twitch.desktop.player.WindowPlayback
import com.puretv.twitch.desktop.ui.AppWindows
import com.puretv.twitch.desktop.ui.DoubleClickDetector
import com.puretv.twitch.desktop.ui.LivePlayerHost
import com.puretv.twitch.desktop.ui.LocalAppShell
import com.puretv.twitch.desktop.ui.LocalAwtWindow
import com.puretv.twitch.desktop.ui.LocalWindowPlayback
import com.puretv.twitch.desktop.ui.MiniControlStrip
import com.puretv.twitch.desktop.ui.NativePointerActivity
import com.puretv.twitch.desktop.ui.PlayerMode
import com.puretv.twitch.desktop.ui.PlayerShortcuts
import com.puretv.twitch.desktop.ui.ShortcutAction
import com.puretv.twitch.desktop.ui.SleepSession
import com.puretv.twitch.desktop.ui.StreamViewModel
import com.puretv.twitch.desktop.ui.WindowDestination
import com.puretv.twitch.desktop.ui.chat.ChatAppearance
import com.puretv.twitch.desktop.ui.chat.ChatLayout
import com.puretv.twitch.desktop.ui.chat.ChipsDismissal
import com.puretv.twitch.desktop.ui.chat.roomModeChipsVisible
import com.puretv.twitch.desktop.ui.chat.ChatPlacement
import com.puretv.twitch.desktop.ui.chat.ChatScale
import com.puretv.twitch.desktop.ui.chat.ComposerKeyAction
import com.puretv.twitch.desktop.ui.chat.LocalChatAppearance
import com.puretv.twitch.desktop.ui.chat.composerKeyAction
import com.puretv.twitch.desktop.ui.chat.onShiftBackspace
import com.puretv.twitch.desktop.ui.chat.nextFollowing
import com.puretv.twitch.desktop.ui.chat.scrollAnchor
import com.puretv.twitch.desktop.ui.components.AdBlockPill
import com.puretv.twitch.desktop.ui.components.AlertBell
import com.puretv.twitch.desktop.ui.components.Avatar
import com.puretv.twitch.desktop.ui.components.ChatMessageRow
import com.puretv.twitch.desktop.ui.components.ChatOverlayWindow
import com.puretv.twitch.desktop.ui.components.ChatResizeHandle
import com.puretv.twitch.desktop.ui.components.ChatRowActions
import com.puretv.twitch.desktop.ui.components.ChatRowAnchor
import com.puretv.twitch.desktop.ui.components.ChatRowHost
import com.puretv.twitch.desktop.ui.components.ChatSidePanel
import com.puretv.twitch.desktop.ui.components.ChatUserCardPopup
import com.puretv.twitch.desktop.ui.components.ChatWidthState
import com.puretv.twitch.desktop.ui.components.ContextMenuHost
import com.puretv.twitch.desktop.ui.components.ContextMenuPopup
import com.puretv.twitch.desktop.ui.components.CountBadge
import com.puretv.twitch.desktop.ui.components.EmoteGlyph
import com.puretv.twitch.desktop.ui.components.ExpressiveButton
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonSize
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.desktop.ui.components.ExpressiveIconButton
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.ExpressiveSlider
import com.puretv.twitch.desktop.ui.components.FollowButton
import com.puretv.twitch.desktop.ui.components.FollowControl
import com.puretv.twitch.desktop.ui.components.LivePill
import com.puretv.twitch.desktop.ui.components.LocalBadgeIndex
import com.puretv.twitch.desktop.ui.components.LocalChatRowHost
import com.puretv.twitch.desktop.ui.components.LocalContextMenuHost
import com.puretv.twitch.desktop.ui.components.LocalStreamPrewarm
import com.puretv.twitch.desktop.ui.components.MenuRequest
import com.puretv.twitch.desktop.ui.components.PlayerGate
import com.puretv.twitch.desktop.ui.components.PlayerNoticeStrip
import com.puretv.twitch.desktop.ui.components.PlayerOverlayContent
import com.puretv.twitch.desktop.ui.components.PlayerSettingsMenu
import com.puretv.twitch.desktop.ui.components.PlayerTooltip
import com.puretv.twitch.desktop.ui.components.RtxMenuState
import com.puretv.twitch.desktop.ui.components.ShortcutsSheet
import com.puretv.twitch.desktop.ui.components.VideoOverlay
import com.puretv.twitch.desktop.ui.components.VideoOverlayWindow
import com.puretv.twitch.desktop.ui.components.anchoredBy
import com.puretv.twitch.desktop.ui.components.expressiveClickable
import com.puretv.twitch.desktop.ui.components.expressiveSurface
import com.puretv.twitch.desktop.ui.components.formatViewerCount
import com.puretv.twitch.desktop.ui.components.rememberAlertBell
import com.puretv.twitch.desktop.ui.components.rememberChatWidth
import com.puretv.twitch.desktop.ui.components.rememberFollowControl
import com.puretv.twitch.desktop.ui.components.rememberScreenAnchor
import com.puretv.twitch.desktop.ui.components.topBarChannelLink
import com.puretv.twitch.desktop.ui.openInNewWindow
import com.puretv.twitch.desktop.ui.rememberDesktopViewModel
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.event.KeyEvent
import javax.swing.SwingUtilities
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf

/** Between the player column and the chat card; it holds the chat resize handle. */
private val CHAT_GAP = 8.dp

/** Chat over the video keeps this far (dp) from the video's edges, and the controls this far from chat. */
private const val CHAT_OVERLAY_MARGIN = 12

/** Chat's own three panels (header, message list, composer) stay rounded even
 *  when the player chrome goes edge-to-edge in theater/fullscreen: chat reads
 *  as a floating card regardless of how immersive the video gets. */
private val CHAT_PANEL_RADIUS = 24.dp

/**
 * Watch screen with stable VLC surface.
 *
 * The video is a heavyweight native surface that paints above anything this window
 * draws, so whatever goes over the picture (the floating bars, the playback menu and
 * notices, chat over the video) lives in see-through windows laid over it (see
 * VideoOverlay). In the normal window the bars sit above and below the video, and chat
 * is a resizable column to its right unless it floats over the video.
 *
 *   F      toggle fullscreen      T  toggle theater
 *   C      toggle chat            O  chat over the video or beside it
 *   Space  play/pause             wheel over the video  volume
 *   F3     upscaling stats (mpv)  Esc    exit immersive
 *   PageUp/PageDown  next/previous channel (see [onFlip])
 *   Up/Down  volume                M  mute      Z  sleep timer      ?  all shortcuts
 *   I      mini player (the window shrinks into a corner; Esc or the expand button returns)
 * The keys themselves are decided by [PlayerShortcuts].
 *
 * [onFlip] asks the app to open another channel's stream. Flipping rebuilds this
 * screen's view model for the new channel while this composable (and the video
 * surface) stays in place.
 */
@Composable
internal fun StreamContent(
    koin: Koin,
    channelLogin: String,
    onBack: () -> Unit,
    onRequestSignIn: () -> Unit = {},
    onFlip: (String) -> Unit = {},
    onOpenMultiView: () -> Unit = {},
    // Owned by App, so the timer carries on into multi-stream.
    sleep: SleepSession = remember { SleepSession() },
    // The channel name in the top bar opens this channel's page.
    onOpenChannel: () -> Unit = {},
    // The window's live stream, which can outlive this screen in the mini player. Null keeps
    // the stream to this screen alone, ending with it.
    live: LivePlayerHost<StreamViewModel>? = null,
    // Leaves the stream and stops it (the sleep timer, the mini window's close): never docks.
    onStop: () -> Unit = onBack,
) {
    val windowPlayback = LocalWindowPlayback.current ?: remember { koin.get<WindowPlayback>() }
    val prewarm = LocalStreamPrewarm.current
    // Never wait for the player on the UI thread (see PlayerGate). While it starts, the
    // stream itself is resolved (token and playlist), so the two do not run one after the other.
    PlayerGate(windowPlayback, onBack, whileStarting = { prewarm?.invoke(channelLogin) }) {
        StreamScreen(koin, channelLogin, windowPlayback, onBack, onRequestSignIn, onFlip, onOpenMultiView, sleep, onOpenChannel, live, onStop)
    }
}

@Composable
private fun StreamScreen(
    koin: Koin,
    channelLogin: String,
    windowPlayback: WindowPlayback,
    onBack: () -> Unit,
    onRequestSignIn: () -> Unit,
    onFlip: (String) -> Unit,
    onOpenMultiView: () -> Unit,
    sleep: SleepSession,
    onOpenChannel: () -> Unit,
    live: LivePlayerHost<StreamViewModel>?,
    onStop: () -> Unit,
) {
    val viewModel = if (live != null) {
        // The window owns the session (see LivePlayerHost): coming back from the mini player
        // takes the stream that is already playing, and a flip replaces it.
        val session = remember(channelLogin) { live.acquire(channelLogin) }
        // Before the video below in composition, so it is let go after the video has parked
        // its surface: the host then knows whether to keep it for the mini player.
        DisposableEffect(session) {
            live.shown(session)
            onDispose { live.screenLeft(session) }
        }
        session
    } else {
        rememberDesktopViewModel(channelLogin) {
            koin.get<StreamViewModel> { parametersOf(channelLogin, windowPlayback) }
        }
    }
    val state by viewModel.state.collectAsState()
    val vlcPlayer = remember(windowPlayback) { windowPlayback.player }
    // Once a stream has had a video surface, a flip to the next channel keeps it mounted.
    var keepSurface by remember { mutableStateOf(false) }
    if (state.playableUrl != null && !keepSurface) keepSurface = true
    // The live screen never reads positionMs/durationMs, yet the backend emits a new
    // PlayerStatus on every time tick (VLC ~4Hz, mpv several Hz). Collecting the raw
    // flow here would recompose the ENTIRE screen, including the 200-row chat
    // LazyColumn, on every tick (the dominant playback-stutter cause). Project away
    // the volatile position fields and de-dup, so this screen recomposes only on a
    // change it actually shows (play/buffer/volume/mute/error).
    val playerStatus by remember(vlcPlayer) {
        vlcPlayer.status
            .map { it.copy(positionMs = 0L, durationMs = 0L) }
            .distinctUntilChanged()
    }.collectAsState(initial = vlcPlayer.status.value.copy(positionMs = 0L, durationMs = 0L))
    val settingsStore = remember { koin.get<DesktopSettingsStore>() }
    val playerProvider = remember { koin.get<DesktopPlayerProvider>() }
    val appSettings by settingsStore.settings.collectAsState()
    val rtxStatus by vlcPlayer.rtxStatus.collectAsState()
    val bell = rememberAlertBell(settingsStore, channelLogin, state.channel?.displayName ?: channelLogin)
    val follow = rememberFollowControl(
        koin,
        broadcasterId = state.channel?.id.orEmpty(),
        login = state.channel?.login.orEmpty(),
        displayName = state.channel?.displayName ?: channelLogin,
        avatarUrl = state.channel?.profileImageUrl.orEmpty(),
    )
    val shell = LocalAppShell.current
    val mode = shell.playerMode
    val mini = mode == PlayerMode.MINI
    val isChatOpen = shell.isChatOpen && !mini
    val c = PureTvTheme.colors

    // Chat floats over the video where a see-through window can be laid over it (see
    // VideoOverlay): bare X11 and -Dpuretv.videoOverlay=false keep it beside the video.
    val myWindow = LocalAwtWindow.current
    val overlaySupported = remember(myWindow) { myWindow != null && VideoOverlay.supportedOn(myWindow) }
    val chatOverVideo = ChatLayout.overVideo(ChatPlacement.parse(appSettings.desktopChatPlacement), mode, overlaySupported)
    val latestChatOverVideo = rememberUpdatedState(chatOverVideo)

    // Typing in chat over the video makes its window the active one. The player's keys work
    // from there too (see AppWindows.handlesKeys), but once the viewer is done typing the
    // main window gets activation back, so everything that follows it (its own key
    // handlers, focus checks) is as before.
    fun returnKeysToPlayer() {
        val main = myWindow ?: return
        SwingUtilities.invokeLater {
            val active = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
            if (active != null && active !== main && active.owner === main) main.toFront()
        }
    }

    // O, and the float and dock buttons on chat: over the video or beside it. Chat opens
    // if it was closed, since asking where it should be is asking to see it.
    fun toggleChatPlacement() {
        if (!overlaySupported) return
        val next = ChatLayout.toggled(latestChatOverVideo.value)
        settingsStore.updateSettings { it.copy(desktopChatPlacement = next.key) }
        if (!shell.isChatOpen) shell.toggleChat()
    }

    // The App shell itself collapses its own outer inset and pane rounding to 0 in
    // THEATER/FULLSCREEN (see App.kt's paneCorner). Mirror that here so the player
    // chrome goes fully edge-to-edge when immersive, and back into the "separate
    // rounded cards" look the moment the user returns to DEFAULT. In one step, like
    // the shell: easing the padding would resize the video surface on every frame.
    val immersive = mode != PlayerMode.DEFAULT
    val groundPad = if (immersive) 0.dp else 8.dp
    val panelRadius = if (immersive) 0.dp else 24.dp

    // Dragged wider or narrower on the handle beside it; saved when a drag ends.
    val chatWidth = rememberChatWidth(settingsStore)
    // Outside the panel, so closing chat keeps the tab it was on.
    var chatTab by remember { mutableStateOf(ChatTab.Chat) }
    // Mention and Reply (from a row or the user card) write into the composer and focus it.
    val composer = remember { ComposerRequests() }

    // Controls visibility: always shown in DEFAULT, auto-hides in THEATER/FULLSCREEN
    var controlsVisible by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    var hideJob by remember { mutableStateOf<Job?>(null) }
    val currentMode by rememberUpdatedState(mode)

    // Sleep timer (Z, or the Playback menu). Mouse moves and key presses are the "still
    // here" signal: in the last minute they add 15 minutes. At the end the stream is left.
    val latestOnStop by rememberUpdatedState(onStop)

    // The pointer resting on the floating bars, or a menu open over the video, keeps them
    // up. Kept apart: when one was written over the other, closing the menu with the pointer
    // still on the bars started the hide timer under it.
    var barsHovered by remember { mutableStateOf(false) }
    var panelsOpen by remember { mutableStateOf(false) }
    fun resetControls() {
        controlsVisible = true
        hideJob?.cancel()
        if (currentMode != PlayerMode.DEFAULT && !barsHovered && !panelsOpen) {
            hideJob = scope.launch {
                delay(PureTvMotion.ControlsAutoHideMs)
                controlsVisible = false
            }
        }
        sleep.onActivity()
    }
    LaunchedEffect(mode) { resetControls() }
    // The mini player's video is covered by a window of its own, so it reports the pointer here.
    DisposableEffect(shell) {
        shell.miniActivity = { resetControls() }
        onDispose { shell.miniActivity = {} }
    }

    LaunchedEffect(sleep.ui.running) {
        while (sleep.ui.running) {
            delay(1_000)
            val next = sleep.tick()
            if (next.expired) {
                shell.exitImmersive()
                // The timer ran out: the stream stops rather than carrying on in the mini player.
                latestOnStop()
            }
        }
    }

    // Channel flipping: PageUp/PageDown walk a ring of channels and only the settled
    // target is opened (see PendingFlip). The ring is the viewer's live follows when
    // they are signed in and watching one of them, otherwise the row the stream was
    // opened from. A channel is prewarmed only on intent (see PrewarmGate).
    val flipOrigin = remember { koin.get<FlipOrigin>() }
    val liveFollows = remember { koin.get<LiveFollowsMonitor>() }
    val streamCache = remember { koin.get<PlayableStreamCache>() }
    val pendingFlip = remember { PendingFlip() }
    val prewarmGate = remember { PrewarmGate(System::currentTimeMillis) }
    var flipTarget by remember { mutableStateOf<String?>(null) }
    var flipNote by remember { mutableStateOf<String?>(null) }
    var flipJob by remember { mutableStateOf<Job?>(null) }
    val latestChannel by rememberUpdatedState(channelLogin)
    val latestOnFlip by rememberUpdatedState(onFlip)
    // The new channel is on screen: the banner has done its job.
    LaunchedEffect(channelLogin) { flipTarget = null }

    // The alert timer polls only the channels with a bell, so the live follows come
    // from the followed feed (shared for 30 seconds with the rail) when the viewer
    // reaches for a flip; the ring uses the previous answer and the next press this one.
    fun refreshFollows() {
        val userId = settingsStore.sessionUserId
        if (!settingsStore.isLoggedIn || userId.isNullOrBlank()) return
        scope.launch { runCatching { liveFollows.followedLive(userId) } }
    }
    LaunchedEffect(channelLogin) { refreshFollows() }

    fun flip(direction: FlipDirection) {
        refreshFollows()
        val follows = if (settingsStore.isLoggedIn) liveFollows.liveNow.value.map { it.userLogin } else null
        val ring = ChannelFlip.ringFor(latestChannel, follows, flipOrigin.logins)
        val target = pendingFlip.press(ring, latestChannel, direction, System.currentTimeMillis())
        if (target == null) {
            // Nowhere to go: drop a target an earlier press left pending.
            pendingFlip.cancel()
            flipJob?.cancel()
            flipTarget = null
            flipNote = tr(Str.FlipNoOtherChannel)
            scope.launch {
                delay(2_500)
                flipNote = null
            }
            return
        }
        // Both neighbours are warm by the time the viewer settles on one.
        prewarmGate.take(ChannelFlip.neighbours(ring, latestChannel) + target).forEach(streamCache::prewarm)
        flipTarget = target
        flipJob?.cancel()
        flipJob = scope.launch {
            val next = pendingFlip.awaitSettled({ latestChannel }, System::currentTimeMillis)
            if (next == null) {
                flipTarget = null
                return@launch
            }
            // Heading the same way, the channel after this one is the likeliest next.
            ChannelFlip.step(ring, next, direction)?.let { prewarmGate.take(listOf(it)).forEach(streamCache::prewarm) }
            latestOnFlip(next)
        }
    }

    // Player hotkeys (F/T/C/Space/Esc) are handled at the AWT KeyboardFocusManager
    // level, NOT via Compose's onKeyEvent. The heavyweight VLC video Canvas is a
    // native window that can pull keyboard focus off Compose's Skia layer; once
    // that happened the Compose key handler stopped firing and the user was
    // trapped in fullscreen with F/Esc dead (the "stuck fullscreen" bug). A
    // KeyEventDispatcher sees every key the focused window receives regardless of
    // whether Compose or the Canvas currently holds focus, so the shortcuts can
    // never die. We skip it while the chat input is focused so typing, including
    // spaces and the letters f/t/c, still reaches the chat box.
    var chatInputFocused by remember { mutableStateOf(false) }
    val latestMode = rememberUpdatedState(mode)
    val latestChatFocused = rememberUpdatedState(chatInputFocused)
    val latestUpscaling = rememberUpdatedState(appSettings.upscalingMode)
    // F3 toggles the mpv upscaling stats overlay. It's drawn by mpv's own OSD (the
    // heavyweight video Canvas paints above Compose, so a Compose overlay can't sit
    // on the video). No-op on the VLC backend.
    var showStats by remember { mutableStateOf(false) }
    // In-player Playback menu (gear): resolution / scaling / engine.
    var settingsMenuOpen by remember { mutableStateOf(false) }
    var helpOpen by remember { mutableStateOf(false) }
    // The mini player has no room for the menu or the shortcuts list.
    // Chat is hidden there too: drop its focus so the keys reach the player, not an invisible box.
    val focusManager = LocalFocusManager.current
    LaunchedEffect(mini) {
        if (mini) {
            settingsMenuOpen = false
            helpOpen = false
            chatInputFocused = false
            focusManager.clearFocus(force = true)
        }
    }
    // A closed chat panel leaves composition (see the chat panel below), and its text field
    // may not report losing focus as it goes: let the keys reach the player again.
    LaunchedEffect(isChatOpen) { if (!isChatOpen) chatInputFocused = false }
    // Moving chat over the video or back rebuilds the panel elsewhere, so the box it was
    // typing in is gone (the text itself is kept, see ComposerRequests).
    LaunchedEffect(chatOverVideo) { chatInputFocused = false }
    val miniDoubleClick = remember { DoubleClickDetector() }
    val latestHelpOpen = rememberUpdatedState(helpOpen)
    val latestVolume = rememberUpdatedState(playerStatus.volume)
    val latestMuted = rememberUpdatedState(playerStatus.isMuted)
    val latestMenuOpen = rememberUpdatedState(settingsMenuOpen)
    var heldKey = 0
    val latestViewModel = rememberUpdatedState(viewModel)

    // "Even out loud and quiet audio" from the controls bar or the A key: a short note
    // says which way it went, since the only other sign is the sound (and on VLC a second
    // or two of rebuffering while the stream starts again with or without it).
    var audioNote by remember { mutableStateOf<String?>(null) }
    var audioNoteJob by remember { mutableStateOf<Job?>(null) }
    fun setAudioNormalizer(on: Boolean) {
        latestViewModel.value.setAudioNormalizer(on)
        audioNote = if (on) {
            tr(Str.AudioNoteOn, "level" to settingsStore.settings.value.audioLevelling.label)
        } else {
            tr(Str.AudioNoteOff)
        }
        audioNoteJob?.cancel()
        audioNoteJob = scope.launch {
            delay(2_500)
            audioNote = null
        }
    }

    // Up and Down, and the mouse wheel over the video.
    fun nudgeVolume(up: Boolean) {
        if (latestMuted.value) {
            // Muted: up brings back the volume from before the mute; down stays quiet.
            if (up) latestViewModel.value.toggleMute()
        } else {
            latestViewModel.value.setVolume(PlayerShortcuts.steppedVolume(latestVolume.value, up = up))
        }
        resetControls() // the volume slider is the feedback
    }

    DisposableEffect(Unit) {
        val dispatcher = KeyEventDispatcher { e ->
            // A key pressed in another PureTV window (a popped-out tile, a second window) is that window's.
            if (!AppWindows.handlesKeys(myWindow)) {
                heldKey = 0
                return@KeyEventDispatcher false
            }
            // Typing still counts for the sleep timer. Only player input should reveal
            // the bars and resize the native video surface.
            if (e.id == KeyEvent.KEY_PRESSED) {
                if (latestChatFocused.value || latestMode.value == PlayerMode.DEFAULT) {
                    sleep.onActivity()
                } else {
                    resetControls()
                }
            }
            if (latestChatFocused.value) {
                heldKey = 0
                return@KeyEventDispatcher false
            }
            // An open user card takes Esc first, as the shortcuts sheet does: in theater or
            // fullscreen Esc would otherwise leave that mode and the card would stay up.
            if (e.keyCode == KeyEvent.VK_ESCAPE && latestViewModel.value.chat.value.userCard != null) {
                if (e.id == KeyEvent.KEY_PRESSED) latestViewModel.value.dismissUserCard()
                return@KeyEventDispatcher true
            }
            // Hold-to-compare (X): preview Off while held, restore the saved mode on
            // release: instant live A/B of the upscaler. Handled before the
            // KEY_PRESSED gate so we also see KEY_RELEASED. (Windows AWT doesn't
            // interleave KEY_RELEASED with key auto-repeat, so a held X stays Off
            // without flicker; preview does NOT persist, so the saved mode is intact.)
            if (e.keyCode == KeyEvent.VK_X) {
                when (e.id) {
                    KeyEvent.KEY_PRESSED -> viewModel.previewUpscaling(UpscalingMode.OFF)
                    KeyEvent.KEY_RELEASED -> viewModel.previewUpscaling(latestUpscaling.value)
                    else -> return@KeyEventDispatcher false
                }
                return@KeyEventDispatcher true
            }
            if (e.id == KeyEvent.KEY_RELEASED && e.keyCode == heldKey) heldKey = 0
            if (e.id != KeyEvent.KEY_PRESSED) return@KeyEventDispatcher false
            // A key that is still down repeats KEY_PRESSED without a release in between.
            val isRepeat = e.keyCode == heldKey
            heldKey = e.keyCode
            val m = latestMode.value
            val action = PlayerShortcuts.actionFor(
                keyCode = e.keyCode,
                keyChar = e.keyChar,
                ctrlOrAlt = e.isControlDown || e.isMetaDown || e.isAltDown,
                immersive = m != PlayerMode.DEFAULT,
                helpOpen = latestHelpOpen.value,
                textInputFocused = latestChatFocused.value,
                menuOpen = latestMenuOpen.value,
                isRepeat = isRepeat,
            ) ?: return@KeyEventDispatcher false
            if (m == PlayerMode.MINI && !PlayerShortcuts.worksInMini(action)) return@KeyEventDispatcher true
            when (action) {
                ShortcutAction.ToggleFullscreen -> shell.toggleFullscreen()
                ShortcutAction.ToggleTheater -> shell.setPlayerMode(if (m == PlayerMode.THEATER) PlayerMode.DEFAULT else PlayerMode.THEATER)
                ShortcutAction.ToggleChat -> shell.toggleChat()
                ShortcutAction.TogglePlayPause -> latestViewModel.value.togglePlayPause()
                ShortcutAction.ExitImmersive -> shell.exitImmersive()
                ShortcutAction.ToggleStats -> showStats = !showStats
                ShortcutAction.ToggleHelp -> helpOpen = !helpOpen
                ShortcutAction.FlipNext -> flip(FlipDirection.NEXT)
                ShortcutAction.FlipPrevious -> flip(FlipDirection.PREVIOUS)
                ShortcutAction.VolumeUp, ShortcutAction.VolumeDown -> nudgeVolume(up = action == ShortcutAction.VolumeUp)
                ShortcutAction.ToggleMute -> { latestViewModel.value.toggleMute(); resetControls() }
                ShortcutAction.CycleSleepTimer -> { sleep.cycle(); resetControls() }
                ShortcutAction.ToggleAudioNormalizer -> {
                    setAudioNormalizer(!settingsStore.settings.value.audioNormalizer)
                    resetControls() // the controls bar's audio button lights up with it
                }
                ShortcutAction.ToggleMini -> shell.setPlayerMode(if (m == PlayerMode.MINI) PlayerMode.DEFAULT else PlayerMode.MINI)
                ShortcutAction.ToggleChatPlacement -> toggleChatPlacement()
                ShortcutAction.CloseMenu -> settingsMenuOpen = false
                // Past broadcasts only (never asked for here): live stays at 1x.
                ShortcutAction.SpeedDown, ShortcutAction.SpeedUp -> return@KeyEventDispatcher false
            }
            true
        }
        val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        kfm.addKeyEventDispatcher(dispatcher)
        onDispose { kfm.removeKeyEventDispatcher(dispatcher) }
    }

    // Drive the mpv stats overlay: while toggled on, re-push every second so mpv's
    // OSD text (2s duration) never lapses; on toggle-off, clear it once. Runs on the
    // Compose/EDT dispatcher, the same thread as the player's surface lifecycle.
    LaunchedEffect(showStats) {
        if (!showStats) {
            vlcPlayer.renderStatsOverlay(false)
            return@LaunchedEffect
        }
        while (true) {
            // Guard each tick: a thrown renderStatsOverlay would otherwise
            // silently kill the loop and freeze the overlay (mirrors the VOD
            // progress loop's per-iteration guard).
            runCatching { vlcPlayer.renderStatsOverlay(true) }
            delay(1000)
        }
    }

    // Read actual screen movement once. Resizing the AWT canvas can produce mouse events
    // even when the cursor hasn't moved, which would immediately reopen the bars.
    NativePointerActivity(enabled = !mini && (mode != PlayerMode.DEFAULT || sleep.ui.running)) { resetControls() }
    val showControls = (controlsVisible || mode == PlayerMode.DEFAULT) && !mini

    // The bars float over the video in a see-through window of their own (see
    // VideoOverlay), so in theater and fullscreen they fade over the picture instead of
    // squeezing it. The column below then holds only the video.
    val overlayWindow = myWindow?.takeIf { overlaySupported && !mini }
    val floatBars = overlayWindow != null && immersive
    val videoAnchor = rememberScreenAnchor(overlayWindow)
    val holdBars = settingsMenuOpen || helpOpen
    LaunchedEffect(holdBars) {
        panelsOpen = holdBars
        resetControls()
    }
    val toggleFullscreen = { shell.toggleFullscreen() }

    val topBar: @Composable (Boolean) -> Unit = { floating ->
        TopBar(
            mode = mode,
            channelName = state.channel?.displayName ?: channelLogin,
            avatarUrl = state.channel?.profileImageUrl,
            streamInfo = state.streamInfo,
            adBlockStatus = state.adBlockStatus,
            adBreakEndsAtMs = state.adBreakEndsAtMs,
            follow = follow,
            bell = bell,
            onBack = onBack,
            onOpenMultiView = onOpenMultiView,
            onOpenChannel = onOpenChannel,
            onOpenInNewWindow = { openInNewWindow(WindowDestination.Channel(channelLogin)) },
            radius = panelRadius,
            floating = floating,
        )
    }
    val playbackControls: @Composable (Boolean) -> Unit = { floating ->
        PlaybackControls(
            isPlaying = playerStatus.isPlaying,
            volume = playerStatus.volume,
            isMuted = playerStatus.isMuted,
            settingsOpen = settingsMenuOpen,
            mode = mode,
            isChatOpen = isChatOpen,
            audioNormalizer = appSettings.audioNormalizer,
            onTogglePlayPause = viewModel::togglePlayPause,
            onVolumeChange = viewModel::setVolume,
            onToggleMute = viewModel::toggleMute,
            onToggleAudioNormalizer = { setAudioNormalizer(!appSettings.audioNormalizer) },
            onToggleSettings = { settingsMenuOpen = !settingsMenuOpen },
            onToggleChat = { shell.toggleChat() },
            onToggleTheater = { shell.setPlayerMode(if (mode == PlayerMode.THEATER) PlayerMode.DEFAULT else PlayerMode.THEATER) },
            onToggleFullscreen = toggleFullscreen,
            onToggleMini = { shell.setPlayerMode(PlayerMode.MINI) },
            radius = panelRadius,
            floating = floating,
        )
    }
    // Playback menu, notices and the shortcuts list: over the bottom of the video in the
    // see-through window, in the normal window too, so opening one never resizes the
    // video (with RTX Video on, every resize also re-measures the upscaler). Only without
    // that window do they sit between the video and the controls.
    val playerPanels: @Composable () -> Unit = {
        AnimatedVisibility(
            visible = settingsMenuOpen,
            enter = PureTvMotion.panelEnter(),
            exit = PureTvMotion.panelExit(),
        ) {
            PlayerSettingsMenu(
                currentQuality = state.currentQuality,
                onQualitySelected = viewModel::setQuality,
                upscalingMode = appSettings.upscalingMode,
                onUpscalingSelected = viewModel::setUpscaling,
                scalingEnabled = vlcPlayer.supportsUpscaling,
                backend = appSettings.playbackBackend,
                onBackendSelected = viewModel::setPlaybackBackend,
                sleepMinutes = sleep.ui.minutes,
                onSleepSelected = sleep::set,
                rtx = if (vlcPlayer.supportsRtxVideo) RtxMenuState(
                    status = rtxStatus,
                    superResolution = appSettings.rtxSuperResolution,
                    onSuperResolutionChange = viewModel::setRtxSuperResolution,
                    hdr = appSettings.rtxHdr.takeIf { vlcPlayer.supportsRtxHdr },
                    onHdrChange = viewModel::setRtxHdr,
                ) else null,
                engineNeedsRestart = playerProvider.runningBackend(appSettings.playbackBackend) != appSettings.playbackBackend,
                onRestart = if (AppRestart.isAvailable) AppRestart::restart else null,
                audioNormalizer = appSettings.audioNormalizer,
                onAudioNormalizerChange = viewModel::setAudioNormalizer,
                audioLevelling = appSettings.audioLevelling,
                onAudioLevellingSelected = viewModel::setAudioLevelling,
            )
        }

        // Flip banner and the sleep timer's last-minute warning, then the
        // shortcuts list: between the video and the controls like the menu above.
        PlayerNoticeStrip(
            text = if (mini) null else flipTarget?.let { tr(Str.SwitchingTo, "name" to it) } ?: flipNote ?: audioNote ?: sleep.ui.warning,
        )
        ShortcutsSheet(visible = helpOpen)
    }

    // Worked out here rather than in the overlay content, so the content only changes
    // when what it shows does.
    val overlayBuffering = playerStatus.isBuffering && state.playableUrl != null

    // Chat over the video: a see-through window of its own along the video's right edge,
    // beside the controls' window rather than over it. It fades in and out like the side
    // panel, and is shown (and composed) only while it can be seen.
    val overlayChatOpen = isChatOpen && chatOverVideo && overlayWindow != null
    val overlayChatReveal = animateFloatAsState(
        targetValue = if (overlayChatOpen) 1f else 0f,
        animationSpec = PureTvMotion.sidePanelReveal(overlayChatOpen),
        label = "overlayChatReveal",
    )
    val latestOverlayChatOpen = rememberUpdatedState(overlayChatOpen)
    val overlayChatShown by remember { derivedStateOf { latestOverlayChatOpen.value || overlayChatReveal.value > 0f } }
    // The opacity slider inside chat-over-video: open or not, and the value while it is dragged
    // (saved once when it is let go, as in Settings, so no screen gets new settings at pointer rate).
    var overlayOpacityOpen by remember { mutableStateOf(false) }
    var overlayOpacityDrag by remember { mutableStateOf<Float?>(null) }
    // While its edge is dragged the window stays at the widest it may be and the panel
    // inside follows the pointer: resizing a see-through window on every frame would
    // flicker. It takes its final size once, when the drag ends.
    val chatRect: (Rectangle) -> Rectangle? = remember(chatWidth) {
        { video ->
            val widest = ChatLayout.overlayMaxWidth(video.width, CHAT_OVERLAY_MARGIN)
            chatWidth.maxDp = widest
            ChatLayout.overlayRect(video, if (chatWidth.isDragging) widest else chatWidth.widthDp, CHAT_OVERLAY_MARGIN)
        }
    }
    val controlsRegion: (Rectangle) -> Rectangle? = remember(chatRect) {
        { video -> ChatLayout.controlsRect(video, chatRect(video), CHAT_OVERLAY_MARGIN) }
    }
    if (overlayWindow != null) {
        ChatOverlayWindow(owner = overlayWindow, anchor = videoAnchor, show = overlayChatShown, region = chatRect) {
            if (overlayChatShown) {
                // Its own menu host: a menu drawn by the main window would sit under the video.
                val menus = remember { ContextMenuHost() }
                CompositionLocalProvider(LocalContextMenuHost provides menus) {
                    ChatOverlayPanel(
                        width = chatWidth,
                        opacity = overlayOpacityDrag ?: appSettings.desktopChatOverlayOpacity,
                        reveal = overlayChatReveal,
                        keepHeader = chatInputFocused || chatTab != ChatTab.Chat || overlayOpacityOpen,
                        adjustingOpacity = overlayOpacityOpen,
                    ) { headerShown, panelModifier ->
                        StreamChatPanel(
                            viewModel = viewModel,
                            appSettings = appSettings,
                            tab = chatTab,
                            onSelectTab = { chatTab = it },
                            composer = composer,
                            onClose = { shell.toggleChat() },
                            onInputFocusChanged = { chatInputFocused = it },
                            onRequestSignIn = onRequestSignIn,
                            overVideo = true,
                            showHeader = headerShown,
                            onTogglePlacement = ::toggleChatPlacement,
                            onComposerBlur = ::returnKeysToPlayer,
                            opacityOpen = overlayOpacityOpen,
                            onToggleOpacity = { overlayOpacityOpen = !overlayOpacityOpen },
                            opacity = overlayOpacityDrag ?: appSettings.desktopChatOverlayOpacity,
                            onOpacityChange = { overlayOpacityDrag = it },
                            onOpacityCommit = {
                                overlayOpacityDrag?.let { v -> settingsStore.updateSettings { it.copy(desktopChatOverlayOpacity = v.coerceIn(0f, 1f)) } }
                                overlayOpacityDrag = null
                            },
                            modifier = panelModifier,
                        )
                    }
                    ContextMenuPopup(menus)
                }
            }
        }
    }

    if (overlayWindow != null) {
        VideoOverlayWindow(owner = overlayWindow, anchor = videoAnchor, region = if (overlayChatShown) controlsRegion else null) {
            PlayerOverlayContent(
                floating = floatBars,
                controlsVisible = controlsVisible,
                buffering = overlayBuffering,
                isPlaying = playerStatus.isPlaying,
                adBlockStatus = state.adBlockStatus,
                adBreakEndsAtMs = state.adBreakEndsAtMs,
                onActivity = { if (immersive) resetControls() },
                onHold = { held ->
                    barsHovered = held
                    resetControls()
                },
                onToggleFullscreen = toggleFullscreen,
                // A click on the picture while typing in chat leaves the box rather than pausing.
                // An open menu or shortcuts list closes rather than pausing, as on Twitch.
                onVideoPress = {
                    when {
                        chatInputFocused -> {
                            composer.blur()
                            returnKeysToPlayer()
                            true
                        }
                        settingsMenuOpen || helpOpen -> {
                            settingsMenuOpen = false
                            helpOpen = false
                            true
                        }
                        else -> false
                    }
                },
                onWheel = ::nudgeVolume,
                topBar = { topBar(true) },
                notices = { playerPanels() },
                controls = { playbackControls(true) },
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (immersive) Color.Black else c.surfaceLowest)
            .padding(groundPad),
    ) {
        Row(Modifier.fillMaxSize()) {
            // ── Player + controls column ───────────────────────────────────────
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(groundPad),
            ) {
                // Change both bars in one layout pass so the native canvas sees one resize.
                if (showControls && !floatBars) topBar(false)

                // Video panel + playback settings menu, grouped as ONE child of the
                // outer spacedBy so the gap above/below this pair stays a single
                // groundPad regardless of whether the settings menu is mounted.
                // Nesting it here (rather than as a sibling of top/controls bars)
                // avoids a phantom extra gap around its zero-height collapsed state.
                Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    // Player surface: never unmounted (see VlcPlayerView docs). The
                    // heavyweight AWT Canvas paints above Compose and ignores any
                    // clip Compose applies, so this box stays square-cornered: a
                    // rounded clip here would be cosmetic on the Compose layer only
                    // and invisible once real video frames cover it.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .background(Color.Black)
                            .anchoredBy(videoAnchor),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            // A stream-level fatal error (e.g. the local proxy port is in use)
                            // takes priority: the player never even got a URL, so show the
                            // explanation instead of an endless "Loading…".
                            state.fatalError != null -> Text(
                                state.fatalError!!,
                                color = c.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(24.dp),
                            )
                            // Surface a player error whenever nothing is actively playing.
                            // Covers an unavailable engine (e.g. "switch back to VLC"), an
                            // mpv init failure, and a failed stream start (bad URL). The
                            // error self-clears on recovery (playing/file-loaded sets error=null).
                            playerStatus.error != null && !playerStatus.isPlaying && !playerStatus.isBuffering -> Text(
                                playerStatus.error!!,
                                color = c.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(24.dp),
                            )
                            // keepSurface: a flip builds the next channel's state with no URL for a
                            // moment, and the surface must not be torn down and rebuilt for it.
                            state.playableUrl != null || keepSurface -> {
                                // Mini player: a double click on the video goes back to the full window.
                                val onVideoClick: (() -> Unit)? = if (mini) {
                                    { if (miniDoubleClick.click(System.currentTimeMillis())) shell.setPlayerMode(PlayerMode.DEFAULT) }
                                } else null
                                // The window's shared surface, which the in-app mini player takes over
                                // as it is when the viewer leaves (see SharedVideoSurface).
                                if (live != null) {
                                    SharedVideoView(
                                        surface = remember(live) { live.surface() },
                                        modifier = Modifier.fillMaxSize(),
                                        onClick = onVideoClick,
                                    )
                                } else {
                                    VlcPlayerView(vlcPlayer = vlcPlayer, modifier = Modifier.fillMaxSize(), onClick = onVideoClick)
                                }
                            }
                            else -> Text(
                                tr(if (state.isLoading) Str.LoadingStream else Str.ChannelIsOffline),
                                color = c.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }

                    // Without a see-through window they sit under the video and push it up.
                    if (overlayWindow == null) playerPanels()
                }

                if (showControls && !floatBars) playbackControls(false)

                if (mini) {
                    MiniControlStrip(
                        shell = shell,
                        title = flipTarget?.let { tr(Str.SwitchingTo, "name" to it) } ?: state.channel?.displayName ?: channelLogin,
                        isPlaying = playerStatus.isPlaying,
                        volume = playerStatus.volume,
                        isMuted = playerStatus.isMuted,
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onToggleMute = viewModel::toggleMute,
                        onVolumeChange = viewModel::setVolume,
                        onExpand = { shell.setPlayerMode(PlayerMode.DEFAULT) },
                        // Close means stop, not "carry on in the corner of the window".
                        onClose = { shell.exitMini(); latestOnStop() },
                    )
                }
            }

            // ── Chat panel ─────────────────────────────────────────────────────
            // Its own gap (8dp, kept when the player chrome goes edge to edge) holds the
            // resize handle. Composed only while it can be seen: a closed chat (and the mini
            // player) kept laying out new rows at zero width ten times a second, loading
            // their images and animating their emotes. The view model keeps collecting, so
            // chat is current the moment it reopens.
            ChatSidePanel(open = isChatOpen && !chatOverVideo, width = chatWidth, gap = CHAT_GAP, instant = mini) { panelModifier ->
                StreamChatPanel(
                    viewModel = viewModel,
                    appSettings = appSettings,
                    tab = chatTab,
                    onSelectTab = { chatTab = it },
                    composer = composer,
                    onClose = { shell.toggleChat() },
                    onInputFocusChanged = { chatInputFocused = it },
                    onRequestSignIn = onRequestSignIn,
                    onTogglePlacement = if (overlaySupported) ::toggleChatPlacement else null,
                    modifier = panelModifier,
                )
            }
        }
    }
}

/**
 * Chat floating over the video, inside its see-through window: one card along the right
 * edge at [opacity] (more solid while the pointer is on it), with a grip on its left edge.
 * The header shows while the pointer is on chat (and while [keepHeader]) and fades a
 * moment after it leaves, so chat reads as a quiet strip of messages over the stream.
 *
 * While the grip is dragged the window is at its widest and this card follows the pointer
 * inside it; the part left of the card is fully clear, which the desktop lets clicks pass
 * through.
 */
@Composable
private fun ChatOverlayPanel(
    width: ChatWidthState,
    opacity: Float,
    reveal: State<Float>,
    keepHeader: Boolean,
    /** The opacity control is open: show the real opacity, not the more solid one a hover gets. */
    adjustingOpacity: Boolean = false,
    content: @Composable (headerShown: Boolean, modifier: Modifier) -> Unit,
) {
    val c = PureTvTheme.colors
    var hovered by remember { mutableStateOf(false) }
    var headerShown by remember { mutableStateOf(true) }
    LaunchedEffect(hovered, keepHeader) {
        if (hovered || keepHeader) {
            headerShown = true
        } else {
            delay(OVERLAY_HEADER_LINGER_MS)
            headerShown = false
        }
    }
    val fill = animateFloatAsState(
        targetValue = if (!adjustingOpacity && (hovered || keepHeader)) maxOf(opacity, OVERLAY_HOVER_OPACITY) else opacity,
        animationSpec = PureTvMotion.effects(),
        label = "overlayChatFill",
    )
    val card = c.surfaceContainer
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        when (e.type) {
                            PointerEventType.Enter, PointerEventType.Move -> hovered = true
                            PointerEventType.Exit -> hovered = false
                        }
                    }
                }
            },
    ) {
        Row(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                // The live width, read at layout: a drag moves the card without recomposing chat.
                .layout { measurable, constraints ->
                    val w = (ChatLayout.dragTo(width.widthDp, 0f, width.maxDp) * density).roundToInt().coerceAtMost(constraints.maxWidth)
                    val placeable = measurable.measure(Constraints(w, w, constraints.minHeight, constraints.maxHeight))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .graphicsLayer { alpha = reveal.value },
        ) {
            ChatResizeHandle(
                onDrag = width::drag,
                onDragEnd = width::endDrag,
                onReset = width::reset,
                // A trace of colour: a fully clear pixel lets the click through to the video.
                modifier = Modifier.width(OVERLAY_GRIP_WIDTH).background(Color.Black.copy(alpha = 2f / 255f)),
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(CHAT_PANEL_RADIUS))
                    // Never fully clear, for the same reason: the wheel and clicks between
                    // messages must land on chat, not fall through to the video.
                    .drawBehind { drawRect(card.copy(alpha = fill.value.coerceAtLeast(2f / 255f))) },
            ) {
                content(headerShown, Modifier.fillMaxSize().padding(8.dp))
            }
        }
    }
}

/** How solid chat over the video gets while the pointer is on it, at least. */
private const val OVERLAY_HOVER_OPACITY = 0.85f

/** How long the header of chat over the video stays after the pointer leaves. */
private const val OVERLAY_HEADER_LINGER_MS = 1_500L

private val OVERLAY_GRIP_WIDTH = 10.dp

/**
 * The stream's chat: header, messages, room modes and composer. It collects the chat
 * itself, so a batch of new messages recomposes this panel and nothing else on the
 * stream screen.
 */
@Composable
private fun StreamChatPanel(
    viewModel: StreamViewModel,
    appSettings: AppSettings,
    tab: ChatTab,
    onSelectTab: (ChatTab) -> Unit,
    composer: ComposerRequests,
    onClose: () -> Unit,
    onInputFocusChanged: (Boolean) -> Unit,
    onRequestSignIn: () -> Unit,
    modifier: Modifier = Modifier,
    /** Floating over the video: one see-through card (drawn by the caller) instead of three solid ones. */
    overVideo: Boolean = false,
    /** Over the video the header shows only while the pointer is on chat. */
    showHeader: Boolean = true,
    /** Floats chat over the video, or docks it beside; null hides the button. */
    onTogglePlacement: (() -> Unit)? = null,
    /** Esc left the composer. */
    onComposerBlur: () -> Unit = {},
    /** Chat over the video: the opacity slider row is open under the header. */
    opacityOpen: Boolean = false,
    onToggleOpacity: (() -> Unit)? = null,
    /** The opacity now (0 to 1), moved live while the slider is dragged and kept when it is let go. */
    opacity: Float = 1f,
    onOpacityChange: (Float) -> Unit = {},
    onOpacityCommit: () -> Unit = {},
) {
    val chat by viewModel.chat.collectAsState()
    val c = PureTvTheme.colors
    val clipboard = LocalClipboardManager.current
    // The row a user card was opened from, so the card lines up with it.
    var cardAnchor by remember { mutableStateOf<ChatRowAnchor?>(null) }
    val canChat = chat.canChat
    val rowActions = remember(viewModel, canChat) {
        ChatRowActions(
            onOpenUserCard = { anchor ->
                cardAnchor = anchor
                viewModel.openUserCard(anchor.message)
            },
            onReply = if (canChat) {
                { m ->
                    viewModel.startReply(m)
                    composer.focus()
                }
            } else {
                null
            },
            onMention = if (canChat) { m -> composer.insert("@" + mentionNameFor(m.username, m.displayName)) } else null,
            onCopyMessage = { m -> clipboard.setText(AnnotatedString(m.message)) },
        )
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val card = if (overVideo) Color.Transparent else c.surfaceContainer
        val header: @Composable () -> Unit = {
            ChatHeader(
                selected = tab,
                mentionCount = chat.mentionMessages.size,
                onSelectTab = onSelectTab,
                onClose = onClose,
                color = card,
                overVideo = overVideo,
                onTogglePlacement = onTogglePlacement,
                onToggleOpacity = if (overVideo) onToggleOpacity else null,
            )
        }
        if (overVideo) {
            AnimatedVisibility(
                visible = showHeader,
                enter = fadeIn(tween(PureTvMotion.Medium, easing = PureTvMotion.Decelerate)),
                exit = fadeOut(tween(PureTvMotion.Medium, easing = PureTvMotion.Accelerate)),
            ) { header() }
        } else {
            header()
        }

        // The opacity control: under the header, only over the video and only when asked for. The
        // preview is exact (no hover boost, see ChatOverlayPanel) so the change can be seen as it is made.
        if (overVideo && opacityOpen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CHAT_PANEL_RADIUS))
                    .background(c.surfaceContainer)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(tr(Str.ChatOpacity), style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
                ExpressiveSlider(
                    value = opacity,
                    onValueChange = onOpacityChange,
                    onValueChangeFinished = onOpacityCommit,
                    modifier = Modifier.weight(1f),
                )
                Text("${(opacity * 100).roundToInt()}%", style = PureTvType.data, color = c.onSurfaceVariant)
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(CHAT_PANEL_RADIUS))
                .background(card),
        ) {
            CompositionLocalProvider(
                LocalBadgeIndex provides chat.badges,
                LocalChatAppearance provides ChatAppearance(
                    showTimestamps = appSettings.chatTimestamps,
                    showBadges = appSettings.showBadges,
                    compact = appSettings.compactMode,
                    overVideo = overVideo,
                ),
            ) {
                ChatScale(ChatTextSize.from(appSettings.chatFontSize).scale) {
                    // Settings > Chat > Show 7TV name paints; off draws plain names.
                    val namePaints = if (appSettings.showSevenTvPaints) chat.namePaints else emptyMap()
                    when (tab) {
                        ChatTab.Chat -> ChatMessageList(
                            messages = chat.chatMessages,
                            actions = rowActions,
                            modifier = Modifier.fillMaxSize(),
                            namePaints = namePaints,
                        )
                        ChatTab.Mentions ->
                            if (chat.mentionMessages.isEmpty()) {
                                MentionsEmptyState(Modifier.fillMaxSize())
                            } else {
                                ChatMessageList(
                                    messages = chat.mentionMessages,
                                    actions = rowActions,
                                    modifier = Modifier.fillMaxSize(),
                                    namePaints = namePaints,
                                )
                            }
                    }
                    chat.userCard?.let { card ->
                        // Gone with the chat panel (chat closed, mini player, another tile): close it
                        // rather than leave it in state, where it would take the next Esc and come back later.
                        DisposableEffect(viewModel) { onDispose { viewModel.dismissUserCard() } }
                        ChatUserCardPopup(
                            card = card,
                            anchor = cardAnchor,
                            messages = chat.chatMessages,
                            canChat = canChat,
                            onMention = {
                                viewModel.dismissUserCard()
                                composer.insert("@" + card.mentionName)
                            },
                            onReply = {
                                card.origin?.let(viewModel::startReply)
                                viewModel.dismissUserCard()
                                composer.focus()
                            },
                            onDismiss = viewModel::dismissUserCard,
                        )
                    }
                }
            }
        }

        RoomModeChips(chat.roomModes, chat.roomModeRefusals, appSettings.showRoomModes)

        ChatInputBar(
            canChat = chat.canChat,
            emotes = chat.emotes,
            recentMessages = chat.chatMessages,
            selfLogin = chat.selfLogin,
            replyingTo = chat.replyingTo,
            onCancelReply = viewModel::cancelReply,
            onSend = viewModel::sendChatMessage,
            onFocusChanged = onInputFocusChanged,
            onRequestSignIn = onRequestSignIn,
            requests = composer,
            containerColor = card,
            onBlur = onComposerBlur,
            providersDown = chat.emoteProvidersDown,
            onRefreshEmotes = { viewModel.refreshEmotes() },
        )
    }
}

/**
 * The room's chat modes (slow, emote-only, followers-only, sub-only) as a slim
 * row of muted pills above the composer, so a message that will not go through
 * is explained before it is typed. Takes no space when the room is open.
 */
@Composable
internal fun RoomModeChips(modes: ChatRoomModes, refusals: Int = 0, showSetting: Boolean = true) {
    // Keyed on the language too: the labels are words, and a remembered list would
    // keep the old language until the room's modes next changed.
    val labels = remember(modes, L10n.language) { modes.labels() }
    // Dismissed for these modes only: when the room changes its rules, or a message is refused
    // because of one, the row is back,
    // since a rule that changed is news again.
    var dismissedFor by remember { mutableStateOf<ChipsDismissal?>(null) }
    if (!roomModeChipsVisible(modes, labels.isNotEmpty(), showSetting, refusals, dismissedFor)) return
    val c = PureTvTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RoomModePills(labels)
        }
        ExpressiveIconButton(
            icon = ExpressiveIcons.Close,
            contentDescription = tr(Str.Dismiss),
            onClick = { dismissedFor = ChipsDismissal(modes, refusals) },
            boxSize = 28.dp,
            iconSize = 16.dp,
            tint = c.onSurfaceVariant,
        )
    }
}

@Composable
private fun RoomModePills(labels: List<String>) {
    val c = PureTvTheme.colors
    run {
        labels.forEach { label ->
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = c.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier
                    .clip(PureTvTheme.shapes.pillShape)
                    .background(c.surfaceHigh)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

// ── Top bar ────────────────────────────────────────────────────────────────────

@Composable
private fun TopBar(
    mode: PlayerMode,
    channelName: String,
    avatarUrl: String?,
    streamInfo: StreamInfo?,
    adBlockStatus: AdBlockStatus,
    adBreakEndsAtMs: Long? = null,
    follow: FollowControl?,
    bell: AlertBell,
    onBack: () -> Unit,
    onOpenMultiView: () -> Unit,
    onOpenChannel: () -> Unit,
    onOpenInNewWindow: () -> Unit,
    radius: Dp,
    floating: Boolean = false,
) {
    val c = PureTvTheme.colors
    // The buttons are measured before the name takes what is left, so in a narrow bar (the
    // default 1280x720 window with chat open) the name was squeezed to one letter. A narrow
    // bar drops the labels of its two widest buttons instead; their names stay for screen
    // readers.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val compactMulti = maxWidth < TOP_BAR_FULL_WIDTH
    val compactFollow = maxWidth < TOP_BAR_COMPACT_WIDTH
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(RoundedCornerShape(radius))
            .background(if (floating) Color.Transparent else c.surfaceContainer)
            .padding(start = if (floating) 16.dp else 8.dp, end = if (floating) 16.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (mode == PlayerMode.DEFAULT) {
            ExpressiveIconButton(
                icon = ExpressiveIcons.Back,
                contentDescription = tr(Str.Back),
                onClick = onBack,
                boxSize = 48.dp,
                iconSize = 24.dp,
            )
        }
        // The avatar and name open the channel page. The link hugs them rather than
        // spanning the free space, so a click on the empty bar does not navigate away;
        // pulled back by its padding so the avatar sits where it always has.
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            Row(
                modifier = Modifier
                    .offset(x = (-6).dp)
                    .topBarChannelLink(onOpenChannel, floating)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Avatar(displayName = channelName, imageUrl = avatarUrl, size = 44)
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        channelName,
                        style = MaterialTheme.typography.titleLarge,
                        color = c.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (streamInfo != null) {
                        // One line that ellipsizes as a whole: as two texts, a narrow bar cut the
                        // category short and pushed the viewer count out of the bar.
                        val game = streamInfo.gameName.takeIf { it.isNotBlank() } ?: tr(Str.NoCategory)
                        val countStyle = PureTvType.data.toSpanStyle()
                        Text(
                            buildAnnotatedString {
                                append("$game · ")
                                withStyle(countStyle) {
                                    append(trn(Str.ViewerCount, streamInfo.viewerCount, "count" to formatViewerCount(streamInfo.viewerCount)))
                                }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        AdBlockPill(adBlockStatus, breakEndsAtMs = adBreakEndsAtMs)
        (follow?.message ?: bell.message)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.primary, maxLines = 1) }
        ExpressiveIconButton(
            icon = if (bell.on) ExpressiveIcons.NotifyOn else ExpressiveIcons.Notify,
            contentDescription = tr(if (bell.on) Str.AlertsTurnOff else Str.AlertsTurnOnChannel),
            onClick = bell.toggle,
            tint = if (bell.on) c.primary else null,
        )
        ExpressiveIconButton(
            icon = ExpressiveIcons.OpenInNew,
            contentDescription = tr(Str.OpenChannelNewWindow),
            onClick = onOpenInNewWindow,
        )
        if (compactMulti) {
            ExpressiveIconButton(
                icon = ExpressiveIcons.Grid,
                contentDescription = tr(Str.WatchWithAnother),
                onClick = onOpenMultiView,
                style = ExpressiveButtonStyle.Tonal,
            )
        } else {
            ExpressiveButton(
                text = tr(Str.WatchWithAnother),
                onClick = onOpenMultiView,
                style = ExpressiveButtonStyle.Tonal,
                size = ExpressiveButtonSize.Medium,
                icon = ExpressiveIcons.Grid,
            )
        }
        // No menu here: it would open over the video, which is a native surface that
        // covers it. A tap removes a PureTV follow, or opens twitch.tv for a Twitch one.
        FollowButton(follow, notFollowedStyle = ExpressiveButtonStyle.Tonal, iconOnly = compactFollow, menus = false)
    }
    }
}

/** At or above this width the stream's top bar has room for every button label and the name. */
private val TOP_BAR_FULL_WIDTH = 1000.dp

/** Below this width Follow also shows only its icon. */
private val TOP_BAR_COMPACT_WIDTH = 760.dp

// ── Playback controls ─────────────────────────────────────────────────────────

@Composable
private fun PlaybackControls(
    isPlaying: Boolean,
    volume: Int,
    isMuted: Boolean,
    settingsOpen: Boolean,
    mode: PlayerMode,
    isChatOpen: Boolean,
    audioNormalizer: Boolean,
    onTogglePlayPause: () -> Unit,
    onVolumeChange: (Int) -> Unit,
    onToggleMute: () -> Unit,
    onToggleAudioNormalizer: () -> Unit,
    onToggleSettings: () -> Unit,
    onToggleChat: () -> Unit,
    onToggleTheater: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onToggleMini: () -> Unit,
    radius: Dp,
    floating: Boolean = false,
) {
    val c = PureTvTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(80.dp)
            .clip(RoundedCornerShape(radius))
            .background(if (floating) Color.Transparent else c.surfaceContainer)
            .padding(horizontal = if (floating) 16.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PlayPauseButton(isPlaying = isPlaying, onClick = onTogglePlayPause)
        VolumeButton(isMuted = isMuted || volume == 0, onClick = onToggleMute)
        ExpressiveSlider(
            value = volume / 100f,
            onValueChange = { onVolumeChange((it * 100f).roundToInt()) },
            modifier = Modifier.width(150.dp).padding(horizontal = 10.dp),
        )
        Spacer(Modifier.weight(1f))
        LivePill()
        Spacer(Modifier.width(8.dp))
        ConnectedControlsGroup(
            settingsOpen = settingsOpen,
            isChatOpen = isChatOpen,
            mode = mode,
            audioNormalizer = audioNormalizer,
            onToggleAudioNormalizer = onToggleAudioNormalizer,
            onToggleSettings = onToggleSettings,
            onToggleChat = onToggleChat,
            onToggleTheater = onToggleTheater,
            onToggleFullscreen = onToggleFullscreen,
            onToggleMini = onToggleMini,
        )
    }
}

/** Filled primary pill; morphs 28→14dp radius on hover and compresses on press. */
@Composable
private fun PlayPauseButton(isPlaying: Boolean, onClick: () -> Unit) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    PlayerTooltip(PlayerShortcuts.tooltip(tr(if (isPlaying) Str.Pause else Str.Play), ShortcutAction.TogglePlayPause)) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .width(64.dp)
            .height(56.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 28.dp,
                hoverRadius = 14.dp,
                color = c.primary,
            ),
    ) {
        Icon(
            if (isPlaying) ExpressiveIcons.Pause else ExpressiveIcons.Play,
            contentDescription = tr(if (isPlaying) Str.Pause else Str.Play),
            tint = c.onPrimary,
            modifier = Modifier.size(26.dp),
        )
    }
    }
}

@Composable
private fun VolumeButton(isMuted: Boolean, onClick: () -> Unit) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    PlayerTooltip(PlayerShortcuts.tooltip(tr(if (isMuted) Str.Unmute else Str.Mute), ShortcutAction.ToggleMute)) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(width = 52.dp, height = 56.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 28.dp,
                hoverRadius = 14.dp,
                color = c.surfaceHigh,
                hoverColor = c.surfaceHighest,
            ),
    ) {
        Icon(
            if (isMuted) ExpressiveIcons.VolumeOff else ExpressiveIcons.VolumeUp,
            contentDescription = tr(if (isMuted) Str.Unmute else Str.Mute),
            tint = c.onSurface,
            modifier = Modifier.size(24.dp),
        )
    }
    }
}

/** The welded audio/quality/settings/chat/theater/fullscreen cluster: one 28dp-radius bar,
 *  1dp outlineVariant dividers between square segments. The segments themselves
 *  never round; only the group's outer silhouette does. */
@Composable
private fun ConnectedControlsGroup(
    settingsOpen: Boolean,
    isChatOpen: Boolean,
    mode: PlayerMode,
    audioNormalizer: Boolean,
    onToggleAudioNormalizer: () -> Unit,
    onToggleSettings: () -> Unit,
    onToggleChat: () -> Unit,
    onToggleTheater: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onToggleMini: () -> Unit,
) {
    val c = PureTvTheme.colors
    Row(
        modifier = Modifier
            .height(56.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(c.surfaceHigh),
    ) {
        // "Even out loud and quiet audio" (A): lit while it is on, like chat and theater.
        // The sliders glyph reads as audio levels; the icon pack has no compressor symbol.
        ControlsGroupButton(
            ExpressiveIcons.Tune,
            tr(if (audioNormalizer) Str.StopEvenAudio else Str.SetEvenAudio),
            onToggleAudioNormalizer,
            tint = if (audioNormalizer) c.primary else null,
            shortcut = ShortcutAction.ToggleAudioNormalizer,
        )
        GroupDivider()
        // No dedicated quick-quality flow exists in the ViewModel: resolution lives
        // inside the same combined playback menu the gear opens, so this is a second
        // entry point into that one menu rather than a distinct feature.
        ControlsGroupButton(ExpressiveIcons.Quality, tr(Str.Quality), onToggleSettings)
        GroupDivider()
        ControlsGroupButton(ExpressiveIcons.Settings, tr(Str.PlaybackSettings), onToggleSettings, tint = if (settingsOpen) c.primary else null)
        GroupDivider()
        ControlsGroupButton(ExpressiveIcons.Chat, tr(if (isChatOpen) Str.HideChat else Str.ShowChat), onToggleChat, tint = if (isChatOpen) c.primary else null, shortcut = ShortcutAction.ToggleChat)
        GroupDivider()
        ControlsGroupButton(ExpressiveIcons.AspectRatio, tr(Str.TheaterMode), onToggleTheater, tint = if (mode == PlayerMode.THEATER) c.primary else null, shortcut = ShortcutAction.ToggleTheater)
        GroupDivider()
        ControlsGroupButton(ExpressiveIcons.MiniPlayer, tr(Str.MiniPlayer), onToggleMini, shortcut = ShortcutAction.ToggleMini)
        GroupDivider()
        ControlsGroupButton(
            icon = if (mode == PlayerMode.FULLSCREEN) ExpressiveIcons.FullscreenExit else ExpressiveIcons.Fullscreen,
            contentDescription = tr(if (mode == PlayerMode.FULLSCREEN) Str.ExitFullscreen else Str.Fullscreen),
            onClick = onToggleFullscreen,
            shortcut = ShortcutAction.ToggleFullscreen,
        )
    }
}

@Composable
private fun GroupDivider() {
    Box(Modifier.width(1.dp).fillMaxHeight().background(PureTvTheme.colors.outlineVariant))
}

@Composable
private fun ControlsGroupButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color? = null,
    /** Its key, named in the tooltip. */
    shortcut: ShortcutAction? = null,
) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    PlayerTooltip(PlayerShortcuts.tooltip(contentDescription, shortcut)) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(56.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 0.dp,
                hoverRadius = 0.dp,
                color = Color.Transparent,
                hoverColor = c.surfaceHighest,
            ),
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint ?: c.onSurface, modifier = Modifier.size(24.dp))
    }
    }
}

// ── Chat UI ───────────────────────────────────────────────────────────────────

/** The two views the chat panel can show: the live feed, or just messages that @-mention you. */
private enum class ChatTab(private val labelKey: Str) {
    Chat(Str.Chat), Mentions(Str.Mentions);

    val label: String get() = tr(labelKey)
}

/** 72dp header: the Chat/Mentions toggle plus a circular close button. */
@Composable
private fun ChatHeader(
    selected: ChatTab,
    mentionCount: Int,
    onSelectTab: (ChatTab) -> Unit,
    onClose: () -> Unit,
    color: Color,
    overVideo: Boolean = false,
    onTogglePlacement: (() -> Unit)? = null,
    /** Opens the opacity slider (chat over the video only); null hides the button. */
    onToggleOpacity: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(RoundedCornerShape(CHAT_PANEL_RADIUS))
            .background(color)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChatTabToggle(selected = selected, mentionCount = mentionCount, onSelect = onSelectTab, modifier = Modifier.weight(1f))
        if (onToggleOpacity != null) {
            ExpressiveIconButton(
                icon = ExpressiveIcons.Tune,
                contentDescription = tr(Str.ChatOpacity),
                onClick = onToggleOpacity,
                boxSize = 48.dp,
                iconSize = 22.dp,
            )
        }
        if (onTogglePlacement != null) {
            ExpressiveIconButton(
                icon = if (overVideo) ExpressiveIcons.ChatDock else ExpressiveIcons.ChatOverVideo,
                contentDescription = tr(if (overVideo) Str.DockChatBeside else Str.FloatChatOver) + " (O)",
                onClick = onTogglePlacement,
                boxSize = 48.dp,
                iconSize = 22.dp,
            )
        }
        ExpressiveIconButton(
            icon = ExpressiveIcons.Close,
            contentDescription = tr(Str.CloseChat),
            onClick = onClose,
            boxSize = 48.dp,
            iconSize = 22.dp,
        )
    }
}

/**
 * A pill-track segmented toggle, hand-built rather than the shared [com.puretv.twitch.desktop.ui.components.SegmentedToggle]
 * because the Mentions segment needs a trailing [CountBadge] and that component's
 * `label: (T) -> String` slot has no room for a second composable.
 */
@Composable
private fun ChatTabToggle(
    selected: ChatTab,
    mentionCount: Int,
    onSelect: (ChatTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    Row(
        modifier
            .height(48.dp)
            .clip(shapes.pillShape)
            .background(c.surfaceHigh)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ChatTab.entries.forEach { tab ->
            val isSelected = tab == selected
            val interaction = remember(tab) { MutableInteractionSource() }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .expressiveClickable(
                        interaction = interaction,
                        onClick = { onSelect(tab) },
                        restRadius = shapes.pill,
                        hoverRadius = shapes.pillMorph,
                        color = if (isSelected) c.secondaryContainer else Color.Transparent,
                        hoverColor = if (isSelected) c.secondaryContainer else c.surfaceHighest,
                    ),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tab.label,
                        color = if (isSelected) c.onSecondaryContainer else c.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                    if (tab == ChatTab.Mentions && mentionCount > 0) CountBadge(mentionCount.toString())
                }
            }
        }
    }
}

/** Shown in the Mentions tab when nobody has pinged you yet. */
@Composable
private fun MentionsEmptyState(modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(24.dp),
        ) {
            Text(
                tr(Str.NoMentions),
                style = MaterialTheme.typography.titleSmall,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                tr(Str.NoMentionsHint),
                style = MaterialTheme.typography.bodySmall,
                color = c.outlineVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun ChatMessageList(
    messages: List<ChatMessage>,
    /** What clicks on a row do (name, Reply, right-click); null for a read-only replay of past chat. */
    actions: ChatRowActions?,
    modifier: Modifier = Modifier,
    /** 7TV name paints by Twitch user id; a lookup per row, nothing per frame. */
    namePaints: Map<String, SevenTvPaint> = emptyMap(),
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // Geometry only DETECTS the bottom; it does NOT gate auto-scroll (that's `following`).
    var following by remember { mutableStateOf(true) }
    val atBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount == 0 || lastVisible >= info.totalItemsCount - 1
        }
    }
    // Auto-scroll on every new message while FOLLOWING (keyed on the newest id, since the
    // buffer caps at 200 so size is constant). Instant + gated on intent, so it keeps up
    // even when a burst/batch arrives faster than an animated scroll could.
    LaunchedEffect(scrollAnchor(messages)) {
        if (messages.isNotEmpty() && following) listState.scrollToItem(messages.lastIndex)
    }
    // A USER scroll away from the bottom pauses following; reaching the bottom resumes it.
    // Our scrolls are instant snaps to the bottom (serialized on the main thread), so they
    // only ever land at-bottom → resume, never falsely pause.
    LaunchedEffect(listState) {
        snapshotFlow { atBottom to listState.isScrollInProgress }.collect { (bottom, scrolling) ->
            following = nextFollowing(following, atBottom = bottom, userScrolling = scrolling)
        }
    }

    // One pointer handler for the whole list instead of one per row: where the pointer is
    // (list pixels), which row that is, and right-clicks. Scrolling and new rows move the
    // row under a still pointer, so the hovered row is worked out from both.
    var pointerY by remember { mutableStateOf<Float?>(null) }
    val listCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val hovered = remember(listState) {
        derivedStateOf { pointerY?.let { y -> rowAt(listState, y)?.key as? String } }
    }
    val latestMessages by rememberUpdatedState(messages)
    val latestActions by rememberUpdatedState(actions)
    val rowHost = remember(listState) {
        ChatRowHost(hovered) { message ->
            val coords = listCoords[0]?.takeIf { it.isAttached } ?: return@ChatRowHost null
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.key == message.id } ?: return@ChatRowHost null
            val top = coords.positionInWindow().y + item.offset - info.viewportStartOffset
            ChatRowAnchor(message, top.toInt(), (top + item.size).toInt())
        }
    }
    val menuHost = LocalContextMenuHost.current

    Box(modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp)
                .onPlaced { listCoords[0] = it }
                .pointerInput(listState, menuHost) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val position = event.changes.firstOrNull()?.position
                            when (event.type) {
                                PointerEventType.Exit -> pointerY = null
                                PointerEventType.Move, PointerEventType.Enter, PointerEventType.Scroll -> pointerY = position?.y
                                PointerEventType.Press -> {
                                    val acts = latestActions
                                    if (!event.buttons.isSecondaryPressed || acts == null || menuHost == null || position == null) continue
                                    val id = rowAt(listState, position.y)?.key as? String ?: continue
                                    val message = latestMessages.firstOrNull { it.id == id } ?: continue
                                    val shown = acts.menuFor(message) { rowHost.anchorOf(message) }
                                    if (shown.isEmpty()) continue
                                    val origin = listCoords[0]?.takeIf { it.isAttached }?.positionInWindow() ?: Offset.Zero
                                    menuHost.show(MenuRequest(origin + position, shown))
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                },
            verticalArrangement = Arrangement.spacedBy(2.dp),
            contentPadding = PaddingValues(vertical = 14.dp),
        ) {
            items(messages, key = { it.id }, contentType = { if (it.isSystem) 1 else 0 }) {
                CompositionLocalProvider(LocalChatRowHost provides rowHost) {
                    ChatMessageRow(message = it, actions = actions, namePaint = namePaints[it.userId])
                }
            }
        }
        // Twitch parity: paused while scrolled up. Clicking snaps to the bottom and resumes
        // following so the feed keeps going seamlessly.
        if (!following) {
            val pillInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp)
                    .expressiveClickable(
                        interaction = pillInteraction,
                        onClick = {
                            // Guard scrollToItem(-1) when the message list is momentarily empty (audit U3).
                            scope.launch { following = true; if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex) }
                        },
                        restRadius = shapes.pill,
                        hoverRadius = shapes.pillMorph,
                        color = c.primary,
                    ),
            ) {
                Text(
                    tr(Str.ChatPaused),
                    color = c.onPrimary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/** The visible row at [y] pixels from the top of the list, or null between or past rows. */
private fun rowAt(listState: LazyListState, y: Float): LazyListItemInfo? {
    val info = listState.layoutInfo
    val at = y.toInt() + info.viewportStartOffset
    return info.visibleItemsInfo.firstOrNull { at >= it.offset && at < it.offset + it.size }
}

/**
 * Lets the chat panel write into the composer it does not own and focus it: Mention puts
 * `@name ` at the cursor, Reply just focuses the box. Requests made while the composer is
 * not shown (signed out) are dropped.
 *
 * It also holds what is typed, so the text survives the composer being rebuilt somewhere
 * else (chat moving over the video or back beside it), and lets the screen take the focus
 * out of the box (a click on the video).
 */
@Stable
class ComposerRequests {
    internal val requests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    internal val blurs = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val draft = mutableStateOf(TextFieldValue(""))

    /** Takes the focus out of the box, so the keys reach the player again. */
    fun blur() {
        blurs.tryEmit(Unit)
    }

    /** Inserts [text] at the cursor (space-padded, as a picked emote is) and focuses the box. */
    fun insert(text: String) {
        requests.tryEmit(text)
    }

    /** Focuses the box. */
    fun focus() {
        requests.tryEmit("")
    }
}

@Composable
internal fun ChatInputBar(
    canChat: Boolean,
    emotes: List<PickableEmote>,
    onSend: (String) -> Unit,
    recentMessages: List<ChatMessage> = emptyList(),
    selfLogin: String? = null,
    replyingTo: ChatMessage? = null,
    onCancelReply: () -> Unit = {},
    onFocusChanged: (Boolean) -> Unit = {},
    onRequestSignIn: () -> Unit = {},
    /** Mention and Reply from the chat rows and the user card. */
    requests: ComposerRequests? = null,
    /** Behind the composer; see-through when chat floats over the video. */
    containerColor: Color = PureTvTheme.colors.surfaceContainer,
    /** Esc took the focus out of the box. */
    onBlur: () -> Unit = {},
    /** Emote providers that are not loading, named in the picker. */
    providersDown: Set<EmoteProvider> = emptySet(),
    /** The picker's refresh button; none when null. */
    onRefreshEmotes: (() -> Unit)? = null,
) {
    val c = PureTvTheme.colors

    // Anonymous (read-only) viewers get a tappable prompt instead of a composer.
    // Sending requires a token + the token-owner's login (see StreamViewModel).
    if (!canChat) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(CHAT_PANEL_RADIUS))
                .background(containerColor)
                .padding(12.dp),
        ) {
            val interaction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .expressiveClickable(
                        interaction = interaction,
                        onClick = onRequestSignIn,
                        restRadius = 28.dp,
                        hoverRadius = 16.dp,
                        color = c.surfaceHigh,
                        hoverColor = c.surfaceHighest,
                    )
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr(Str.SignInToChat), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        return
    }

    val ownDraft = remember { mutableStateOf(TextFieldValue("")) }
    var value by (requests?.draft ?: ownDraft)
    var pickerOpen by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    // The emote picker's search box is a second text input in the chat column.
    var searchFocused by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val latestBlur by rememberUpdatedState(onBlur)
    LaunchedEffect(requests, focusManager) {
        requests?.blurs?.collect { focusManager.clearFocus(force = true) }
    }
    LaunchedEffect(requests) {
        requests?.requests?.collect { text ->
            if (text.isNotEmpty()) {
                val (t, cur) = insertAtCursor(value.text, value.selection.end, text)
                value = TextFieldValue(t, TextRange(cur))
            }
            // Focus once the user card that asked has gone: a focusable popup that is
            // still up would take the focus straight back.
            withFrameNanos { }
            withFrameNanos { }
            runCatching { fieldFocus.requestFocus() }
        }
    }

    fun submit() {
        val trimmed = value.text.trim()
        if (trimmed.isNotEmpty()) {
            onSend(trimmed)
            value = TextFieldValue("")
        }
    }

    // Autocomplete suggestions for the word the cursor sits in: emotes, plus
    // recent chatters for "@" (and, ranked after emotes, for a plain prefix).
    // Skipped for an empty word so new messages don't rescan chat while idle, and
    // remembered: this used to run on every chat batch (about ten a second) while a
    // word sat in the box, scanning every emote each time. Only words that can
    // match a chatter follow the message list at all.
    val (word, _) = wordAtCursor(value.text, value.selection.start)
    val chatterSource = if (suggestionsUseChatters(word)) recentMessages else null
    val suggestions = remember(word, emotes, chatterSource, selfLogin) {
        if (word.isEmpty()) {
            emptyList()
        } else {
            composerSuggestions(word, emotes.filter { !it.locked }, chatterSource?.let { recentChatters(it, selfLogin) }.orEmpty())
        }
    }

    // Tab completion in progress: pressing Tab again swaps in the next suggestion
    // (Shift+Tab the previous one), Chatterino style. The strip keeps showing the
    // suggestions the cycle started from, with the one in the text highlighted.
    var tab by remember { mutableStateOf<TabCompletion?>(null) }
    var tabItems by remember { mutableStateOf<List<ComposerSuggestion>>(emptyList()) }
    val cycling = tab?.takeIf { it.isCurrent(value.text, value.selection.start) && tabItems.size == it.options.size }
    val stripItems = if (cycling != null) tabItems else suggestions
    // The chip Tab lands on: the one in the text while cycling, otherwise the first.
    val highlighted = cycling?.index ?: 0

    fun applyCompletion(code: String) {
        val current = cycling
        val (t, cur) = if (current != null) {
            // Swap out the completion Tab put in rather than adding after it.
            val inserted = code + " "
            (value.text.substring(0, current.start) + inserted + value.text.substring(current.end)) to (current.start + inserted.length)
        } else {
            completeWord(value.text, value.selection.start, code)
        }
        tab = null
        value = TextFieldValue(t, TextRange(cur))
    }

    fun tabPress(backwards: Boolean) {
        val r = tabComplete(value.text, value.selection.start, suggestions.map { it.completion }, cycling, backwards) ?: return
        if (cycling == null) tabItems = suggestions
        tab = r.state
        value = TextFieldValue(r.text, TextRange(r.cursor))
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Reply context bar, shows who we're replying to, with a dismiss button.
        if (replyingTo != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tr(Str.ReplyingTo, "name" to replyingTo.displayName),
                    color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Close,
                    contentDescription = tr(Str.CancelReply),
                    onClick = onCancelReply,
                    boxSize = 28.dp,
                    iconSize = 16.dp,
                )
            }
        }

        // Emote picker sits directly above the composer when open.
        if (pickerOpen) {
            EmotePickerPanel(
                emotes = emotes,
                onPick = { e ->
                    val (t, cur) = insertAtCursor(value.text, value.selection.start, e.code)
                    value = TextFieldValue(t, TextRange(cur))
                },
                onDismiss = { pickerOpen = false },
                notice = remember(providersDown, L10n.language) { emoteHealthNotice(providersDown) },
                onRefresh = onRefreshEmotes,
                onSearchFocusChanged = {
                    searchFocused = it
                    onFocusChanged(fieldFocused || it)
                },
            )
            Spacer(Modifier.height(8.dp))
        }

        // Autocomplete chip strip, only while typing a recognised partial (or cycling
        // with Tab). The chip Tab picks is highlighted, and a hint names the key so
        // Tab completion is easy to find.
        if (stripItems.isNotEmpty() && fieldFocused) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    stripItems.forEachIndexed { i, s ->
                        val chipInteraction = remember(s.completion) { MutableInteractionSource() }
                        val selected = i == highlighted
                        Row(
                            modifier = Modifier
                                .expressiveClickable(
                                    interaction = chipInteraction,
                                    onClick = { applyCompletion(s.completion) },
                                    restRadius = PureTvTheme.shapes.pill,
                                    hoverRadius = PureTvTheme.shapes.pillMorph,
                                    color = if (selected) c.secondaryContainer else c.surfaceHigh,
                                    hoverColor = if (selected) c.secondaryContainer else c.surfaceHighest,
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (s is ComposerSuggestion.Emote) {
                                EmoteGlyph(s.emote.imageUrl, s.emote.code, s.emote.animated, 20.dp, naturalAspect = false)
                                Spacer(Modifier.width(5.dp))
                            }
                            Text(
                                s.completion,
                                color = if (selected) c.onSecondaryContainer else c.onSurfaceVariant,
                                style = PureTvType.dataSmall,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    tr(if (cycling != null) Str.TabNext else Str.TabToComplete),
                    color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        // Composer panel, the mockup's surfaceContainer card holding the one input row.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(CHAT_PANEL_RADIUS))
                .background(containerColor)
                .padding(12.dp),
        ) {
            val fieldInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .expressiveSurface(
                        interaction = fieldInteraction,
                        restRadius = 28.dp,
                        hoverRadius = 16.dp,
                        color = c.surfaceHigh,
                    )
                    .hoverable(fieldInteraction)
                    .padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (value.text.isEmpty()) {
                        Text(tr(Str.SendAMessage), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = {
                            // Any edit of their own ends a Tab cycle.
                            if (it.text != value.text) tab = null
                            value = it
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = c.onSurface, fontSize = MaterialTheme.typography.bodyMedium.fontSize),
                        cursorBrush = SolidColor(c.primary),
                        // Report focus up so the player-hotkey dispatcher stands down while
                        // the user is typing (otherwise f/t/c/space would be eaten).
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(fieldFocus)
                            .onFocusChanged {
                                fieldFocused = it.isFocused
                                onFocusChanged(it.isFocused || searchFocused)
                            }
                            // Enter sends the message; Tab fills in the first emote or
                            // @username suggestion and each further Tab cycles to the next
                            // (Shift+Tab back), see composerKeyAction and tabComplete.
                            .onPreviewKeyEvent { ev ->
                                // Shift+Backspace (capitals) is not a delete to Compose Desktop.
                                if (onShiftBackspace(ev, value) { next -> tab = null; value = next }) return@onPreviewKeyEvent true
                                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                // Esc closes the emote picker first, then leaves the box, so the
                                // player's keys work again and a second Esc leaves fullscreen.
                                // Enter sends and keeps the focus, for the next line.
                                if (ev.key == Key.Escape) {
                                    if (pickerOpen) {
                                        pickerOpen = false
                                    } else {
                                        focusManager.clearFocus(force = true)
                                        latestBlur()
                                    }
                                    return@onPreviewKeyEvent true
                                }
                                val isEnter = ev.key == Key.Enter || ev.key == Key.NumPadEnter
                                when (composerKeyAction(isEnter, ev.key == Key.Tab, suggestions.isNotEmpty() || cycling != null)) {
                                    ComposerKeyAction.SEND -> { submit(); true }
                                    ComposerKeyAction.COMPLETE -> { tabPress(backwards = ev.isShiftPressed); true }
                                    ComposerKeyAction.NONE -> false
                                }
                            },
                    )
                }
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Emote,
                    contentDescription = tr(Str.Emotes),
                    onClick = { pickerOpen = !pickerOpen },
                    boxSize = 44.dp,
                    iconSize = 22.dp,
                    tint = if (pickerOpen) c.primary else c.onSurfaceVariant,
                )
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Send,
                    contentDescription = tr(Str.Send),
                    onClick = { submit() },
                    style = ExpressiveButtonStyle.Filled,
                    boxSize = 44.dp,
                    iconSize = 22.dp,
                )
            }
        }
    }
}
