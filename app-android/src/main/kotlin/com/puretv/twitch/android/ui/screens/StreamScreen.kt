package com.puretv.twitch.android.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.ui.AspectRatioFrameLayout
import coil3.compose.AsyncImage
import com.puretv.twitch.android.LocalIsInPip
import com.puretv.twitch.android.player.BackgroundPlayback
import com.puretv.twitch.android.player.NowPlaying
import com.puretv.twitch.android.player.PlayerSurface
import com.puretv.twitch.android.player.TwitchPlayer
import com.puretv.twitch.android.ui.StreamUiState
import com.puretv.twitch.android.ui.StreamViewModel
import com.puretv.twitch.android.ui.LocalLiveStreamHost
import com.puretv.twitch.android.ui.sessionViewModel
import com.puretv.twitch.android.ui.components.swipeDownToMinimise
import com.puretv.twitch.android.data.AppSettingsStore
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.puretv.twitch.android.ui.components.StreamCardSheet
import com.puretv.twitch.android.ui.components.AdBlockPill
import com.puretv.twitch.android.ui.components.ChatPanel
import com.puretv.twitch.android.ui.components.ExpressiveButton
import com.puretv.twitch.android.ui.components.ExpressiveButtonSize
import com.puretv.twitch.android.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.android.ui.components.ExpressiveIconButton
import com.puretv.twitch.android.ui.components.ExpressiveIcons
import com.puretv.twitch.android.ui.components.LivePill
import com.puretv.twitch.android.ui.components.PlayerLayout
import com.puretv.twitch.android.ui.components.PlayerSwipeIndicator
import com.puretv.twitch.android.ui.components.PlayerSwipeState
import com.puretv.twitch.android.ui.components.playerSwipeGestures
import com.puretv.twitch.android.ui.components.rememberPlayerSwipeGesturesEnabled
import com.puretv.twitch.android.ui.components.rememberPlayerSwipeState
import com.puretv.twitch.android.ui.components.expressiveClickable
import com.puretv.twitch.android.ui.components.formatViewerCount
import com.puretv.twitch.android.ui.theme.PureTvMotion
import com.puretv.twitch.android.ui.components.rememberAlertBell
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.model.StreamQuality
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr

/**
 * SECTION 06.4 [CRITICAL]: adaptive playback. Portrait stacks a 16:9 player over
 * the channel info and chat. Landscape (and fullscreen) place the player beside
 * chat with a draggable divider that resizes the split (persisted). Fullscreen
 * hides the system bars and chat for an immersive, edge-to-edge video.
 */
@Composable
fun StreamScreen(channelLogin: String, onBack: () -> Unit, onOpenChannel: (String) -> Unit = {}) {
    // The session lives in the app shell (see LiveStreamHost), not in this screen's navigation
    // entry, so leaving can keep it playing in the mini player and coming back takes it as it is.
    val live = LocalLiveStreamHost.current
    val session = remember(channelLogin, live) { live?.acquire(channelLogin) }
    // An ended session (the screen fading out after Close) keeps the view model it had and
    // never makes another (see sessionViewModel); with none to show, nothing is drawn.
    val viewModel: StreamViewModel = if (session != null) {
        sessionViewModel(session) ?: return
    } else {
        koinViewModel(parameters = { parametersOf(channelLogin) })
    }
    if (live != null && session != null && !session.ended) {
        DisposableEffect(session, viewModel) {
            session.viewModel = viewModel
            live.shown(session)
            onDispose { }
        }
    }
    // Back (and a swipe down on the player in portrait) goes to the mini player while it is on.
    val minimises = live != null && rememberMiniPlayerEnabled()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isInPip = LocalIsInPip.current
    val c = PureTvTheme.colors

    // What the media notification and lock screen show while playing in the
    // background. Channel and stream info land before the playable URL does.
    val metadata = remember(state.channel, state.streamInfo) {
        NowPlaying.of(channelLogin, state.channel, state.streamInfo).toMediaMetadata()
    }
    BackgroundPlayNotificationPermission()

    // Saveable so an immersive fullscreen survives process death + restore (plain
    // remember would silently drop the user back to the windowed layout).
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    // Crop-to-fill toggle for fullscreen: on tall/notched phones (e.g. OnePlus 13,
    // ~20:9) FIT letterboxes a 16:9 stream with side bars; ZOOM fills the whole
    // display including under the camera cutout, cropping a little top/bottom.
    var fillScreen by rememberSaveable { mutableStateOf(false) }
    val resizeMode = if (fullscreen && fillScreen) {
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    } else {
        AspectRatioFrameLayout.RESIZE_MODE_FIT
    }
    // Brightness/volume swipes. The state lives at the screen, above the player
    // and its PiP switches, so nothing below can drop the brightness.
    val swipe = rememberPlayerSwipeState(isInPip)
    val swipeEnabled = rememberPlayerSwipeGesturesEnabled()
    var chatVisible by remember(state.chatEnabled) { mutableStateOf(state.chatEnabled) }
    var chatFraction by remember(state.chatFraction) { mutableStateOf(state.chatFraction.coerceIn(MIN_CHAT_SHARE, MAX_CHAT_SHARE)) }

    // Immersive fullscreen: hide the system bars so the video fills the screen
    // (including under the camera cutout, which the Activity already opts into via
    // layoutInDisplayCutoutMode set once in MainActivity). Bars are restored on
    // exit/dispose. The cutout mode is intentionally NOT toggled here: doing so at
    // runtime left a persistent safe-area gap on some OEM skins after exit.
    val view = LocalView.current
    DisposableEffect(fullscreen) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            if (fullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            (view.context as? Activity)?.window?.let {
                WindowCompat.getInsetsController(it, view).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    val sideBySide = isLandscape || fullscreen
    // In PiP the window is a postage stamp: collapse to video only, no chat.
    val showChat = chatVisible && !fullscreen && !isInPip

    val toggleChat: () -> Unit = {
        val next = !chatVisible
        chatVisible = next
        viewModel.setChatEnabled(next)
    }

    // One chat panel for both arrangements; only its modifier differs. The rows are
    // collected inside it, so a chat batch recomposes the panel and nothing else.
    val chatPanel: @Composable (Modifier) -> Unit = { chatModifier ->
        StreamChatPanel(viewModel = viewModel, state = state, modifier = chatModifier)
    }

    // Side by side, hidden system bars report a zero inset, so the padding costs
    // nothing in fullscreen and keeps the video and chat clear of the buttons in
    // windowed landscape, where the navigation bar sits on one side. Portrait
    // keeps the video below the status bar (its icons sat on top of the stream)
    // on a strip of the screen's own background; consuming the inset here also
    // zeroes the player's own top inset for its buttons. PiP has no bars to clear.
    // The stream card: title, category, uptime, viewers and tags, from a tap on the title
    // strip over the video or on the channel header.
    var cardOpen by rememberSaveable { mutableStateOf(false) }
    if (cardOpen) {
        StreamCardSheet(
            channel = state.channel,
            stream = state.streamInfo,
            onOpenChannel = {
                cardOpen = false
                onOpenChannel(channelLogin)
            },
            onDismiss = { cardOpen = false },
        )
    }

    PlayerLayout(
        sideBySide = sideBySide,
        isInPip = isInPip,
        sideShare = chatFraction,
        sideOpen = showChat,
        onShareChange = { share ->
            chatFraction = share
            viewModel.setChatFraction(share)
        },
        minShare = MIN_CHAT_SHARE,
        maxShare = MAX_CHAT_SHARE,
        modifier = Modifier
            .fillMaxSize()
            .background(c.surfaceLowest)
            .then(if (sideBySide || isInPip) Modifier else Modifier.windowInsetsPadding(WindowInsets.statusBars))
            .navigationBarsPadding(),
        player = { playerModifier ->
            PlayerArea(
                playableUrl = state.playableUrl,
                lowLatency = state.lowLatency,
                playbackError = state.playbackError,
                quality = state.quality,
                audioNormalizer = state.audioNormalizer,
                adBlockStatus = state.adBlockStatus,
                adBreakEndsAtMs = state.adBreakEndsAtMs,
                viewerCount = state.streamInfo?.viewerCount?.toLong(),
                streamTitle = state.streamInfo?.title?.trim()?.takeIf { it.isNotEmpty() },
                onOpenCard = { cardOpen = true },
                fullscreen = fullscreen,
                chatVisible = chatVisible,
                resizeMode = resizeMode,
                fillScreen = fillScreen,
                onBack = onBack,
                onToggleFullscreen = { fullscreen = !fullscreen },
                onToggleFill = { fillScreen = !fillScreen },
                onToggleChat = toggleChat,
                onToggleAudioNormalizer = { viewModel.toggleAudioNormalizer() },
                onRetry = viewModel::retry,
                onSelectQuality = viewModel::setQuality,
                isInPip = isInPip,
                metadata = metadata,
                playTicket = viewModel.playTicket,
                swipe = swipe,
                swipeEnabled = swipeEnabled,
                minimises = minimises,
                swipeToMinimise = minimises && !sideBySide,
                modifier = playerModifier,
            )
        },
        side = {
            // Drawn only: PlayerLayout puts a wider drag handle over it.
            Box(modifier = Modifier.fillMaxHeight().width(6.dp).background(c.outlineVariant))
            // Opaque, because the pane slides in over the video before it narrows.
            chatPanel(Modifier.weight(1f).fillMaxHeight().background(c.surfaceLowest))
        },
        below = {
            // The header arrives with the channel a moment after the stream opens:
            // it eases in and lets chat slide down, rather than shoving it.
            val channel = state.channel
            val lastChannel = remember { arrayOfNulls<com.puretv.twitch.core.model.ChannelInfo>(1) }
            if (channel != null) lastChannel[0] = channel
            AnimatedVisibility(
                visible = channel != null,
                enter = PureTvMotion.SwapEnter + expandVertically(tween(PureTvMotion.Medium, easing = PureTvMotion.Standard)),
                exit = PureTvMotion.SwapExit + shrinkVertically(tween(PureTvMotion.Exit, easing = PureTvMotion.Accelerate)),
            ) {
                lastChannel[0]?.let { ChannelHeaderRow(channel = it, streamInfo = state.streamInfo, onClick = { cardOpen = true }, modifier = Modifier.swipeDownToMinimise(enabled = minimises && !isInPip, onMinimise = onBack)) }
            }
            AnimatedVisibility(
                visible = showChat,
                enter = PureTvMotion.SwapEnter,
                exit = PureTvMotion.SwapExit,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                chatPanel(Modifier.fillMaxSize())
            }
        },
    )
}

/** The landscape chat pane's share of the width, as far as the divider goes. */
private const val MIN_CHAT_SHARE = 0.2f
private const val MAX_CHAT_SHARE = 0.7f

/**
 * The stream's chat panel. It collects the chat rows itself: they change about
 * ten times a second in a busy channel, and collected at the screen they
 * recomposed the player and its chrome with every batch.
 */
@Composable
private fun StreamChatPanel(viewModel: StreamViewModel, state: StreamUiState, modifier: Modifier) {
    val chat by viewModel.chat.collectAsStateWithLifecycle()
    ChatPanel(
        messages = chat.messages,
        onSend = viewModel::sendChatMessage,
        emotes = state.emotes,
        pickableEmotes = state.pickableEmotes,
        emoteProvidersDown = state.emoteProvidersDown,
        onRefreshEmotes = viewModel::refreshEmotes,
        selfLogin = state.selfLogin,
        selfColor = state.selfColor,
        onPickColor = viewModel::sendChatMessage,
        canSend = state.isLoggedIn,
        textScale = state.chatTextScale,
        roomModes = chat.modes,
        badges = state.badges,
        showBadges = state.showBadges,
        replyingTo = state.replyingTo,
        onReply = viewModel::startReply,
        onCancelReply = viewModel::cancelReply,
        userCard = state.userCard,
        onOpenUserCard = viewModel::openUserCard,
        onDismissUserCard = viewModel::dismissUserCard,
        onUploadImage = viewModel::uploadImage,
        imageUploadProgress = state.imageUploadProgress,
        imageUploadNoticeSeen = state.imageUploadNoticeSeen,
        onAcceptImageUploadNotice = viewModel::acceptImageUploadNotice,
        imageUploads = viewModel.imageUploads,
        modifier = modifier,
    )
}

/**
 * Android 13+ asks before an app may post notifications, and background play
 * lives in one, so ask when a stream opens with it switched on. Playback never
 * waits on the answer: a refusal only hides the notification, and Android stops
 * showing the prompt by itself once the viewer has declined it twice.
 */
@Composable
private fun BackgroundPlayNotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val backgroundPlayback = koinInject<BackgroundPlayback>()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (backgroundPlayback.enabled && !granted) {
            runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
}

/**
 * Avatar, name and category, mirroring the desktop watch page's top bar, plus
 * the go-live bell so alerts can be turned on while watching. The viewer count
 * is not repeated here: it rides on the player's LIVE pill, the one place that
 * is on screen in every layout (this row is portrait only). No
 * follow action here: unlike desktop's `StreamViewModel`, the Android one exposes
 * no `isFollowed`/`toggleFollow`, so a follow button would be chrome with nothing
 * behind it. Left out rather than faked.
 */
@Composable
private fun ChannelHeaderRow(
    channel: com.puretv.twitch.core.model.ChannelInfo,
    streamInfo: com.puretv.twitch.core.model.StreamInfo?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val bell = rememberAlertBell(channel.login, channel.displayName)
    Row(
        modifier = modifier.fillMaxWidth().clickable(onClickLabel = tr(Str.StreamCardInfo), onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            model = channel.profileImageUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(44.dp).clip(CircleShape).background(c.surfaceHigh),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                channel.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = c.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            streamInfo?.let { info ->
                Text(
                    info.gameName.takeIf { it.isNotBlank() } ?: tr(Str.NoCategory),
                    style = PureTvType.data,
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            bell.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.primary, maxLines = 2) }
        }
        ExpressiveIconButton(
            icon = if (bell.on) ExpressiveIcons.NotifyOn else ExpressiveIcons.Notify,
            contentDescription = tr(if (bell.on) Str.AlertsTurnOff else Str.AlertsTurnOnChannel),
            onClick = bell.toggle,
            tint = if (bell.on) c.primary else null,
        )
    }
}

@Composable
private fun PlayerArea(
    playableUrl: String?,
    lowLatency: Boolean,
    playbackError: String?,
    quality: StreamQuality,
    audioNormalizer: Boolean,
    adBlockStatus: com.puretv.twitch.core.adblock.AdBlockStatus,
    adBreakEndsAtMs: Long? = null,
    viewerCount: Long?,
    streamTitle: String?,
    onOpenCard: () -> Unit,
    fullscreen: Boolean,
    chatVisible: Boolean,
    resizeMode: Int,
    fillScreen: Boolean,
    onBack: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onToggleFill: () -> Unit,
    onToggleChat: () -> Unit,
    onToggleAudioNormalizer: () -> Unit,
    onRetry: () -> Unit,
    onSelectQuality: (StreamQuality) -> Unit,
    isInPip: Boolean,
    metadata: MediaMetadata,
    playTicket: TwitchPlayer.PlayTicket,
    swipe: PlayerSwipeState,
    swipeEnabled: Boolean,
    minimises: Boolean,
    swipeToMinimise: Boolean,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    // Keep the top controls clear of the status bar / notch in portrait and
    // windowed landscape. In fullscreen the system bars are hidden, so no inset.
    val topInset = if (fullscreen) Modifier else Modifier.windowInsetsPadding(WindowInsets.statusBars)

    // Overlay chrome (back, pills, badges) tracks the player controller: it shows
    // on a tap and fades out with the controller after ~3s so it does not persist
    // over the video. Starts visible (the controller auto-shows on attach). Play/
    // pause itself is drawn by ExoPlayer's own PlayerView controller (useController
    // below), which owns that state; this overlay only adds the chrome around it.
    var controlsVisible by remember { mutableStateOf(true) }

    Box(
        modifier = modifier
            .background(Color.Black)
            .playerSwipeGestures(swipe, enabled = swipeEnabled && !isInPip)
            // Inside the brightness and volume swipes, which keep every drag they apply to.
            .swipeDownToMinimise(enabled = swipeToMinimise && !isInPip, onMinimise = onBack),
    ) {
        // In PiP the controller is hidden too: the small window is video only.
        PlayerSurface(
            playableUrl = playableUrl,
            useController = !isInPip,
            resizeMode = resizeMode,
            // Double-tap the video to go fullscreen, and again to come back to the player
            // with chat, in portrait and landscape alike. Fill-to-edge is the aspect button
            // in the fullscreen controls.
            onDoubleTap = onToggleFullscreen,
            onControlsVisibilityChanged = { controlsVisible = it },
            metadata = metadata,
            lowLatency = lowLatency,
            ticket = playTicket,
            showBuffering = playbackError == null,
            bufferingSize = if (isInPip) 36.dp else 80.dp,
            modifier = Modifier.fillMaxSize(),
        )

        // All chrome is suppressed in PiP so the floating window shows only video.
        if (!isInPip) {
            // Resolution failed: keep the error + Retry + Back visible always (do
            // NOT auto-hide) so the user can recover. It fades in over the video
            // and out again on a successful retry, rather than cutting.
            val error = playbackError
            val lastError = remember { arrayOf("") }
            if (error != null) lastError[0] = error
            AnimatedVisibility(
                visible = error != null,
                enter = PureTvMotion.SwapEnter,
                exit = PureTvMotion.SwapExit,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxSize().background(Color.Black).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    ) {
                        Text(
                            lastError[0],
                            color = c.onSurface,
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                        )
                        ExpressiveButton(
                            text = tr(Str.TryAgain),
                            onClick = onRetry,
                            style = ExpressiveButtonStyle.Filled,
                            size = ExpressiveButtonSize.Medium,
                        )
                    }
                    PlayerBackButton(onClick = onBack, minimises = false, modifier = Modifier.align(Alignment.TopStart).then(topInset).padding(6.dp))
                }
            }
            run {
                // Playing: the whole chrome group fades in/out with the controls.
                AnimatedVisibility(
                    visible = controlsVisible && error == null,
                    enter = PureTvMotion.ControlsEnter,
                    exit = PureTvMotion.ControlsExit,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        PlayerBackButton(onClick = onBack, minimises = minimises, modifier = Modifier.align(Alignment.TopStart).then(topInset).padding(6.dp))

                        // The stream title, one line under the top row; tap for the whole card.
                        streamTitle?.let { title ->
                            Box(Modifier.align(Alignment.TopStart).then(topInset).padding(start = 12.dp, end = 12.dp, top = 58.dp)) {
                                Text(
                                    title,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color.Black.copy(alpha = 0.55f))
                                        .clickable(onClickLabel = tr(Str.StreamCardInfo), onClick = onOpenCard)
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }

                        PlayerControlsGroup(
                            quality = quality,
                            onSelectQuality = onSelectQuality,
                            chatVisible = chatVisible,
                            fullscreen = fullscreen,
                            fillScreen = fillScreen,
                            onToggleChat = onToggleChat,
                            audioNormalizer = audioNormalizer,
                            onToggleAudioNormalizer = onToggleAudioNormalizer,
                            onToggleFill = onToggleFill,
                            onToggleFullscreen = onToggleFullscreen,
                            modifier = Modifier.align(Alignment.TopEnd).then(topInset).padding(6.dp),
                        )

                        AdBlockPill(
                            status = adBlockStatus,
                            breakEndsAtMs = adBreakEndsAtMs,
                            onClick = {},
                            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                        )

                        // The only viewer count on the watch screen (see ChannelHeaderRow).
                        viewerCount?.let { count ->
                            LivePill(
                                trailing = formatViewerCount(count),
                                pulse = false,
                                rollCount = true,
                                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                            )
                        }
                    }
                }
            }
            PlayerSwipeIndicator(
                state = swipe,
                modifier = Modifier.align(Alignment.TopCenter).then(topInset).padding(top = 52.dp),
            )
        }
    }
}

/**
 * Round scrim button for chrome that floats directly over the video (back,
 * mirrors [AdBlockPill]'s own contrast handling): a translucent black circle
 * with a white glyph reads over any frame the stream throws at it, which a
 * theme role tuned for the app's own dark surfaces would not guarantee.
 */
@Composable
private fun PlayerBackButton(onClick: () -> Unit, minimises: Boolean, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(44.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 22.dp,
                pressRadius = PureTvTheme.shapes.pillMorph,
                color = Color.Black.copy(alpha = 0.45f),
            ),
    ) {
        // With the mini player on, leaving keeps the stream playing: a chevron down says so.
        Icon(
            if (minimises) ExpressiveIcons.ExpandMore else ExpressiveIcons.Back,
            contentDescription = tr(if (minimises) Str.Minimise else Str.Back),
            tint = Color.White,
            modifier = Modifier.size(if (minimises) 26.dp else 22.dp),
        )
    }
}

/**
 * The welded quality/chat/audio/fill/fullscreen cluster: one 28dp-radius `surfaceHigh`
 * bar with 1dp `outlineVariant` dividers between square segments, matching the
 * desktop controls bar's `ConnectedControlsGroup`. Fill/Fit only matters once
 * fullscreen owns the whole display, so that segment only appears there.
 */
@Composable
private fun PlayerControlsGroup(
    quality: StreamQuality,
    onSelectQuality: (StreamQuality) -> Unit,
    chatVisible: Boolean,
    fullscreen: Boolean,
    fillScreen: Boolean,
    onToggleChat: () -> Unit,
    audioNormalizer: Boolean,
    onToggleAudioNormalizer: () -> Unit,
    onToggleFill: () -> Unit,
    onToggleFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(c.surfaceHigh),
    ) {
        QualityMenuButton(quality = quality, onSelect = onSelectQuality)
        GroupDivider()
        ControlsGroupButton(
            icon = ExpressiveIcons.Chat,
            contentDescription = tr(if (chatVisible) Str.HideChat else Str.ShowChat),
            onClick = onToggleChat,
            tint = if (chatVisible) c.primary else null,
        )
        GroupDivider()
        // The same flag as Settings > Even out loud and quiet audio, applied live.
        ControlsGroupButton(
            icon = ExpressiveIcons.Tune,
            contentDescription = tr(if (audioNormalizer) Str.EvenAudioOnDesc else Str.EvenAudioOffDesc),
            onClick = onToggleAudioNormalizer,
            tint = if (audioNormalizer) c.primary else null,
        )
        // The bar grows to make room rather than jumping wider.
        AnimatedVisibility(visible = fullscreen, enter = PureTvMotion.LabelEnter, exit = PureTvMotion.LabelExit) {
            Row {
                GroupDivider()
                ControlsGroupButton(
                    icon = ExpressiveIcons.AspectRatio,
                    contentDescription = tr(if (fillScreen) Str.FitToScreen else Str.FillScreen),
                    onClick = onToggleFill,
                    tint = if (fillScreen) c.primary else null,
                )
            }
        }
        GroupDivider()
        ControlsGroupButton(
            icon = if (fullscreen) ExpressiveIcons.FullscreenExit else ExpressiveIcons.Fullscreen,
            contentDescription = tr(if (fullscreen) Str.ExitFullscreen else Str.Fullscreen),
            onClick = onToggleFullscreen,
        )
    }
}

/**
 * Quality picker: Auto lets the player follow the connection, Source always
 * plays the original, Audio only drops the picture. The pick is applied at once
 * and, except Audio only, becomes the quality the next stream opens at.
 */
@Composable
private fun QualityMenuButton(quality: StreamQuality, onSelect: (StreamQuality) -> Unit) {
    val c = PureTvTheme.colors
    var open by remember { mutableStateOf(false) }
    Box {
        ControlsGroupButton(
            icon = ExpressiveIcons.Quality,
            contentDescription = tr(Str.QualityDesc, "quality" to quality.label),
            onClick = { open = true },
            tint = if (quality != StreamQuality.AUTO) c.primary else null,
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.surfaceHigh) {
            StreamQuality.entries.sortedBy { it.sortOrder }.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            option.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (option == quality) c.primary else c.onSurface,
                        )
                    },
                    onClick = {
                        open = false
                        if (option != quality) onSelect(option)
                    },
                )
            }
        }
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
) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 0.dp,
                pressRadius = 0.dp,
                color = Color.Transparent,
            ),
    ) {
        // On/off toggles here (chat, audio, fill) shift colour softly, not in one frame.
        val shownTint by animateColorAsState(
            targetValue = tint ?: c.onSurface,
            animationSpec = tween(PureTvMotion.Medium, easing = PureTvMotion.Standard),
            label = "controlTint",
        )
        Crossfade(targetState = icon, animationSpec = tween(PureTvMotion.Fast), label = "controlGlyph") { glyph ->
            Icon(glyph, contentDescription = contentDescription, tint = shownTint, modifier = Modifier.size(22.dp))
        }
    }
}

/** Settings > Keep playing in a mini player, as it is now. */
@Composable
private fun rememberMiniPlayerEnabled(): Boolean {
    val store = koinInject<AppSettingsStore>()
    val enabled = remember(store) { store.flow.map { it.miniPlayerOnLeave }.distinctUntilChanged() }
    return enabled.collectAsState(initial = true).value
}
