package com.puretv.twitch.android.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.puretv.twitch.android.BuildConfig
import com.puretv.twitch.android.data.AppSettingsStore
import com.puretv.twitch.android.notify.GoLiveNotifications
import com.puretv.twitch.android.ui.SettingsViewModel
import com.puretv.twitch.android.ui.components.ExpressiveButton
import com.puretv.twitch.android.ui.components.ExpressiveButtonSize
import com.puretv.twitch.android.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.android.ui.components.ExpressiveDivider
import com.puretv.twitch.android.ui.components.ExpressiveFilterChip
import com.puretv.twitch.android.ui.components.ExpressiveIconButton
import com.puretv.twitch.android.ui.components.ExpressiveIcons
import com.puretv.twitch.android.ui.components.ExpressivePanel
import com.puretv.twitch.android.ui.components.ExpressiveSwitch
import com.puretv.twitch.android.ui.components.FollowsBackupPanel
import com.puretv.twitch.android.ui.components.PageTitle
import com.puretv.twitch.android.ui.components.SegmentedToggle
import com.puretv.twitch.android.ui.components.expressiveClickable
import com.puretv.twitch.android.ui.components.rememberNotificationPermissionRequest
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.android.ui.theme.ShapeIntensity
import com.puretv.twitch.android.ui.theme.ThemeVariant
import com.puretv.twitch.android.ui.theme.themeColors
import com.puretv.twitch.android.update.AndroidUpdateInfo
import com.puretv.twitch.android.update.AndroidUpdateManager
import com.puretv.twitch.android.update.AndroidUpdateState
import com.puretv.twitch.core.adblock.AdSimulator
import com.puretv.twitch.core.audio.AudioBoost
import com.puretv.twitch.core.audio.AudioLevelling
import com.puretv.twitch.core.i18n.LanguageSetting
import com.puretv.twitch.core.support.ProblemReport
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.stream.DROPS_PAGE_URL
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import com.puretv.twitch.core.model.AppSettings
import com.puretv.twitch.core.model.ChatTextSize
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.notify.GoLiveAlerts
import com.puretv.twitch.core.notify.GoLiveText
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

/**
 * SECTION 06.4 / 09.2: a stack of [ExpressivePanel]s: colour and shape are the
 * new presentation controls, the rest (playback, ad blocking, account, about)
 * carry forward every setting [SettingsViewModel] already exposed. Backed by
 * [com.puretv.twitch.android.data.AppSettingsStore] (DataStore + EncryptedSharedPreferences).
 */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val viewModel: SettingsViewModel = koinViewModel()
    val state by viewModel.state.collectAsState()
    val updateManager = koinInject<AndroidUpdateManager>()
    val updateState by updateManager.state.collectAsState()
    // The colour and shape pickers write straight to the store: they are pure
    // presentation settings with no ViewModel-side validation, same class of
    // write as SettingsViewModel's own setters underneath, just not yet
    // exposed as a dedicated setter there.
    val settingsStore = koinInject<AppSettingsStore>()
    val scope = rememberCoroutineScope()
    val c = PureTvTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.surface)
            // A bar-less route: nothing above or below this screen carries the
            // system-bar insets, so it takes both ends itself.
            .windowInsetsPadding(WindowInsets.systemBars)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ExpressiveIconButton(
                icon = ExpressiveIcons.Back,
                contentDescription = tr(Str.Back),
                onClick = onBack,
                style = ExpressiveButtonStyle.Tonal,
            )
            Spacer(Modifier.width(16.dp))
            PageTitle(tr(Str.NavSettings))
        }
        Spacer(Modifier.height(28.dp))

        LanguagePanel(
            current = state.settings.language,
            onSelect = { choice -> scope.launch { settingsStore.update { it.copy(language = choice) } } },
        )
        Spacer(Modifier.height(16.dp))

        ColourPanel(
            currentVariant = ThemeVariant.fromKey(state.settings.theme),
            onSelect = { variant -> scope.launch { settingsStore.update { it.copy(theme = variant.key) } } },
        )
        Spacer(Modifier.height(16.dp))

        ShapeAndMotionPanel(
            currentIntensity = ShapeIntensity.fromKey(state.settings.shapeIntensity),
            onSelect = { intensity -> scope.launch { settingsStore.update { it.copy(shapeIntensity = intensity.key) } } },
        )
        Spacer(Modifier.height(16.dp))

        PlaybackPanel(
            settings = state.settings,
            onSelectQuality = viewModel::setPreferredQuality,
            onLowLatencyChange = viewModel::setLowLatency,
            onAnimateEmotesChange = viewModel::setAnimateEmotes,
            onBackgroundPlayChange = viewModel::setBackgroundPlay,
            onPipOnLeaveChange = viewModel::setPipOnLeave,
            onMiniPlayerChange = viewModel::setMiniPlayerOnLeave,
            onAudioOnlyInBackgroundChange = viewModel::setAudioOnlyInBackground,
            onAudioNormalizerChange = viewModel::setAudioNormalizer,
            onAudioLevellingChange = viewModel::setAudioLevelling,
            onAudioBoostChange = viewModel::setAudioBoost,
            onSwipeGesturesChange = { on -> scope.launch { settingsStore.update { it.copy(playerSwipeGestures = on) } } },
        )
        Spacer(Modifier.height(16.dp))

        ChatPanel(
            selected = ChatTextSize.from(state.settings.chatFontSize),
            onSelect = viewModel::setChatTextSize,
            showBadges = state.settings.showBadges,
            onShowBadgesChange = viewModel::setShowBadges,
            chatHistory = state.settings.chatHistory,
            onChatHistoryChange = viewModel::setChatHistory,
        )
        Spacer(Modifier.height(16.dp))

        NotificationsPanel(
            enabled = state.settings.liveNotifications,
            signedIn = state.isLoggedIn,
            showNote = GoLiveAlerts.showPerChannelNote(state.settings),
            onDismissNote = viewModel::dismissPerChannelNote,
            alertChannels = state.settings.notifyChannels,
            onEnabledChange = viewModel::setLiveNotifications,
            onRemoveChannel = viewModel::removeAlertChannel,
            onTurnOffAll = viewModel::turnOffAllAlertChannels,
            onlyDrops = state.settings.notifyOnlyDrops,
            onOnlyDropsChange = viewModel::setNotifyOnlyDrops,
        )
        Spacer(Modifier.height(16.dp))

        AdBlockPanel(
            adBlockEnabled = state.settings.adBlockEnabled,
            onAdBlockEnabledChange = viewModel::setAdBlockEnabled,
        )
        Spacer(Modifier.height(16.dp))

        FollowsBackupPanel()
        Spacer(Modifier.height(16.dp))

        AccountPanel(
            isLoggedIn = state.isLoggedIn,
            username = state.loginUsername,
            onLogOut = viewModel::logOut,
        )
        Spacer(Modifier.height(16.dp))

        AboutPanel(
            currentVersion = updateManager.currentVersionName,
            state = updateState,
            onCheck = { updateManager.checkForUpdates(force = true) },
            onInstall = { info -> updateManager.downloadAndInstall(info) },
            onGrantConsent = { updateManager.openInstallSettings() },
        )
        Spacer(Modifier.height(16.dp))
        val adBlockStats = koinInject<com.puretv.twitch.core.adblock.AdBlockEngine>().stats
        ReportProblemPanel(
            version = updateManager.currentVersionName,
            settingsSummary = "low latency: ${state.settings.lowLatencyMode}, ad-block: ${state.settings.adBlockStrategy}, " +
                "audio normalizer: ${state.settings.audioNormalizer}",
            // Counts of what the ad blocker did: nothing that names a channel or a link.
            adBlockSummary = { adBlockStats.summary() },
            signedIn = state.isLoggedIn,
        )
        Spacer(Modifier.height(24.dp))
    }
}

// ── Language ─────────────────────────────────────────────────────────────────

/**
 * System default plus each language, named in its own language so someone who
 * picked one they can't read can still find their way back. The chips wrap, so
 * the long names fit a narrow phone.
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

// ── Colour ───────────────────────────────────────────────────────────────────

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
            // Two per row: a phone is never wide enough for the desktop's
            // wrapping FlowRow to read as a grid, so the rows are built by hand.
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ThemeVariant.entries.chunked(2).forEach { rowVariants ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        rowVariants.forEach { variant ->
                            ColourSwatch(
                                variant = variant,
                                selected = variant == currentVariant,
                                onClick = { onSelect(variant) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        // An odd final row: keep the lone tile at half width
                        // instead of letting it stretch to fill the row.
                        if (rowVariants.size == 1) Spacer(Modifier.weight(1f))
                    }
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
private fun ColourSwatch(variant: ThemeVariant, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    val vc = themeColors[variant]!!
    val interaction = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 20.dp,
                pressRadius = 28.dp,
                color = Color.Transparent,
                selected = selected,
                selectedColor = c.primary,
            )
            .padding(4.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(vc.surfaceLow)
                .padding(14.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(2f).height(44.dp).clip(RoundedCornerShape(12.dp)).background(vc.primary))
                Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp)).background(vc.secondaryContainer))
                Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp)).background(vc.tertiaryContainer))
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (selected) {
                    Icon(
                        ExpressiveIcons.CheckCircle,
                        contentDescription = null,
                        tint = vc.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    variant.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = vc.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(variant.seed, style = PureTvType.data, color = vc.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ── Shape & motion ──────────────────────────────────────────────────────────

@Composable
private fun ShapeAndMotionPanel(currentIntensity: ShapeIntensity, onSelect: (ShapeIntensity) -> Unit) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.SetShapeMotion), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            Text(tr(Str.SetExpressiveness), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(
                tr(Str.SetExpressivenessHintPhone),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            SegmentedToggle(
                options = ShapeIntensity.entries,
                selected = currentIntensity,
                label = { it.displayName },
                onSelect = onSelect,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

// ── Playback ─────────────────────────────────────────────────────────────────

@Composable
private fun PlaybackPanel(
    settings: AppSettings,
    onSelectQuality: (StreamQuality) -> Unit,
    onLowLatencyChange: (Boolean) -> Unit,
    onAnimateEmotesChange: (Boolean) -> Unit,
    onBackgroundPlayChange: (Boolean) -> Unit,
    onPipOnLeaveChange: (Boolean) -> Unit,
    onMiniPlayerChange: (Boolean) -> Unit,
    onAudioOnlyInBackgroundChange: (Boolean) -> Unit,
    onAudioNormalizerChange: (Boolean) -> Unit,
    onAudioLevellingChange: (AudioLevelling) -> Unit,
    onAudioBoostChange: (Int) -> Unit,
    onSwipeGesturesChange: (Boolean) -> Unit,
) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.SetPlayback), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))

            Text(tr(Str.SetPreferredQuality), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(
                tr(Str.SetPreferredQualityHint),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            // A horizontally scrolling chip row rather than SegmentedToggle: seven
            // quality tiers do not fit an unscrolled pill track on a phone width.
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(StreamQuality.entries) { quality ->
                    val selected = settings.preferredQuality.equals(quality.name, ignoreCase = true)
                    ExpressiveFilterChip(label = quality.label, selected = selected, onClick = { onSelectQuality(quality) })
                }
            }

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetLowLatency), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetLowLatencyHintDesk),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = settings.lowLatencyMode, onCheckedChange = onLowLatencyChange)
            }

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetSwipeGestures), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetSwipeGesturesHint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = settings.playerSwipeGestures, onCheckedChange = onSwipeGesturesChange)
            }

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetEvenAudio), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetEvenAudioHintPhone),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = settings.audioNormalizer, onCheckedChange = onAudioNormalizerChange)
            }
            // How strongly, only while it is on. Applied live like the switch.
            if (settings.audioNormalizer) {
                Spacer(Modifier.height(16.dp))
                SegmentedToggle(
                    options = AudioLevelling.entries,
                    selected = settings.audioLevelling,
                    label = { it.label },
                    onSelect = onAudioLevellingChange,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    settings.audioLevelling.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
            }

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))

            Text(tr(Str.SetAudioBoost), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(
                tr(Str.SetAudioBoostHint) + if (AudioBoost.mayClip(settings.audioBoostPercent)) " " + tr(Str.SetAudioBoostWarn) else "",
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            SegmentedToggle(
                options = AudioBoost.CHOICES,
                selected = AudioBoost.CHOICES.minByOrNull { kotlin.math.abs(it - settings.audioBoostPercent) } ?: AudioBoost.OFF,
                label = { if (it == AudioBoost.OFF) tr(Str.AudioBoostOff) else "$it%" },
                onSelect = onAudioBoostChange,
            )

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetMiniPlayer), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetMiniPlayerHintPhone),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = settings.miniPlayerOnLeave, onCheckedChange = onMiniPlayerChange)
            }

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetBackgroundPlay), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetBackgroundPlayHint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = settings.backgroundPlay, onCheckedChange = onBackgroundPlayChange)
            }

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetPip), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetPipHint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = settings.pipOnLeave, onCheckedChange = onPipOnLeaveChange)
            }

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetAudioOnlyBackground), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetAudioOnlyBackgroundHint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = settings.audioOnlyInBackground, onCheckedChange = onAudioOnlyInBackgroundChange)
            }

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetAnimateEmotes), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetAnimateEmotesHintPhone),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = settings.animateEmotes, onCheckedChange = onAnimateEmotesChange)
            }
        }
    }
}

// ── Notifications ────────────────────────────────────────────────────────────

/**
 * Go-live alerts. Turning them on asks for notification permission (Android 13+),
 * and the panel says so when Android is blocking them anyway, with a way to the
 * system settings for the "Channels going live" channel.
 */
@Composable
private fun NotificationsPanel(
    enabled: Boolean,
    signedIn: Boolean,
    showNote: Boolean,
    onDismissNote: () -> Unit,
    alertChannels: Set<String>,
    onEnabledChange: (Boolean) -> Unit,
    onRemoveChannel: (String) -> Unit,
    onTurnOffAll: () -> Unit,
    onlyDrops: Boolean,
    onOnlyDropsChange: (Boolean) -> Unit,
) {
    val c = PureTvTheme.colors
    val context = LocalContext.current
    val notifications = koinInject<GoLiveNotifications>()
    var blocked by remember { mutableStateOf(!notifications.canPost()) }
    val requestPermission = rememberNotificationPermissionRequest { blocked = !notifications.canPost() }
    // Back from system settings: re-read whether Android lets them through.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { blocked = !notifications.canPost() }

    ExpressivePanel {
        Column {
            Text(tr(Str.SetNotifications), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            if (showNote) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text(GoLiveText.PER_CHANNEL_NOTE, style = MaterialTheme.typography.bodyMedium, color = c.onSurface, modifier = Modifier.weight(1f))
                    ExpressiveButton(text = tr(Str.GotIt), onClick = onDismissNote, style = ExpressiveButtonStyle.Outlined, size = ExpressiveButtonSize.Small)
                }
                ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetBellAlerts), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetBellAlertsHintPhone),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(
                    checked = enabled,
                    onCheckedChange = { on ->
                        onEnabledChange(on)
                        if (on) requestPermission()
                    },
                )
            }

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetDropsOnly), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(tr(Str.SetDropsOnlyHint), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    ExpressiveButton(
                        text = tr(Str.DropsOpenPage),
                        onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DROPS_PAGE_URL))) },
                        style = ExpressiveButtonStyle.Outlined,
                        size = ExpressiveButtonSize.Small,
                    )
                }
                ExpressiveSwitch(checked = onlyDrops, onCheckedChange = onOnlyDropsChange)
            }

            if (enabled && blocked) {
                Spacer(Modifier.height(16.dp))
                Text(
                    tr(Str.SetNotificationsBlocked),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.error,
                )
            }

            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            if (alertChannels.isEmpty()) {
                Text(
                    tr(Str.SetNoAlertChannelsPhone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text(
                        when {
                            !signedIn -> tr(Str.SetAlertsPausedSignIn, "count" to alertChannels.size)
                            else -> trn(Str.SetAlertsForCount, alertChannels.size)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = c.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    ExpressiveButton(text = tr(Str.SetTurnOffAll), onClick = onTurnOffAll, style = ExpressiveButtonStyle.Outlined)
                }
                alertChannels.sorted().forEach { login ->
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        Text(login, style = MaterialTheme.typography.bodyLarge, color = c.onSurface, modifier = Modifier.weight(1f))
                        ExpressiveButton(
                            text = tr(Str.Remove),
                            onClick = { onRemoveChannel(login) },
                            style = ExpressiveButtonStyle.Outlined,
                            size = ExpressiveButtonSize.Small,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            ExpressiveButton(
                text = tr(Str.NotificationSettings),
                onClick = {
                    notifications.ensureChannel()
                    // With the whole app blocked, the channel page has nothing to
                    // switch on, so go to the app's notification page instead.
                    val intent = if (blocked) {
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    } else {
                        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, GoLiveNotifications.CHANNEL_ID)
                    }.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    runCatching { context.startActivity(intent) }
                },
                style = ExpressiveButtonStyle.Tonal,
            )
        }
    }
}

// ── Ad blocking ──────────────────────────────────────────────────────────────

/**
 * Android's ad blocking is in-process (the OkHttp playlist interceptor strips
 * pods locally), so unlike desktop's proxy-based blocker there is a real
 * on/off switch here rather than a static fact panel. The custom-proxy /
 * strategy controls were removed before this pass: they had no effect on
 * Android and are not restored here.
 */
@Composable
private fun ChatPanel(
    selected: ChatTextSize,
    onSelect: (ChatTextSize) -> Unit,
    showBadges: Boolean,
    onShowBadgesChange: (Boolean) -> Unit,
    chatHistory: Boolean,
    onChatHistoryChange: (Boolean) -> Unit,
) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.Chat), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            Text(tr(Str.SetTextSize), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(
                tr(Str.SetTextSizeHintPhone),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ChatTextSize.entries) { size ->
                    ExpressiveFilterChip(label = size.label, selected = size == selected, onClick = { onSelect(size) })
                }
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetShowBadges), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetShowBadgesHintPhone),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = showBadges, onCheckedChange = onShowBadgesChange)
            }
            ExpressiveDivider(Modifier.padding(vertical = 24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetChatHistory), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetChatHistoryHintPhone),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = chatHistory, onCheckedChange = onChatHistoryChange)
            }
        }
    }
}

@Composable
private fun AdBlockPanel(adBlockEnabled: Boolean, onAdBlockEnabledChange: (Boolean) -> Unit) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.SetAdBlocking), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr(Str.SetEnableAdBlock), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                    Text(
                        tr(Str.SetEnableAdBlockHint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                ExpressiveSwitch(checked = adBlockEnabled, onCheckedChange = onAdBlockEnabledChange)
            }

            if (BuildConfig.DEBUG) {
                ExpressiveDivider(Modifier.padding(vertical = 24.dp))
                var simulateAds by remember { mutableStateOf(AdSimulator.enabled) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text(
                        "Simulate ads (debug)",
                        style = MaterialTheme.typography.titleMedium,
                        color = c.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    ExpressiveSwitch(
                        checked = simulateAds,
                        onCheckedChange = {
                            simulateAds = it
                            AdSimulator.enabled = it
                        },
                    )
                }
            }
        }
    }
}

// ── Account ──────────────────────────────────────────────────────────────────

@Composable
private fun AccountPanel(isLoggedIn: Boolean, username: String?, onLogOut: () -> Unit) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.SetAccount), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(20.dp))
            if (isLoggedIn) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text(
                        username ?: tr(Str.LoggedIn),
                        style = MaterialTheme.typography.titleMedium,
                        color = c.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ExpressiveButton(text = tr(Str.LogOut), onClick = onLogOut, style = ExpressiveButtonStyle.Outlined)
                }
            } else {
                Text(
                    tr(Str.NotLoggedInPhone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
            }
        }
    }
}

// ── About ────────────────────────────────────────────────────────────────────

@Composable
private fun AboutPanel(
    currentVersion: String,
    state: AndroidUpdateState,
    onCheck: () -> Unit,
    onInstall: (AndroidUpdateInfo) -> Unit,
    onGrantConsent: () -> Unit,
) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text("PureTV for Twitch", style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Text("v$currentVersion", style = PureTvType.data, color = c.onSurfaceVariant)

            when (state) {
                is AndroidUpdateState.Available -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    Text(
                        tr(Str.UpdateAvailable, "version" to state.info.versionName),
                        style = PureTvType.data,
                        color = c.primary,
                    )
                    if (state.info.notes.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            state.info.notes.lineSequence().firstOrNull().orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    ExpressiveButton(text = tr(Str.DownloadAndInstall), onClick = { onInstall(state.info) })
                }
                is AndroidUpdateState.Downloading -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    Text(
                        tr(Str.DownloadingPercent, "percent" to (state.progress * 100).toInt().toString()),
                        style = PureTvType.data,
                        color = c.onSurfaceVariant,
                    )
                }
                AndroidUpdateState.Installing -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    Text(tr(Str.StartingInstaller), style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
                }
                AndroidUpdateState.Checking -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    Text(tr(Str.CheckingForUpdates), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
                AndroidUpdateState.UpToDate -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    Text(tr(Str.OnLatestVersion), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    ExpressiveButton(text = tr(Str.CheckAgain), onClick = onCheck, style = ExpressiveButtonStyle.Outlined)
                }
                is AndroidUpdateState.Error -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    Text(state.message, style = MaterialTheme.typography.bodyMedium, color = c.error)
                    Spacer(Modifier.height(12.dp))
                    ExpressiveButton(text = tr(Str.TryAgain), onClick = onCheck, style = ExpressiveButtonStyle.Outlined)
                }
                is AndroidUpdateState.NeedsInstallConsent -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    Text(
                        tr(Str.UpdateReadyToInstall, "version" to state.info.versionName),
                        style = PureTvType.data,
                        color = c.primary,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (state.settingsResolvable) {
                        // Nothing is downloaded yet, so leaving for Settings costs
                        // nothing even if this app is stopped on the way back.
                        Text(
                            tr(Str.UpdateNeedsPermission),
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        ExpressiveButton(text = tr(Str.AllowAndContinue), onClick = onGrantConsent)
                    } else {
                        Text(
                            tr(Str.UpdateNoPermissionScreen),
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        ExpressiveButton(text = tr(Str.SetCheckForUpdates), onClick = onCheck, style = ExpressiveButtonStyle.Outlined)
                    }
                }
                AndroidUpdateState.Idle -> {
                    Spacer(Modifier.height(20.dp))
                    ExpressiveDivider()
                    Spacer(Modifier.height(20.dp))
                    ExpressiveButton(text = tr(Str.SetCheckForUpdates), onClick = onCheck, style = ExpressiveButtonStyle.Outlined)
                }
            }

            Spacer(Modifier.height(20.dp))
            ExpressiveDivider()
            Spacer(Modifier.height(20.dp))
            Text(
                tr(Str.SideloadedDisclaimer),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
        }
    }
}

// ── Report a problem ─────────────────────────────────────────────────────────

/**
 * Copies what a bug report needs (version, Android version, device, a few settings; no
 * account name, token or code) and opens a new GitHub issue with the short fields filled
 * in. PureTV sends nothing itself.
 */
@Composable
private fun ReportProblemPanel(version: String, settingsSummary: String, adBlockSummary: () -> String, signedIn: Boolean) {
    val c = PureTvTheme.colors
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    var done by remember { mutableStateOf(false) }
    ExpressivePanel {
        Column {
            Text(tr(Str.SetReportProblem), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(
                tr(if (done) Str.SetReportProblemDone else Str.SetReportProblemHint),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            ExpressiveButton(
                text = tr(Str.SetReportProblem),
                onClick = {
                    val report = ProblemReport(
                        app = "Android",
                        version = version,
                        platform = "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), " +
                            "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
                        engine = null,
                        sections = listOf(
                            "Settings" to "signed in: ${if (signedIn) "yes" else "no"}\n$settingsSummary",
                            "Ad blocking" to adBlockSummary(),
                        ),
                    )
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(report.text()))
                    runCatching { uriHandler.openUri(report.issueUrl()) }
                    done = true
                },
                style = ExpressiveButtonStyle.Outlined,
            )
        }
    }
}
