package com.puretv.twitch.android.ui.screens

import android.app.Activity
import android.content.res.Configuration
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import com.puretv.twitch.android.LocalIsInPip
import com.puretv.twitch.android.player.PlayerSurface
import com.puretv.twitch.android.player.SeekBurst
import com.puretv.twitch.android.player.TwitchPlayer
import com.puretv.twitch.android.ui.VodLaunch
import com.puretv.twitch.android.ui.VodPlayerUiState
import com.puretv.twitch.android.ui.VodPlayerViewModel
import com.puretv.twitch.android.ui.components.ChatPanel
import com.puretv.twitch.android.ui.components.ExpressiveButton
import com.puretv.twitch.android.ui.components.ExpressiveButtonSize
import com.puretv.twitch.android.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.android.ui.components.ExpressiveIcons
import com.puretv.twitch.android.ui.components.PlayerLayout
import com.puretv.twitch.android.ui.components.PlayerSwipeIndicator
import com.puretv.twitch.android.ui.components.PlayerSwipeState
import com.puretv.twitch.android.ui.components.SeekBurstIndicator
import com.puretv.twitch.android.ui.components.StoryboardPreview
import com.puretv.twitch.android.ui.components.doubleTapSeekGestures
import com.puretv.twitch.android.ui.components.expressiveClickable
import com.puretv.twitch.android.ui.components.playerSwipeGestures
import com.puretv.twitch.android.ui.components.rememberPlayerSwipeGesturesEnabled
import com.puretv.twitch.android.ui.components.rememberPlayerSwipeState
import com.puretv.twitch.android.ui.fullVideoLaunch
import com.puretv.twitch.android.ui.theme.PureTvMotion
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.MutedSegment
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.vod.MutedStretches
import com.puretv.twitch.core.vod.VodFormat
import com.puretv.twitch.core.vod.VodSpeed
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

/**
 * A past broadcast. Portrait stacks the player over the title; landscape and
 * fullscreen give the video the whole screen. The controls are drawn here (not
 * by PlayerView) so the seek bar can be ours: play/pause, back and forward 10
 * seconds, a scrubber over the whole video, and a double tap on the left or
 * right third of the picture to skip 10 seconds that way (more taps add more).
 * Vertical swipes set brightness (left) and volume (right), as on live.
 */
@OptIn(UnstableApi::class)
@Composable
fun VodPlayerScreen(
    launch: VodLaunch,
    onBack: () -> Unit,
    // A clip's "Watch full video at this moment": its broadcast, from where the clip starts.
    onOpenVod: (VodLaunch) -> Unit = {},
) {
    val viewModel: VodPlayerViewModel = koinViewModel(parameters = { parametersOf(launch) })
    val state by viewModel.state.collectAsState()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isInPip = LocalIsInPip.current
    val c = PureTvTheme.colors

    var fullscreen by rememberSaveable { mutableStateOf(false) }
    // A clip has no chat replay: no pane, no button, no polling.
    var chatVisible by rememberSaveable { mutableStateOf(!launch.isClip) }
    // Owned here rather than by the player area, which leaves composition on rotation.
    val swipe = rememberPlayerSwipeState(isInPip)
    val swipeEnabled = rememberPlayerSwipeGesturesEnabled()
    val showChat = chatVisible && !launch.isClip && !fullscreen && !isInPip

    // The replay follows the playback position. Polled once a second, and only
    // while the pane is on screen, so a hidden chat costs no wakeups.
    val twitchPlayer = koinInject<TwitchPlayer>()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(showChat) {
        // Not while the screen is stopped (app in the background, screen off).
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (showChat) {
                viewModel.onChatPosition(twitchPlayer.exoPlayer.currentPosition.coerceAtLeast(0L) / 1000)
                delay(1_000)
            }
        }
    }

    // A go-live stream can be stacked on this video and empty the shared player on
    // its way out; coming back in front, the video starts again where it was.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> viewModel.onScreenPaused()
                Lifecycle.Event.ON_RESUME -> viewModel.onScreenResumed()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val chatMessages by viewModel.chatMessages.collectAsState()
    val chatError by viewModel.chatError.collectAsState()
    val chatPane: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier = modifier) {
            if (chatError != null) {
                Text(
                    chatError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            ChatPanel(
                messages = chatMessages,
                onSend = {},
                canSend = false,
                noComposerText = tr(Str.ChatReplay),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }

    // Same immersive handling as the live player: bars hidden in fullscreen,
    // always restored on the way out.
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

    val playerArea: @Composable (Modifier) -> Unit = { modifier ->
        VodPlayerArea(
            state = state,
            fullscreen = fullscreen,
            isInPip = isInPip,
            onBack = onBack,
            onToggleFullscreen = { fullscreen = !fullscreen },
            chatVisible = chatVisible,
            onToggleChat = { chatVisible = !chatVisible },
            onToggleAudioNormalizer = { viewModel.toggleAudioNormalizer() },
            onRetry = viewModel::retry,
            onSelectQuality = viewModel::setQuality,
            onSelectSpeed = viewModel::setSpeed,
            onResume = viewModel::resume,
            onStartOver = viewModel::startOver,
            isClip = launch.isClip,
            onOpenVod = onOpenVod,
            swipe = swipe,
            swipeEnabled = swipeEnabled,
            modifier = modifier,
        )
    }

    // The video keeps one slot through rotation, fullscreen and PiP (see
    // PlayerLayout), so none of them rebuilds the surface. Portrait sits below
    // the status bar, like the live player: its icons sat on the video.
    val sideBySide = isLandscape || fullscreen
    PlayerLayout(
        sideBySide = sideBySide,
        isInPip = isInPip,
        sideShare = VOD_CHAT_SHARE,
        sideOpen = showChat,
        modifier = Modifier
            .fillMaxSize()
            .background(if (sideBySide || isInPip) Color.Black else c.surfaceLowest)
            .then(if (sideBySide || isInPip) Modifier else Modifier.windowInsetsPadding(WindowInsets.statusBars))
            .navigationBarsPadding(),
        player = playerArea,
        side = { chatPane(Modifier.weight(1f).fillMaxHeight().background(c.surfaceLowest)) },
        below = {
            VodTitleBlock(launch = launch, state = state)
            AnimatedVisibility(
                visible = showChat,
                enter = PureTvMotion.SwapEnter,
                exit = PureTvMotion.SwapExit,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                chatPane(Modifier.fillMaxSize())
            }
        },
    )
}

@Composable
private fun VodTitleBlock(launch: VodLaunch, state: VodPlayerUiState) {
    val c = PureTvTheme.colors
    val clip = state.clip
    // A clip names its channel and who clipped it; a video its channel. The looked-up
    // title stands in when the launch had none (a clip's full video).
    val title = when {
        launch.isClip -> (clip?.title ?: launch.title).ifBlank { tr(Str.Clip) }
        else -> launch.title.ifBlank { state.videoTitle ?: tr(Str.HistoryUntitledVideo) }
    }
    val byline = if (clip != null) {
        listOfNotNull(
            clip.broadcasterName.ifBlank { clip.broadcasterLogin }.takeIf { it.isNotBlank() },
            clip.creatorName.takeIf { it.isNotBlank() }?.let { tr(Str.ClippedBy, "name" to it) },
        ).joinToString("  ·  ")
    } else {
        launch.channelLogin
    }
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = c.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(byline, style = PureTvType.data, color = c.onSurfaceVariant, maxLines = 1)
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VodPlayerArea(
    state: VodPlayerUiState,
    fullscreen: Boolean,
    isInPip: Boolean,
    onBack: () -> Unit,
    onToggleFullscreen: () -> Unit,
    chatVisible: Boolean,
    onToggleChat: () -> Unit,
    onToggleAudioNormalizer: () -> Unit,
    onRetry: () -> Unit,
    onSelectQuality: (StreamQuality) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onResume: () -> Unit,
    onStartOver: () -> Unit,
    isClip: Boolean,
    onOpenVod: (VodLaunch) -> Unit,
    swipe: PlayerSwipeState,
    swipeEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val twitchPlayer = koinInject<TwitchPlayer>()
    val player = twitchPlayer.exoPlayer
    val topInset = if (fullscreen) Modifier else Modifier.windowInsetsPadding(WindowInsets.statusBars)

    var controlsVisible by remember { mutableStateOf(true) }
    // Whether the button offers Pause. Not player.isPlaying, which is false while
    // buffering: the button showed Play then, and pressing it did nothing.
    var isPlaying by remember { mutableStateOf(!Util.shouldShowPlayButton(player)) }
    // Media3 says when a file has played through; for a clip that brings up its end card.
    var ended by remember { mutableStateOf(player.playbackState == Player.STATE_ENDED) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    // Where the scrubber thumb is while a finger drags it; null when not dragging.
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    var lastTouchAt by remember { mutableLongStateOf(0L) }
    // The run of skip taps in progress, if any (see doubleTapSeekGestures).
    val seekBurst = remember { mutableStateOf<SeekBurst?>(null) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
                    )
                ) {
                    isPlaying = !Util.shouldShowPlayButton(player)
                    ended = player.playbackState == Player.STATE_ENDED
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // The position is only read while someone can see it: never with the
    // controls hidden or in the PiP window, so a long VOD costs no wakeups.
    LaunchedEffect(controlsVisible, isInPip) {
        while (controlsVisible && !isInPip) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
            delay(POSITION_POLL_MS)
        }
    }

    // Controls fade 3 s after the last touch while playing; never mid-drag.
    LaunchedEffect(controlsVisible, isPlaying, scrubMs == null, lastTouchAt) {
        if (controlsVisible && isPlaying && scrubMs == null) {
            delay(CONTROLS_TIMEOUT_MS)
            controlsVisible = false
        }
    }

    fun seekBy(deltaMs: Long) {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        val target = (player.currentPosition + deltaMs).coerceIn(0L, duration)
        player.seekTo(target)
        positionMs = target
        lastTouchAt = System.currentTimeMillis()
    }

    // The seek bar row along the bottom is left to the slider.
    Box(
        modifier = modifier
            .background(Color.Black)
            .playerSwipeGestures(swipe, enabled = swipeEnabled && !isInPip, bottomDeadZone = 64.dp),
    ) {
        PlayerSurface(
            playableUrl = state.playableUrl,
            useController = false,
            startsPlayback = false,
            // The ring circles the play button, which sits where it spins.
            showBuffering = state.error == null,
            bufferingSize = if (isInPip) 36.dp else 80.dp,
            modifier = Modifier.fillMaxSize(),
        )

        if (!isInPip) {
            // One tap shows or hides the controls; a double tap skips 10 s back
            // on the left third, forward on the right, and each tap after it
            // skips 10 s more.
            Box(
                modifier = Modifier.fillMaxSize().doubleTapSeekGestures(
                    burst = seekBurst,
                    onTap = {
                        controlsVisible = !controlsVisible
                        lastTouchAt = System.currentTimeMillis()
                    },
                    onSeekBy = ::seekBy,
                ),
            )
            SeekBurstIndicator(seekBurst)
        }

        // The offer stays until answered: it is the only way back to the saved spot.
        val offer = state.resumeOfferMs
        // Held so the label does not change to 0:00 while the offer animates away.
        val lastOffer = remember { LongArray(1) }
        if (offer != null) lastOffer[0] = offer
        // The buttons stay on screen while they animate away; a second tap must do nothing.
        var answered by remember(offer) { mutableStateOf(false) }
        AnimatedVisibility(
            visible = !isInPip && offer != null && state.error == null,
            enter = PureTvMotion.BannerEnter,
            exit = PureTvMotion.BannerExit,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 56.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExpressiveButton(
                    text = tr(Str.ResumeFromPlain, "time" to VodFormat.timecode(lastOffer[0])),
                    onClick = { if (!answered) { answered = true; onResume() } },
                    style = ExpressiveButtonStyle.Filled,
                    size = ExpressiveButtonSize.Small,
                )
                ExpressiveButton(
                    text = tr(Str.StartOver),
                    onClick = { if (!answered) { answered = true; onStartOver() } },
                    style = ExpressiveButtonStyle.Tonal,
                    size = ExpressiveButtonSize.Small,
                )
            }
        }

        // The error fades in over the picture and away again on a successful
        // retry; the text is held so it does not empty while fading out.
        val error = state.error
        val lastError = remember { arrayOf("" to false) }
        if (error != null) lastError[0] = error to state.errorIsPermanent
        AnimatedVisibility(
            visible = !isInPip && error != null,
            enter = PureTvMotion.SwapEnter,
            exit = PureTvMotion.SwapExit,
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                VodErrorPanel(message = lastError[0].first, permanent = lastError[0].second, onRetry = onRetry, onBack = onBack)
                VodScrimButton(
                    icon = ExpressiveIcons.Back,
                    contentDescription = tr(Str.Back),
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.TopStart).then(topInset).padding(6.dp),
                )
            }
        }
        if (!isInPip) {
            AnimatedVisibility(
                visible = controlsVisible && error == null,
                enter = PureTvMotion.ControlsEnter,
                exit = PureTvMotion.ControlsExit,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
                    VodScrimButton(
                        icon = ExpressiveIcons.Back,
                        contentDescription = tr(Str.Back),
                        onClick = onBack,
                        modifier = Modifier.align(Alignment.TopStart).then(topInset).padding(6.dp),
                    )
                    Row(
                        modifier = Modifier.align(Alignment.TopEnd).then(topInset).padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (!isClip) {
                            VodScrimButton(
                                icon = ExpressiveIcons.Chat,
                                contentDescription = tr(if (chatVisible) Str.HideChat else Str.ShowChat),
                                onClick = onToggleChat,
                                tint = if (chatVisible) PureTvTheme.colors.primary else Color.White,
                            )
                        }
                        VodScrimButton(
                            icon = ExpressiveIcons.Tune,
                            contentDescription = tr(if (state.audioNormalizer) Str.EvenAudioOnDesc else Str.EvenAudioOffDesc),
                            onClick = onToggleAudioNormalizer,
                            tint = if (state.audioNormalizer) PureTvTheme.colors.primary else Color.White,
                        )
                        VodQualityButton(
                            quality = state.quality,
                            onSelect = onSelectQuality,
                            speed = state.speed,
                            onSelectSpeed = onSelectSpeed,
                        )
                        VodScrimButton(
                            icon = if (fullscreen) ExpressiveIcons.FullscreenExit else ExpressiveIcons.Fullscreen,
                            contentDescription = tr(if (fullscreen) Str.ExitFullscreen else Str.Fullscreen),
                            onClick = onToggleFullscreen,
                        )
                    }
                    // At a clip's end its card offers Replay in the middle instead.
                    if (!(isClip && ended)) Row(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VodScrimButton(ExpressiveIcons.Back10, tr(Str.Back10), { seekBy(-SKIP_MS) })
                        VodScrimButton(
                            icon = if (isPlaying) ExpressiveIcons.Pause else ExpressiveIcons.Play,
                            contentDescription = tr(if (isPlaying) Str.Pause else Str.Play),
                            morphIcon = true,
                            onClick = {
                                // Pauses while buffering too, and after the notification's Stop
                                // (an idle player) prepares again so Play does something.
                                Util.handlePlayPauseButtonAction(player)
                                lastTouchAt = System.currentTimeMillis()
                            },
                            boxSize = 64,
                        )
                        VodScrimButton(ExpressiveIcons.Forward10, tr(Str.Forward10), { seekBy(SKIP_MS) })
                    }
                    // The frame at the dragged spot, floating above the bar.
                    val dragging = scrubMs
                    val sb = state.storyboard
                    if (dragging != null && sb != null && durationMs > 0) {
                        StoryboardPreview(
                            storyboard = sb,
                            positionMs = dragging,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
                        )
                    }
                    VodSeekBar(
                        positionMs = scrubMs ?: positionMs,
                        durationMs = durationMs,
                        mutedSegments = state.mutedSegments,
                        onScrub = { scrubMs = it },
                        onScrubDone = {
                            scrubMs?.let { target ->
                                player.seekTo(target)
                                positionMs = target
                            }
                            scrubMs = null
                            lastTouchAt = System.currentTimeMillis()
                        },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }
        // Over the controls' scrim, so it reads whether or not they are showing.
        if (!isInPip && isClip) {
            AnimatedVisibility(
                visible = ended && state.error == null,
                enter = PureTvMotion.SwapEnter,
                exit = PureTvMotion.SwapExit,
                modifier = Modifier.align(Alignment.Center),
            ) {
                val full = state.clip?.fullVideoLaunch()
                ClipEndCard(
                    onReplay = {
                        player.seekTo(0L)
                        player.play()
                        lastTouchAt = System.currentTimeMillis()
                    },
                    onWatchVod = full?.let { launch -> { onOpenVod(launch) } },
                )
            }
        }
        if (!isInPip) {
            PlayerSwipeIndicator(
                state = swipe,
                modifier = Modifier.align(Alignment.TopCenter).then(topInset).padding(top = 52.dp),
            )
        }
    }
}

/**
 * The scrubber over the whole video, with the position and length either side.
 * Stretches whose audio Twitch muted for copyright are marked on the track, so a
 * silent patch isn't mistaken for a broken player. Display only.
 */
@Composable
private fun VodSeekBar(
    positionMs: Long,
    durationMs: Long,
    mutedSegments: List<MutedSegment>,
    onScrub: (Long) -> Unit,
    onScrubDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val colors = SliderDefaults.colors(
        thumbColor = c.primary,
        activeTrackColor = c.primary,
        inactiveTrackColor = Color.White.copy(alpha = 0.3f),
    )
    val interaction = remember { MutableInteractionSource() }
    val muted = remember(mutedSegments, durationMs) { MutedStretches.onBar(mutedSegments, durationMs) }
    val mutedColor = c.tertiary.copy(alpha = 0.85f)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(VodFormat.timecode(positionMs), style = PureTvType.dataSmall, color = Color.White)
        Slider(
            value = if (durationMs > 0) positionMs.coerceIn(0L, durationMs).toFloat() else 0f,
            onValueChange = { onScrub(it.toLong()) },
            onValueChangeFinished = onScrubDone,
            valueRange = 0f..(durationMs.coerceAtLeast(1L).toFloat()),
            enabled = durationMs > 0,
            colors = colors,
            interactionSource = interaction,
            thumb = { SliderDefaults.Thumb(interactionSource = interaction, colors = colors, enabled = durationMs > 0) },
            track = { sliderState ->
                SliderDefaults.Track(
                    sliderState = sliderState,
                    colors = colors,
                    enabled = durationMs > 0,
                    // A thin band along the bottom of the track, under the thumb's reach.
                    modifier = Modifier.drawWithContent {
                        drawContent()
                        val band = 3.dp.toPx()
                        muted.forEach { s ->
                            drawRect(
                                color = mutedColor,
                                topLeft = Offset(size.width * s.start, size.height - band),
                                size = Size(size.width * (s.end - s.start), band),
                            )
                        }
                    },
                )
            },
            modifier = Modifier.weight(1f),
        )
        Text(VodFormat.timecode(durationMs), style = PureTvType.dataSmall, color = Color.White)
    }
}

/** Why the video will not play, with Try again unless trying again cannot help. */
@Composable
private fun VodErrorPanel(message: String, permanent: Boolean, onRetry: () -> Unit, onBack: () -> Unit) {
    val c = PureTvTheme.colors
    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(message, color = c.onSurface, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        ExpressiveButton(
            text = tr(if (permanent) Str.GoBack else Str.TryAgain),
            onClick = if (permanent) onBack else onRetry,
            style = ExpressiveButtonStyle.Filled,
            size = ExpressiveButtonSize.Medium,
        )
    }
}

/**
 * Picks the video quality. Audio only is left out: it is a live-stream choice,
 * and a VOD keeps its picture. The pick is kept for next time, like on live.
 * The same menu sets the playback speed, which only past broadcasts have.
 */
@Composable
private fun VodQualityButton(
    quality: StreamQuality,
    onSelect: (StreamQuality) -> Unit,
    speed: Float,
    onSelectSpeed: (Float) -> Unit,
) {
    val c = PureTvTheme.colors
    var open by remember { mutableStateOf(false) }
    Box {
        VodScrimButton(
            icon = ExpressiveIcons.Quality,
            contentDescription = tr(Str.QualitySpeedDesc, "quality" to quality.label, "speed" to VodSpeed.label(speed)),
            onClick = { open = true },
            tint = if (quality != StreamQuality.AUTO || speed != VodSpeed.NORMAL) c.primary else Color.White,
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.surfaceHigh) {
            StreamQuality.entries.filter { it != StreamQuality.AUDIO_ONLY }.sortedBy { it.sortOrder }.forEach { option ->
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
            HorizontalDivider(color = c.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
            Text(
                tr(Str.MenuSpeed),
                style = MaterialTheme.typography.labelMedium,
                color = c.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
            VodSpeed.OPTIONS.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            VodSpeed.label(option),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (option == speed) c.primary else c.onSurface,
                        )
                    },
                    onClick = {
                        open = false
                        if (option != speed) onSelectSpeed(option)
                    },
                )
            }
        }
    }
}

/**
 * Round scrim button for chrome over the video: a translucent black circle with
 * a white glyph reads over any frame (the same treatment as the live player's
 * back button).
 */
@Composable
private fun VodScrimButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    boxSize: Int = 44,
    tint: Color = Color.White,
    morphIcon: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(boxSize.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = (boxSize / 2).dp,
                pressRadius = PureTvTheme.shapes.pillMorph,
                color = Color.Black.copy(alpha = 0.45f),
            ),
    ) {
        if (morphIcon) {
            // Play and pause swap with a quick scale pop rather than a hard cut.
            AnimatedContent(
                targetState = icon,
                transitionSpec = {
                    (fadeIn(tween(PureTvMotion.Medium, easing = PureTvMotion.Standard)) +
                        scaleIn(tween(PureTvMotion.Medium, easing = PureTvMotion.Standard), initialScale = 0.7f)) togetherWith
                        (fadeOut(tween(PureTvMotion.Fast)) + scaleOut(tween(PureTvMotion.Fast), targetScale = 0.7f))
                },
                label = "vodScrimIcon",
            ) { glyph ->
                Icon(glyph, contentDescription = contentDescription, tint = tint, modifier = Modifier.size((boxSize / 2).dp))
            }
        } else {
            Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size((boxSize / 2).dp))
        }
    }
}

private const val SKIP_MS = 10_000L
/** The chat replay's share of the width beside the video. */
private const val VOD_CHAT_SHARE = 0.38f
private const val POSITION_POLL_MS = 500L
private const val CONTROLS_TIMEOUT_MS = 3_000L

/**
 * What a clip shows once it has played through: Replay and, when Twitch knows where
 * the clip sits in its broadcast, the way into that broadcast at that moment. A
 * card of its own (not the controls' scrim) so it reads over any last frame.
 */
@Composable
private fun ClipEndCard(onReplay: () -> Unit, onWatchVod: (() -> Unit)?) {
    Column(
        modifier = Modifier
            .padding(24.dp)
            .clip(PureTvTheme.shapes.cardShape)
            .background(Color.Black.copy(alpha = 0.6f))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ExpressiveButton(
            text = tr(Str.Replay),
            onClick = onReplay,
            style = ExpressiveButtonStyle.Filled,
            size = ExpressiveButtonSize.Medium,
            icon = ExpressiveIcons.Play,
        )
        if (onWatchVod != null) {
            ExpressiveButton(
                text = tr(Str.WatchFullVideo),
                onClick = onWatchVod,
                style = ExpressiveButtonStyle.Tonal,
                size = ExpressiveButtonSize.Medium,
            )
        } else {
            Text(tr(Str.FullBroadcastGone), style = PureTvType.data, color = Color.White)
        }
    }
}
