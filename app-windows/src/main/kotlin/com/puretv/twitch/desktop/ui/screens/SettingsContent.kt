package com.puretv.twitch.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.isTraySupported
import com.puretv.twitch.core.audio.AudioBoost
import com.puretv.twitch.core.audio.AudioLevelling
import com.puretv.twitch.core.i18n.LanguageSetting
import com.puretv.twitch.core.support.ProblemReport
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.ChatTextSize
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.notify.GoLiveAlerts
import com.puretv.twitch.core.stream.DROPS_PAGE_URL
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.platform.AppRestart
import com.puretv.twitch.desktop.platform.OverlayHooks
import com.puretv.twitch.desktop.platform.RenderChoice
import com.puretv.twitch.desktop.platform.VideoOutputChoice
import com.puretv.twitch.desktop.platform.Diagnostics
import com.puretv.twitch.desktop.platform.Sandbox
import com.puretv.twitch.desktop.platform.LoginStartup
import com.puretv.twitch.desktop.platform.RtxGpu
import com.puretv.twitch.desktop.platform.WindowChrome
import com.puretv.twitch.desktop.platform.openInBrowser
import com.puretv.twitch.desktop.player.DesktopPlayerProvider
import com.puretv.twitch.desktop.player.LocalStreamProxy
import com.puretv.twitch.desktop.player.RtxHdrState
import com.puretv.twitch.desktop.player.RtxVideoStatus
import com.puretv.twitch.desktop.player.SuperResolutionState
import com.puretv.twitch.desktop.ui.LocalAwtWindow
import com.puretv.twitch.desktop.ui.SettingsViewModel
import com.puretv.twitch.desktop.ui.LiveOpen
import com.puretv.twitch.desktop.ui.chat.ChatLayout
import com.puretv.twitch.desktop.ui.chat.ChatPlacement
import com.puretv.twitch.desktop.ui.components.AnimatedReveal
import com.puretv.twitch.desktop.ui.components.ExpressiveButton
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonSize
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.desktop.ui.components.ExpressiveDivider
import com.puretv.twitch.desktop.ui.components.ExpressiveFilterChip
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.ExpressivePanel
import com.puretv.twitch.desktop.ui.components.ExpressiveSlider
import com.puretv.twitch.desktop.ui.components.ExpressiveSwitch
import com.puretv.twitch.desktop.ui.components.FollowsBackupPanel
import com.puretv.twitch.desktop.ui.components.PageTitle
import com.puretv.twitch.desktop.ui.components.RtxVideoText
import com.puretv.twitch.desktop.ui.components.SegmentedToggle
import com.puretv.twitch.desktop.ui.components.VideoOverlay
import com.puretv.twitch.desktop.ui.components.expressiveClickable
import com.puretv.twitch.desktop.ui.rememberDesktopViewModel
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import com.puretv.twitch.desktop.ui.theme.ShapeIntensity
import com.puretv.twitch.desktop.ui.theme.ThemeVariant
import com.puretv.twitch.desktop.ui.theme.themeColors
import com.puretv.twitch.desktop.update.UpdateInfo
import com.puretv.twitch.desktop.update.UpdateManager
import com.puretv.twitch.desktop.update.UpdateState
import com.puretv.twitch.desktop.update.resolveReleaseUrl
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.Koin

@Composable
fun SettingsContent(koin: Koin, onExit: () -> Unit) {
    val viewModel = rememberDesktopViewModel { koin.get<SettingsViewModel>() }
    val state by viewModel.state.collectAsState()
    val updateManager = remember { koin.get<UpdateManager>() }
    val updateState by updateManager.state.collectAsState()
    // The colour and shape pickers write straight to the store: they are pure
    // presentation settings with no ViewModel-side validation, same class of
    // write as SettingsViewModel's own setters underneath.
    val settingsStore = remember { koin.get<DesktopSettingsStore>() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 36.dp, start = 32.dp, end = 32.dp, bottom = 40.dp),
    ) {
        PageTitle(tr(Str.NavSettings))
        Spacer(Modifier.height(28.dp))

        LanguagePanel(
            current = state.settings.language,
            onSelect = { choice -> settingsStore.updateSettings { it.copy(language = choice) } },
        )
        Spacer(Modifier.height(16.dp))

        ColourPanel(
            currentVariant = ThemeVariant.fromKey(state.settings.theme),
            onSelect = { variant -> settingsStore.updateSettings { it.copy(theme = variant.key) } },
        )
        Spacer(Modifier.height(16.dp))

        ShapeAndMotionPanel(
            currentIntensity = ShapeIntensity.fromKey(state.settings.shapeIntensity),
            onSelect = { intensity -> settingsStore.updateSettings { it.copy(shapeIntensity = intensity.key) } },
        )
        Spacer(Modifier.height(16.dp))

        BrowsingPanel(
            liveOpen = LiveOpen.parse(state.settings.desktopLiveOpen),
            onLiveOpen = { v -> settingsStore.updateSettings { it.copy(desktopLiveOpen = v.key) } },
            railLiveFirst = state.settings.desktopRailLiveFirst,
            onRailLiveFirst = { on -> settingsStore.updateSettings { it.copy(desktopRailLiveFirst = on) } },
        )
        Spacer(Modifier.height(16.dp))

        PlaybackPanel(
            selectedQuality = StreamQuality.entries.firstOrNull {
                state.settings.preferredQuality.equals(it.name, ignoreCase = true)
            } ?: StreamQuality.AUTO,
            onSelectQuality = viewModel::setPreferredQuality,
            animateEmotes = state.settings.animateEmotes,
            onAnimateEmotesChange = viewModel::setAnimateEmotes,
            chatHistory = state.settings.chatHistory,
            onChatHistoryChange = viewModel::setChatHistory,
            lowLatency = state.settings.lowLatencyMode,
            onLowLatencyChange = viewModel::setLowLatency,
            miniPlayer = state.settings.miniPlayerOnLeave,
            onMiniPlayerChange = viewModel::setMiniPlayerOnLeave,
            audioNormalizer = state.settings.audioNormalizer,
            onAudioNormalizerChange = viewModel::setAudioNormalizer,
            audioLevelling = state.settings.audioLevelling,
            onAudioLevellingSelect = viewModel::setAudioLevelling,
            audioBoost = state.settings.audioBoostPercent,
            onAudioBoost = { v -> settingsStore.updateSettings { it.copy(audioBoostPercent = AudioBoost.clamp(v)) } },
        )
        Spacer(Modifier.height(16.dp))

        // Only on a PC with an NVIDIA RTX card. Read off the UI thread: the first read runs `reg query`.
        val rtxGpuName by produceState<String?>(null) { value = withContext(Dispatchers.IO) { RtxGpu.name } }
        // The GPU check lands a moment after the page opens: the panel eases open instead of
        // shoving every panel below it down in one frame.
        AnimatedReveal(rtxGpuName) { gpu ->
            Column {
                val rtxStatus by remember { koin.get<DesktopPlayerProvider>().rtxStatusIfCreated() }.collectAsState()
                RtxVideoPanel(
                    gpuName = gpu,
                    status = rtxStatus,
                    superResolution = state.settings.rtxSuperResolution,
                    onSuperResolutionChange = viewModel::setRtxSuperResolution,
                    hdr = state.settings.rtxHdr.takeIf { koin.get<DesktopPlayerProvider>().offersRtxHdr() },
                    onHdrChange = viewModel::setRtxHdr,
                )
                Spacer(Modifier.height(16.dp))
            }
        }

        ChatPanel(
            textSize = ChatTextSize.from(state.settings.chatFontSize),
            onTextSize = { size -> settingsStore.updateSettings { it.copy(chatFontSize = size.sp) } },
            showTimestamps = state.settings.chatTimestamps,
            onShowTimestamps = { on -> settingsStore.updateSettings { it.copy(chatTimestamps = on) } },
            showRoomModes = state.settings.showRoomModes,
            onShowRoomModes = { on -> settingsStore.updateSettings { it.copy(showRoomModes = on) } },
            showBadges = state.settings.showBadges,
            onShowBadges = { on -> settingsStore.updateSettings { it.copy(showBadges = on) } },
            compact = state.settings.compactMode,
            onCompact = { on -> settingsStore.updateSettings { it.copy(compactMode = on) } },
            showNamePaints = state.settings.showSevenTvPaints,
            onShowNamePaints = { on -> settingsStore.updateSettings { it.copy(showSevenTvPaints = on) } },
            chatWidthDp = state.settings.desktopChatWidthDp,
            placement = ChatPlacement.parse(state.settings.desktopChatPlacement),
            onPlacement = { p -> settingsStore.updateSettings { it.copy(desktopChatPlacement = p.key) } },
            overlayOpacity = state.settings.desktopChatOverlayOpacity,
            onOverlayOpacity = { v -> settingsStore.updateSettings { it.copy(desktopChatOverlayOpacity = v) } },
            onResetChatWidth = { settingsStore.updateSettings { it.copy(desktopChatWidthDp = ChatLayout.DEFAULT_W) } },
            onChatWidth = { w -> settingsStore.updateSettings { it.copy(desktopChatWidthDp = w) } },
        )
        Spacer(Modifier.height(16.dp))

        NotificationsPanel(
            liveAlerts = state.settings.liveNotifications,
            onLiveAlerts = { on -> settingsStore.updateSettings { it.copy(liveNotifications = on) } },
            minimizeToTray = state.settings.minimizeToTray,
            onMinimizeToTray = { on -> settingsStore.updateSettings { it.copy(minimizeToTray = on) } },
            startWithWindows = state.settings.startWithWindows,
            onStartWithWindows = { on ->
                if (LoginStartup.setEnabled(on)) settingsStore.updateSettings { it.copy(startWithWindows = on) }
            },
            showNote = GoLiveAlerts.showPerChannelNote(state.settings),
            onDismissNote = { settingsStore.updateSettings { it.copy(perChannelNoteDismissed = true) } },
            onlyDrops = state.settings.notifyOnlyDrops,
            onOnlyDrops = { on -> settingsStore.updateSettings { it.copy(notifyOnlyDrops = on) } },
            alertChannels = state.settings.notifyChannels,
            onRemoveChannel = { login ->
                settingsStore.updateSettings { it.copy(notifyChannels = GoLiveAlerts.toggled(it.notifyChannels, login)) }
            },
            onTurnOffAll = { settingsStore.updateSettings { it.copy(notifyChannels = emptySet()) } },
        )
        Spacer(Modifier.height(16.dp))

        AdBlockPanel()
        Spacer(Modifier.height(16.dp))

        AdBreakCapturePanel(
            enabled = state.settings.adBreakCapture,
            onToggle = { on ->
                settingsStore.updateSettings { it.copy(adBreakCapture = on) }
                runCatching { koin.get<LocalStreamProxy>().setAdBreakCapture(on) }
            },
            proxy = { koin.get<LocalStreamProxy>() },
            header = listOf("PureTV ${updateManager.currentVersion}, player ${state.settings.playbackBackend}"),
        )
        Spacer(Modifier.height(16.dp))

        CompatibilityPanel(
            render = RenderChoice.parse(state.settings.desktopRenderApi),
            onRender = { v -> settingsStore.updateSettings { it.copy(desktopRenderApi = v.key) } },
            video = VideoOutputChoice.parse(state.settings.desktopVideoOutput),
            onVideo = { v -> settingsStore.updateSettings { it.copy(desktopVideoOutput = v.key) } },
        )
        Spacer(Modifier.height(16.dp))

        FollowsBackupPanel(koin)
        Spacer(Modifier.height(16.dp))

        AccountPanel(
            isLoggedIn = state.isLoggedIn,
            username = state.loginUsername,
            onLogOut = viewModel::logOut,
        )
        Spacer(Modifier.height(16.dp))

        val clipboard = LocalClipboardManager.current
        AboutPanel(
            version = updateManager.currentVersion,
            onCopyDiagnostics = {
                val report = Diagnostics.report(
                    listOf(
                        "App" to "PureTV ${updateManager.currentVersion}, player ${state.settings.playbackBackend}, " +
                            "signed in: ${if (state.isLoggedIn) "yes" else "no"}",
                        "Stream proxy" to runCatching { koin.get<LocalStreamProxy>().diagnosticsSummary() }
                            .getOrDefault("(not started)"),
                    ),
                )
                clipboard.setText(AnnotatedString(report))
            },
            onReportProblem = {
                val details = Diagnostics.report(
                    listOf(
                        "App" to "PureTV ${updateManager.currentVersion}, player ${state.settings.playbackBackend}, " +
                            "signed in: ${if (state.isLoggedIn) "yes" else "no"}",
                        "Stream proxy" to runCatching { koin.get<LocalStreamProxy>().diagnosticsSummary() }
                            .getOrDefault("(not started)"),
                        "Ad blocking" to runCatching { koin.get<com.puretv.twitch.core.adblock.AdBlockEngine>().stats.summary() }
                            .getOrDefault("(not available)"),
                        "Compatibility" to "interface drawing ${state.settings.desktopRenderApi}, video output ${state.settings.desktopVideoOutput}",
                    ) + (
                        // The ad-break log (outcomes only: no channel, no playlist) when the capture is on. The
                        // playlists themselves stay in the saved capture file, to attach by hand.
                        if (state.settings.adBreakCapture) {
                            listOf(
                                "Ad-break log" to runCatching { koin.get<LocalStreamProxy>().adBreakCapture.summary() }.getOrDefault("(not available)"),
                            )
                        } else {
                            emptyList()
                        }
                    ),
                )
                val report = ProblemReport(
                    app = "Desktop",
                    version = updateManager.currentVersion,
                    platform = "${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")})",
                    engine = state.settings.playbackBackend.toString(),
                    sections = listOf("Details" to details),
                )
                clipboard.setText(AnnotatedString(report.text()))
                openInBrowser(report.issueUrl())
            },
            updateState = updateState,
            onCheckForUpdates = { updateManager.checkForUpdates(force = true) },
            onDownloadAndInstall = { info -> updateManager.downloadAndInstall(info, onExit) },
            onOpenDownloadPage = { url -> openInBrowser(url) },
            canSelfInstall = updateManager.canSelfInstall,
        )
    }
}

// ── Language ─────────────────────────────────────────────────────────────────────

/**
 * System default plus each language, named in its own language so someone who
 * picked one they can't read can still find their way back. Chips rather than a
 * segmented control: seven of them wrap instead of running off a narrow window.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguagePanel(current: String, onSelect: (String) -> Unit) {
    val c = PureTvTheme.colors
    val selected = if (current in LanguageSetting.choices) current else LanguageSetting.SYSTEM
    ExpressivePanel {
        Column {
            Text(tr(Str.LanguageTitle), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(tr(Str.LanguageHint), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            Spacer(Modifier.height(20.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LanguageSetting.choices.forEach { choice ->
                    ExpressiveFilterChip(
                        label = LanguageSetting.label(choice),
                        selected = choice == selected,
                        onClick = { onSelect(choice) },
                    )
                }
            }
        }
    }
}

// ── Colour ───────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColourPanel(currentVariant: ThemeVariant, onSelect: (ThemeVariant) -> Unit) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.SetColour), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(
                tr(Str.SetColourHint),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ThemeVariant.entries.forEach { variant ->
                    ColourSwatch(
                        variant = variant,
                        selected = variant == currentVariant,
                        onClick = { onSelect(variant) },
                    )
                }
            }
        }
    }
}

/**
 * One palette tile. Always previews its OWN colours ([themeColors] keyed by
 * [variant]), never the currently active theme, so every swatch shows what
 * picking it would actually look like. Only the selection ring uses the active
 * theme's primary, because that ring is app chrome, not palette preview.
 */
@Composable
private fun ColourSwatch(variant: ThemeVariant, selected: Boolean, onClick: () -> Unit) {
    val c = PureTvTheme.colors
    val vc = themeColors[variant]!!
    val interaction = remember { MutableInteractionSource() }

    Column(
        modifier = Modifier
            .width(176.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 24.dp,
                hoverRadius = 32.dp,
                color = if (selected) c.primary else Color.Transparent,
                pressScale = 1f,
            )
            .padding(4.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(vc.surfaceLow)
                .padding(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.weight(2f).height(56.dp).clip(RoundedCornerShape(16.dp)).background(vc.primary),
                )
                Box(
                    Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(16.dp))
                        .background(vc.secondaryContainer),
                )
                Box(
                    Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(16.dp))
                        .background(vc.tertiaryContainer),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The check grows in beside the name as the ring arrives, rather than the
                // name jumping sideways. Its gap lives inside it so the spacing goes with it.
                AnimatedVisibility(
                    visible = selected,
                    enter = fadeIn(PureTvMotion.fade(PureTvMotion.Fast)) + expandHorizontally(PureTvMotion.resize(), expandFrom = Alignment.Start),
                    exit = fadeOut(PureTvMotion.fade(PureTvMotion.Fast)) + shrinkHorizontally(PureTvMotion.resize(), shrinkTowards = Alignment.Start),
                ) {
                    Icon(
                        ExpressiveIcons.CheckCircle,
                        contentDescription = null,
                        tint = vc.primary,
                        modifier = Modifier.padding(end = 8.dp).size(20.dp),
                    )
                }
                Text(variant.displayName, style = MaterialTheme.typography.titleMedium, color = vc.onSurface)
            }
            Text(variant.seed, style = PureTvType.data, color = vc.onSurfaceVariant)
        }
    }
}

// ── Shape & motion ─────────────────────────────────────────────────────────────────

@Composable
private fun ShapeAndMotionPanel(currentIntensity: ShapeIntensity, onSelect: (ShapeIntensity) -> Unit) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.SetShapeMotion), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            SettingsRow(
                label = tr(Str.SetExpressiveness),
                description = tr(Str.SetExpressivenessHint),
            ) {
                SegmentedToggle(
                    options = ShapeIntensity.entries,
                    selected = currentIntensity,
                    label = { it.displayName },
                    onSelect = onSelect,
                )
            }
        }
    }
}

// ── Playback ─────────────────────────────────────────────────────────────────────

@Composable
private fun PlaybackPanel(
    selectedQuality: StreamQuality,
    onSelectQuality: (StreamQuality) -> Unit,
    animateEmotes: Boolean,
    onAnimateEmotesChange: (Boolean) -> Unit,
    chatHistory: Boolean,
    onChatHistoryChange: (Boolean) -> Unit,
    lowLatency: Boolean,
    onLowLatencyChange: (Boolean) -> Unit,
    miniPlayer: Boolean,
    onMiniPlayerChange: (Boolean) -> Unit,
    audioNormalizer: Boolean,
    onAudioNormalizerChange: (Boolean) -> Unit,
    audioLevelling: AudioLevelling,
    onAudioLevellingSelect: (AudioLevelling) -> Unit,
    audioBoost: Int,
    onAudioBoost: (Int) -> Unit,
) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.SetPlayback), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            SettingsRow(
                label = tr(Str.SetPreferredQuality),
                description = tr(Str.SetPreferredQualityHint),
            ) {
                SegmentedToggle(
                    options = StreamQuality.entries,
                    selected = selectedQuality,
                    label = { it.label },
                    onSelect = onSelectQuality,
                )
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(
                label = tr(Str.SetLowLatency),
                description = tr(Str.SetLowLatencyHintDesk),
            ) {
                ExpressiveSwitch(checked = lowLatency, onCheckedChange = onLowLatencyChange)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(
                label = tr(Str.SetMiniPlayer),
                description = tr(Str.SetMiniPlayerHintDesk),
            ) {
                ExpressiveSwitch(checked = miniPlayer, onCheckedChange = onMiniPlayerChange)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(
                label = tr(Str.SetEvenAudio),
                description = tr(Str.SetEvenAudioHintDesk),
            ) {
                ExpressiveSwitch(checked = audioNormalizer, onCheckedChange = onAudioNormalizerChange)
            }
            // How strong it is: every level with its one line, the chosen one brighter, so
            // the difference is clear before trying them. Offered while it is off too (a
            // strength picked then is kept for when it is turned on), dimmed to say so.
            Spacer(Modifier.height(16.dp))
            // Dims and brightens with the switch instead of flicking.
            val levellingAlpha by animateFloatAsState(if (audioNormalizer) 1f else 0.6f, PureTvMotion.effects(), label = "levellingAlpha")
            Column(
                modifier = Modifier.graphicsLayer { alpha = levellingAlpha },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SegmentedToggle(
                    options = AudioLevelling.entries,
                    selected = audioLevelling,
                    label = { it.label },
                    onSelect = onAudioLevellingSelect,
                )
                Spacer(Modifier.height(8.dp))
                AudioLevelling.entries.forEach { level ->
                    val ink by animateColorAsState(
                        if (audioNormalizer && level == audioLevelling) c.onSurface else c.onSurfaceVariant,
                        PureTvMotion.effects(),
                        label = "levelInk",
                    )
                    Text(
                        tr(Str.LabelColonValue, "label" to level.label, "value" to level.description),
                        style = MaterialTheme.typography.bodySmall,
                        color = ink,
                    )
                }
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(
                label = tr(Str.SetAudioBoost),
                description = tr(Str.SetAudioBoostHint) +
                    if (AudioBoost.mayClip(audioBoost)) " " + tr(Str.SetAudioBoostWarn) else "",
            ) {
                SegmentedToggle(
                    options = AudioBoost.CHOICES,
                    selected = AudioBoost.clamp(audioBoost).let { v -> AudioBoost.CHOICES.minByOrNull { kotlin.math.abs(it - v) } ?: AudioBoost.OFF },
                    label = { if (it == AudioBoost.OFF) tr(Str.AudioBoostOff) else "$it%" },
                    onSelect = onAudioBoost,
                )
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(
                label = tr(Str.SetAnimateEmotes),
                description = tr(Str.SetAnimateEmotesHint),
            ) {
                ExpressiveSwitch(checked = animateEmotes, onCheckedChange = onAnimateEmotesChange)
            }
            Spacer(Modifier.height(16.dp))
            SettingsRow(
                label = tr(Str.SetChatHistory),
                description = tr(Str.SetChatHistoryHint),
            ) {
                ExpressiveSwitch(checked = chatHistory, onCheckedChange = onChatHistoryChange)
            }
            // Playback backend + GPU upscaling live in the in-player gear menu
            // (per-stream, applied live) rather than here. See PlayerSettingsMenu.
        }
    }
}

// ── NVIDIA RTX Video ─────────────────────────────────────────────────────────────

@Composable
private fun RtxVideoPanel(
    gpuName: String,
    status: RtxVideoStatus,
    superResolution: Boolean,
    onSuperResolutionChange: (Boolean) -> Unit,
    // Null hides the HDR switch: the running player can't do RTX Video HDR (VLC can't).
    hdr: Boolean?,
    onHdrChange: (Boolean) -> Unit,
) {
    val c = PureTvTheme.colors
    // Say what it is doing only once a stream has told us; before that the descriptions do the work.
    fun now(line: String, waiting: Boolean) = if (waiting) "" else " " + tr(Str.RtxNow, "state" to line)
    ExpressivePanel {
        Column {
            Text("NVIDIA RTX Video", style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(6.dp))
            Text(
                tr(Str.RtxPanelHint, "gpu" to gpuName),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            SettingsRow(
                label = "Super Resolution",
                description = tr(Str.RtxSuperResolutionHint) + " " +
                    RtxVideoText.DRIVER_HINT +
                    now(RtxVideoText.superResolution(status), status.superResolution in setOf(SuperResolutionState.OFF, SuperResolutionState.WAITING)),
            ) {
                ExpressiveSwitch(checked = superResolution, onCheckedChange = onSuperResolutionChange)
            }
            if (hdr != null) ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            if (hdr != null) SettingsRow(
                label = "HDR",
                description = tr(Str.RtxHdrHint) +
                    now(RtxVideoText.hdr(status), status.hdr in setOf(RtxHdrState.OFF, RtxHdrState.WAITING)),
            ) {
                ExpressiveSwitch(checked = hdr, onCheckedChange = onHdrChange)
            }
        }
    }
}

// ── Chat ─────────────────────────────────────────────────────────────────────────

@Composable
private fun ChatPanel(
    textSize: ChatTextSize,
    onTextSize: (ChatTextSize) -> Unit,
    showTimestamps: Boolean,
    onShowTimestamps: (Boolean) -> Unit,
    showRoomModes: Boolean,
    onShowRoomModes: (Boolean) -> Unit,
    showBadges: Boolean,
    onShowBadges: (Boolean) -> Unit,
    compact: Boolean,
    onCompact: (Boolean) -> Unit,
    showNamePaints: Boolean,
    onShowNamePaints: (Boolean) -> Unit,
    chatWidthDp: Float,
    onResetChatWidth: () -> Unit,
    onChatWidth: (Float) -> Unit,
    placement: ChatPlacement,
    onPlacement: (ChatPlacement) -> Unit,
    overlayOpacity: Float,
    onOverlayOpacity: (Float) -> Unit,
) {
    val c = PureTvTheme.colors
    val window = LocalAwtWindow.current
    val overlaySupported = remember(window) { window != null && VideoOverlay.supportedOn(window) }
    ExpressivePanel {
        Column {
            Text(tr(Str.Chat), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            SettingsRow(
                label = tr(Str.SetTextSize),
                description = tr(Str.SetTextSizeHint),
            ) {
                SegmentedToggle(
                    options = ChatTextSize.entries,
                    selected = textSize,
                    label = { it.label },
                    onSelect = onTextSize,
                )
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(label = tr(Str.SetTimestamps), description = tr(Str.SetTimestampsHint)) {
                ExpressiveSwitch(checked = showTimestamps, onCheckedChange = onShowTimestamps)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(label = tr(Str.SetRoomModes), description = tr(Str.SetRoomModesHint)) {
                ExpressiveSwitch(checked = showRoomModes, onCheckedChange = onShowRoomModes)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(label = tr(Str.SetBadges), description = tr(Str.SetBadgesHint)) {
                ExpressiveSwitch(checked = showBadges, onCheckedChange = onShowBadges)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(label = tr(Str.SetCompactChat), description = tr(Str.SetCompactChatHint)) {
                ExpressiveSwitch(checked = compact, onCheckedChange = onCompact)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(
                label = tr(Str.SetNamePaints),
                description = tr(Str.SetNamePaintsHint),
            ) {
                ExpressiveSwitch(checked = showNamePaints, onCheckedChange = onShowNamePaints)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(
                label = tr(Str.SetChatPlacement),
                description = if (overlaySupported) {
                    tr(Str.SetChatPlacementHint)
                } else {
                    tr(Str.SetChatPlacementUnsupported)
                },
            ) {
                if (overlaySupported) {
                    SegmentedToggle(
                        options = ChatPlacement.entries,
                        selected = placement,
                        label = { it.label },
                        onSelect = onPlacement,
                    )
                }
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(
                label = tr(Str.SetChatOverlayOpacity),
                description = tr(Str.SetChatOverlayOpacityHint),
            ) {
                // Saved when the slider is let go: saving on every step would send new settings
                // to every open screen, the player included, at pointer rate.
                var shown by remember(overlayOpacity) { mutableFloatStateOf(overlayOpacity) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("${(shown * 100).roundToInt()}%", style = PureTvType.data, color = c.onSurfaceVariant)
                    ExpressiveSlider(
                        value = shown,
                        onValueChange = { shown = it },
                        onValueChangeFinished = { onOverlayOpacity(shown) },
                        enabled = overlaySupported && placement != ChatPlacement.SIDE,
                        modifier = Modifier.width(200.dp),
                    )
                }
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(
                label = tr(Str.SetChatWidth),
                description = tr(Str.SetChatWidthHint),
            ) {
                // Saved when the slider is let go (see the opacity slider above).
                var shownWidth by remember(chatWidthDp) { mutableFloatStateOf(chatWidthDp) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("${shownWidth.roundToInt()} dp", style = PureTvType.data, color = c.onSurfaceVariant)
                    ExpressiveSlider(
                        value = ChatLayout.sliderFraction(shownWidth),
                        onValueChange = { shownWidth = ChatLayout.widthForSlider(it) },
                        onValueChangeFinished = { onChatWidth(shownWidth) },
                        modifier = Modifier.width(200.dp),
                    )
                    ExpressiveButton(
                        text = tr(Str.Reset),
                        onClick = onResetChatWidth,
                        style = ExpressiveButtonStyle.Outlined,
                        size = ExpressiveButtonSize.Small,
                        enabled = chatWidthDp != ChatLayout.DEFAULT_W,
                    )
                }
            }
        }
    }
}

// ── Browsing ─────────────────────────────────────────────────────────────────────

/** Where a click on a live channel goes, and which way round the sidebar is. */
@Composable
private fun BrowsingPanel(
    liveOpen: LiveOpen,
    onLiveOpen: (LiveOpen) -> Unit,
    railLiveFirst: Boolean,
    onRailLiveFirst: (Boolean) -> Unit,
) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.SetBrowsing), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            SettingsRow(label = tr(Str.SetLiveOpen), description = tr(Str.SetLiveOpenHint)) {
                SegmentedToggle(
                    options = LiveOpen.entries,
                    selected = liveOpen,
                    label = { it.label },
                    onSelect = onLiveOpen,
                )
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(label = tr(Str.SetRailOrder), description = tr(Str.SetRailOrderHint)) {
                SegmentedToggle(
                    options = listOf(false, true),
                    selected = railLiveFirst,
                    label = { tr(if (it) Str.RailOrderLiveFirst else Str.RailOrderNavFirst) },
                    onSelect = onRailLiveFirst,
                )
            }
        }
    }
}

// ── Notifications ────────────────────────────────────────────────────────────────

/**
 * Go-live alerts and the tray. Alerts arrive as Windows notifications from the tray
 * icon while PureTV is running (closing the window quits). Minimizing goes to the taskbar
 * unless "Minimize to tray" is on. Without a system tray (rare on Windows) neither works, so
 * the panel says so instead of offering switches that would do nothing.
 */
@Composable
private fun NotificationsPanel(
    liveAlerts: Boolean,
    onLiveAlerts: (Boolean) -> Unit,
    minimizeToTray: Boolean,
    onMinimizeToTray: (Boolean) -> Unit,
    startWithWindows: Boolean,
    onStartWithWindows: (Boolean) -> Unit,
    showNote: Boolean,
    onDismissNote: () -> Unit,
    alertChannels: Set<String>,
    onRemoveChannel: (String) -> Unit,
    onTurnOffAll: () -> Unit,
    onlyDrops: Boolean,
    onOnlyDrops: (Boolean) -> Unit,
) {
    val c = PureTvTheme.colors
    val trayAvailable = remember { isTraySupported }
    val startupAvailable = remember { LoginStartup.isAvailable }
    ExpressivePanel {
        // Removing a channel (or turning them all off) closes the gap smoothly.
        Column(Modifier.animateContentSize(PureTvMotion.resize())) {
            Text(tr(Str.SetNotifications), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            AnimatedReveal(Unit.takeIf { showNote }) {
                Column {
                    SettingsRow(label = tr(Str.SetPerChannelNoteTitle), description = tr(Str.SetPerChannelNoteHint)) {
                        ExpressiveButton(
                            text = tr(Str.GotIt),
                            onClick = onDismissNote,
                            style = ExpressiveButtonStyle.Outlined,
                            size = ExpressiveButtonSize.Small,
                        )
                    }
                    ExpressiveDivider(Modifier.padding(vertical = 24.dp))
                }
            }
            if (!trayAvailable) {
                Text(
                    tr(Str.SetAlertsNeedTray),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
                return@Column
            }
            SettingsRow(
                label = tr(Str.TrayGoLiveAlerts),
                description = tr(Str.SetGoLiveAlertsHintDesk),
            ) {
                ExpressiveSwitch(checked = liveAlerts, onCheckedChange = onLiveAlerts)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(label = tr(Str.SetDropsOnly), description = tr(Str.SetDropsOnlyHint)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ExpressiveButton(
                        text = tr(Str.DropsOpenPage),
                        onClick = { openInBrowser(DROPS_PAGE_URL) },
                        style = ExpressiveButtonStyle.Outlined,
                        size = ExpressiveButtonSize.Small,
                    )
                    ExpressiveSwitch(checked = onlyDrops, onCheckedChange = onOnlyDrops)
                }
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            if (WindowChrome.minimizeToTray()) {
                SettingsRow(
                    label = tr(Str.SetMinimizeToTray),
                    description = tr(Str.SetMinimizeToTrayHint),
                ) {
                    ExpressiveSwitch(checked = minimizeToTray, onCheckedChange = onMinimizeToTray)
                }
                ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            }
            SettingsRow(
                label = LoginStartup.label(),
                description = if (startupAvailable) {
                    tr(Str.SetStartupHint)
                } else {
                    tr(if (Sandbox.isFlatpak) Str.SetStartupFlatpak else Str.SetStartupUnavailable)
                },
            ) {
                if (startupAvailable) ExpressiveSwitch(checked = startWithWindows, onCheckedChange = onStartWithWindows)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            if (alertChannels.isEmpty()) {
                SettingsRow(
                    label = tr(Str.SetAlertChannels),
                    description = tr(Str.SetAlertChannelsNone),
                ) {}
            } else {
                SettingsRow(
                    label = tr(Str.SetAlertChannels),
                    description = tr(Str.SetAlertChannelsHint),
                ) {
                    ExpressiveButton(
                        text = tr(Str.SetTurnOffAll),
                        onClick = onTurnOffAll,
                        style = ExpressiveButtonStyle.Outlined,
                        size = ExpressiveButtonSize.Small,
                    )
                }
                alertChannels.sorted().forEach { login ->
                    Spacer(Modifier.height(12.dp))
                    SettingsRow(label = login, description = tr(Str.SetAlertsOn)) {
                        ExpressiveButton(
                            text = tr(Str.Remove),
                            onClick = { onRemoveChannel(login) },
                            style = ExpressiveButtonStyle.Outlined,
                            size = ExpressiveButtonSize.Small,
                        )
                    }
                }
            }
        }
    }
}

// ── Ad blocking ──────────────────────────────────────────────────────────────────

/**
 * Desktop's ad blocking is unconditional: [com.puretv.twitch.desktop.player.LocalStreamProxy]
 * always runs the stream through [com.puretv.twitch.core.adblock.AdBlockEngine], and never
 * reads `adBlockEnabled` / `adBlockStrategy` / `customProxyUrl` from [com.puretv.twitch.core.model.AppSettings].
 * Those fields exist for the Android and TV clients, which do wire them up. So
 * this panel states a fact rather than offering controls that would not do
 * anything on this platform.
 */
@Composable
private fun AdBlockPanel() {
    val c = PureTvTheme.colors
    ExpressivePanel(color = c.tertiaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(
                modifier = Modifier.size(56.dp).clip(CircleShape).background(c.onTertiaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    ExpressiveIcons.Shield,
                    contentDescription = null,
                    tint = c.tertiaryContainer,
                    modifier = Modifier.size(28.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    tr(Str.SetAdBlockAlwaysOn),
                    style = MaterialTheme.typography.titleLarge,
                    color = c.onTertiaryContainer,
                )
                Text(
                    tr(Str.SetAdBlockAlwaysOnHint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onTertiaryContainer,
                )
            }
        }
    }
}

// ── Ad-break capture ─────────────────────────────────────────────────────────────

/**
 * Opt-in local record of recent ad breaks, for a "black screen during an ad" report.
 * While on, the proxy keeps the last few minutes of playlists (links cut down, see
 * AdBreakCapture) and saves them to a file on a long hold or a player restart. The
 * buttons save or copy what is there now. Nothing leaves the PC unless the viewer
 * pastes it somewhere.
 */
@Composable
private fun AdBreakCapturePanel(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    proxy: () -> LocalStreamProxy,
    header: List<String>,
) {
    val c = PureTvTheme.colors
    val clipboard = LocalClipboardManager.current
    var note by remember { mutableStateOf<String?>(null) }
    ExpressivePanel {
        Column(Modifier.animateContentSize(PureTvMotion.resize())) {
            SettingsRow(label = tr(Str.SetAdBreakCapture), description = tr(Str.SetAdBreakCaptureHint)) {
                ExpressiveSwitch(
                    checked = enabled,
                    onCheckedChange = {
                        note = null
                        onToggle(it)
                    },
                )
            }
            if (enabled) {
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ExpressiveButton(
                        text = tr(Str.SetSaveCapture),
                        onClick = {
                            val p = proxy()
                            note = if (p.adBreakCapture.snapshot().let { (r, e) -> r.isEmpty() && e.isEmpty() }) {
                                tr(Str.SetCaptureEmpty)
                            } else {
                                p.saveCapture(header)?.let { tr(Str.SetCaptureSaved, "path" to it.absolutePath) }
                                    ?: tr(Str.SetCaptureFailed)
                            }
                        },
                        style = ExpressiveButtonStyle.Outlined,
                    )
                    ExpressiveButton(
                        text = tr(Str.SetCopyCapture),
                        onClick = {
                            val p = proxy()
                            note = if (p.adBreakCapture.snapshot().let { (r, e) -> r.isEmpty() && e.isEmpty() }) {
                                tr(Str.SetCaptureEmpty)
                            } else {
                                clipboard.setText(AnnotatedString(p.captureText(header)))
                                tr(Str.SetCaptureCopied)
                            }
                        },
                        style = ExpressiveButtonStyle.Outlined,
                    )
                }
                note?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
            }
        }
    }
}

// ── Account ──────────────────────────────────────────────────────────────────────

@Composable
private fun AccountPanel(isLoggedIn: Boolean, username: String?, onLogOut: () -> Unit) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.SetAccount), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            // Logging out cross-fades to the signed-out line while the panel eases shorter.
            AnimatedContent(
                targetState = isLoggedIn,
                transitionSpec = { PureTvMotion.contentSwap() },
                label = "accountState",
            ) { signedIn ->
                if (signedIn) {
                    SettingsRow(label = tr(Str.SetSignedIn), description = username ?: tr(Str.SetUnknownUser)) {
                        ExpressiveButton(text = tr(Str.LogOut), onClick = onLogOut, style = ExpressiveButtonStyle.Outlined)
                    }
                } else {
                    Text(
                        tr(Str.SetNotSignedInDesk),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// ── About ────────────────────────────────────────────────────────────────────────

@Composable
private fun AboutPanel(
    version: String,
    onCopyDiagnostics: () -> Unit,
    onReportProblem: () -> Unit,
    updateState: UpdateState,
    onCheckForUpdates: () -> Unit,
    onDownloadAndInstall: (UpdateInfo) -> Unit,
    onOpenDownloadPage: (String) -> Unit,
    canSelfInstall: Boolean,
) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        // Update checks and the copied note change the panel's height; it eases rather than jumps.
        Column(Modifier.animateContentSize(PureTvMotion.resize())) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("PureTV for Twitch", style = MaterialTheme.typography.titleLarge, color = c.onSurface)
                    Text("v$version", style = PureTvType.data, color = c.onSurfaceVariant)
                }
                if (updateState is UpdateState.Idle) {
                    ExpressiveButton(
                        text = tr(Str.SetCheckForUpdates),
                        onClick = onCheckForUpdates,
                        style = ExpressiveButtonStyle.Outlined,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            ExpressiveDivider()
            Spacer(Modifier.height(20.dp))
            var copied by remember { mutableStateOf(false) }
            SettingsRow(
                label = tr(Str.SetDiagnostics),
                description = if (copied) {
                    tr(Str.SetDiagnosticsCopied)
                } else {
                    tr(Str.SetDiagnosticsHint)
                },
            ) {
                ExpressiveButton(
                    text = tr(Str.SetCopyDiagnostics),
                    onClick = {
                        onCopyDiagnostics()
                        copied = true
                    },
                    style = ExpressiveButtonStyle.Outlined,
                )
            }
            Spacer(Modifier.height(20.dp))
            ExpressiveDivider()
            Spacer(Modifier.height(20.dp))
            var reported by remember { mutableStateOf(false) }
            SettingsRow(
                label = tr(Str.SetReportProblem),
                description = tr(if (reported) Str.SetReportProblemDone else Str.SetReportProblemHint),
            ) {
                ExpressiveButton(
                    text = tr(Str.SetReportProblem),
                    onClick = {
                        onReportProblem()
                        reported = true
                    },
                    style = ExpressiveButtonStyle.Outlined,
                )
            }
            when (updateState) {
                is UpdateState.Idle -> Unit
                is UpdateState.Available -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    Text(
                        tr(Str.UpdateAvailable, "version" to updateState.info.version),
                        style = PureTvType.data,
                        color = c.primary,
                    )
                    Spacer(Modifier.height(12.dp))
                    ExpressiveButton(
                        text = tr(
                            if (canSelfInstall) Str.UpdateDownloadInstall else Str.UpdateOpenPageFor,
                            "version" to updateState.info.version,
                        ),
                        onClick = { onDownloadAndInstall(updateState.info) },
                    )
                }
                is UpdateState.Downloading -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    Text(
                        tr(Str.UpdateDownloading, "percent" to (updateState.progress * 100).toInt().toString()),
                        style = PureTvType.data,
                        color = c.onSurfaceVariant,
                    )
                }
                is UpdateState.Error -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    Text(tr(Str.UpdateFailed, "message" to updateState.message), style = PureTvType.data, color = c.error)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ExpressiveButton(
                            text = tr(Str.UpdateOpenPage),
                            onClick = { onOpenDownloadPage(updateState.releaseUrl ?: resolveReleaseUrl("")) },
                        )
                        ExpressiveButton(
                            text = tr(Str.Retry),

                            onClick = onCheckForUpdates,
                            style = ExpressiveButtonStyle.Outlined,
                        )
                    }
                }
            }
        }
    }
}

// ── Row scaffolding ────────────────────────────────────────────────────────────────

/** Label + description on the left (weight 1f), a control on the right. */
@Composable
private fun SettingsRow(label: String, description: String, trailing: @Composable () -> Unit) {
    val c = PureTvTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = c.onSurface)
            Text(description, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
        trailing()
    }
}

// ── Compatibility ────────────────────────────────────────────────────────────────

/**
 * For overlay and capture software that hooks into every program that draws with the GPU
 * (the NVIDIA overlay, Discord, Steam, game recorders). Lists the ones actually hooked into
 * PureTV right now, and offers the two ways out: draw the window another way, and use the
 * compatible video output. Both apply after a restart, which this panel can do itself in an
 * installed copy.
 */
@Composable
private fun CompatibilityPanel(
    render: RenderChoice,
    onRender: (RenderChoice) -> Unit,
    video: VideoOutputChoice,
    onVideo: (VideoOutputChoice) -> Unit,
) {
    val c = PureTvTheme.colors
    // The hooks are added when the first swap chain is made; read after the window is up.
    val overlays = remember { OverlayHooks.loaded(refresh = true) }
    // What was in force when this run started, so a change can say it is waiting for a restart.
    val startedWith = remember { render to video }
    val pending = startedWith != (render to video)
    ExpressivePanel {
        Column {
            Text(tr(Str.SetCompat), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(8.dp))
            Text(tr(Str.SetCompatHint), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(
                if (overlays.isEmpty()) tr(Str.SetCompatNoOverlays) else tr(Str.SetCompatOverlays, "overlays" to OverlayHooks.describe(overlays)),
                style = MaterialTheme.typography.bodyMedium,
                color = if (overlays.isEmpty()) c.onSurfaceVariant else c.primary,
            )
            Spacer(Modifier.height(20.dp))
            SettingsRow(label = tr(Str.SetCompatRender), description = tr(Str.SetCompatRenderHint)) {
                SegmentedToggle(options = RenderChoice.entries, selected = render, label = { it.label }, onSelect = onRender)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            SettingsRow(label = tr(Str.SetCompatVideo), description = tr(Str.SetCompatVideoHint)) {
                SegmentedToggle(options = VideoOutputChoice.entries, selected = video, label = { it.label }, onSelect = onVideo)
            }
            if (pending) {
                Spacer(Modifier.height(16.dp))
                if (AppRestart.isAvailable) {
                    ExpressiveButton(text = tr(Str.SetCompatRestart), onClick = AppRestart::restart, style = ExpressiveButtonStyle.Outlined)
                } else {
                    Text(tr(Str.SetCompatNextStart), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
            }
        }
    }
}
