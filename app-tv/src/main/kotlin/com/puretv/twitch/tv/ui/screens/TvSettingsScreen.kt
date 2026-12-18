package com.puretv.twitch.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import com.puretv.twitch.core.adblock.AdBlockStrategy
import com.puretv.twitch.core.audio.AudioBoost
import com.puretv.twitch.core.audio.AudioLevelling
import com.puretv.twitch.core.i18n.LanguageSetting
import com.puretv.twitch.core.support.ProblemReport
import com.puretv.twitch.tv.ui.QrCode
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import com.puretv.twitch.core.model.ChatTextSize
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.model.TV_CHAT_BESIDE_VIDEO
import com.puretv.twitch.core.model.TV_CHAT_OVER_VIDEO
import com.puretv.twitch.core.notify.GoLiveAlerts
import com.puretv.twitch.core.notify.GoLiveText
import com.puretv.twitch.tv.data.AppSettingsStore
import com.puretv.twitch.tv.ui.SettingsViewModel
import com.puretv.twitch.tv.ui.components.ExpressiveIcons
import com.puretv.twitch.tv.ui.components.TvButtonStyle
import com.puretv.twitch.tv.ui.components.TvDivider
import com.puretv.twitch.tv.ui.components.TvExpressiveButton
import com.puretv.twitch.tv.ui.components.TvExpressiveIconButton
import com.puretv.twitch.tv.ui.components.TvFilterChip
import com.puretv.twitch.tv.ui.components.TvPageTitle
import com.puretv.twitch.tv.ui.components.TvPanel
import com.puretv.twitch.tv.ui.components.tvFocusClickable
import com.puretv.twitch.tv.ui.theme.PureTvTvTheme
import com.puretv.twitch.tv.ui.theme.PureTvTvType
import com.puretv.twitch.tv.ui.theme.ThemeVariant
import com.puretv.twitch.tv.ui.theme.themeColors
import com.puretv.twitch.tv.update.TvUpdateManager
import com.puretv.twitch.tv.update.TvUpdateState
import kotlin.math.abs
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

/**
 * SECTION 07.2 / 10.4: focusable settings rows mirroring the phone app's
 * `SettingsScreen` content (colour, preferred quality, ad-block
 * toggle/strategy, account/sign-out, software update) but laid out as a
 * single D-pad-navigable column of [TvPanel]s rather than scrollable
 * Material3 list items, per the 10-foot pattern used throughout `app-tv`.
 *
 * There is no shape-intensity control here: TV's theme exposes no shape
 * dial, and dialing corner roundness with a remote is not a meaningful
 * interaction, so that desktop-only panel has no TV counterpart.
 */
@Composable
fun TvSettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsState()
    val updateManager = koinInject<TvUpdateManager>()
    val updateState by updateManager.state.collectAsState()
    val c = PureTvTvTheme.colors

    // The colour picker writes straight to the store: it's a pure presentation
    // setting with no ViewModel-side validation, same class of write as
    // SettingsViewModel's own setters underneath, just without a dedicated
    // method (mirrors desktop's SettingsContent.kt ColourPanel).
    val settingsStore = koinInject<AppSettingsStore>()
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.surface)
            .verticalScroll(rememberScrollState())
            .padding(48.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            TvExpressiveIconButton(icon = ExpressiveIcons.Back, contentDescription = tr(Str.Back), onClick = onBack)
            TvPageTitle(tr(Str.NavSettings))
        }

        TvPanel {
            LanguageSection(
                current = state.settings.language,
                onSelect = { choice -> scope.launch { settingsStore.update { it.copy(language = choice) } } },
            )
        }
        TvDivider()

        TvPanel {
            ColourSection(
                currentVariant = ThemeVariant.fromKey(state.settings.theme),
                onSelect = { variant -> scope.launch { settingsStore.update { it.copy(theme = variant.key) } } },
            )
        }
        TvDivider()

        TvPanel {
            StreamQualitySection(
                selected = state.settings.preferredQuality,
                onSelect = viewModel::setPreferredQuality,
                lowLatency = state.settings.lowLatencyMode,
                onLowLatencyChange = viewModel::setLowLatency,
                audioNormalizer = state.settings.audioNormalizer,
                onAudioNormalizerChange = viewModel::setAudioNormalizer,
                audioLevelling = state.settings.audioLevelling,
                onAudioLevellingChange = viewModel::setAudioLevelling,
                audioBoost = state.settings.audioBoostPercent,
                onAudioBoostChange = viewModel::setAudioBoost,
            )
        }
        TvDivider()

        TvPanel {
            RemoteControlSection(
                upDownFlips = state.settings.tvRemoteFlip,
                onUpDownFlipsChange = viewModel::setTvRemoteFlip,
            )
        }
        TvDivider()

        TvPanel {
            ChatTextSizeSection(
                selected = ChatTextSize.from(state.settings.chatFontSize),
                onSelect = viewModel::setChatTextSize,
            )
        }
        TvDivider()

        TvPanel {
            ChatBadgesSection(
                enabled = state.settings.showBadges,
                onEnabledChange = viewModel::setShowBadges,
                animateEmotes = state.settings.animateEmotes,
                onAnimateEmotesChange = viewModel::setAnimateEmotes,
                chatHistory = state.settings.chatHistory,
                onChatHistoryChange = viewModel::setChatHistory,
            )
        }
        TvDivider()

        TvPanel {
            ChatPlacementSection(
                mode = state.settings.tvChatMode,
                onModeSelect = viewModel::setTvChatMode,
                opacity = state.settings.tvChatOpacity,
                onOpacitySelect = viewModel::setTvChatOpacity,
            )
        }
        TvDivider()

        TvPanel {
            AdBlockSection(
                enabled = state.settings.adBlockEnabled,
                onEnabledChange = viewModel::setAdBlockEnabled,
                strategyKey = state.settings.adBlockStrategy,
                onStrategySelect = viewModel::setAdBlockStrategy,
            )
        }
        TvDivider()

        TvPanel {
            GoLiveSection(
                enabled = state.settings.liveNotifications,
                onEnabledChange = viewModel::setLiveNotifications,
                showNote = GoLiveAlerts.showPerChannelNote(state.settings),
                onDismissNote = viewModel::dismissPerChannelNote,
                alertChannels = state.settings.notifyChannels,
                onRemoveChannel = viewModel::removeAlertChannel,
                onTurnOffAll = viewModel::turnOffAllAlertChannels,
            )
        }
        TvDivider()

        TvPanel {
            AccountSection(
                isLoggedIn = state.isLoggedIn,
                username = state.loginUsername,
                onLogOut = viewModel::logOut,
            )
        }
        TvDivider()

        TvPanel {
            SoftwareUpdateSection(
                currentVersion = updateManager.currentVersionName,
                state = updateState,
                onCheck = { updateManager.checkForUpdates(force = true) },
                onInstall = { info -> updateManager.downloadAndInstall(info) },
                onGrantConsent = { updateManager.openInstallSettings() },
            )
        }
        TvDivider()

        TvPanel {
            ReportProblemSection(version = updateManager.currentVersionName)
        }
    }
}

// ── Language ─────────────────────────────────────────────────────────────

/**
 * System default plus each language, named in its own language so someone who
 * picked one they can't read can still find their way back. The chips wrap: seven
 * of them do not fit one row at TV scale in the longer languages.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageSection(current: String, onSelect: (String) -> Unit) {
    val c = PureTvTvTheme.colors
    val selected = if (current in LanguageSetting.choices) current else LanguageSetting.SYSTEM
    Column {
        Text(tr(Str.LanguageTitle), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(8.dp))
        Text(tr(Str.LanguageHint), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LanguageSetting.choices.forEach { choice ->
                TvFilterChip(label = LanguageSetting.label(choice), selected = choice == selected, onClick = { onSelect(choice) })
            }
        }
    }
}

// ── Colour ───────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColourSection(currentVariant: ThemeVariant, onSelect: (ThemeVariant) -> Unit) {
    val c = PureTvTvTheme.colors
    Column {
        Text(tr(Str.SetColour), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(8.dp))
        Text(
            tr(Str.SetColourHint),
            style = MaterialTheme.typography.bodyLarge,
            color = c.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ThemeVariant.entries.forEach { variant ->
                ColourSwatch(variant = variant, selected = variant == currentVariant, onClick = { onSelect(variant) })
            }
        }
    }
}

/**
 * One palette tile. Always previews its OWN colours, read from [themeColors],
 * never the currently active theme, so every swatch shows what picking it
 * would actually look like.
 */
@Composable
private fun ColourSwatch(variant: ThemeVariant, selected: Boolean, onClick: () -> Unit) {
    val shapes = PureTvTvTheme.shapes
    val vc = themeColors[variant]!!
    val interaction = remember { MutableInteractionSource() }

    Column(
        modifier = Modifier
            .width(240.dp)
            .tvFocusClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = shapes.sm,
                focusRadius = shapes.cardFocus,
                color = if (selected) vc.primary else Color.Transparent,
                focusColor = vc.primary,
                scale = 1.04f,
            )
            .padding(6.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(shapes.sm))
                .background(vc.surfaceLow)
                .padding(20.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.foundation.layout.Box(
                    Modifier.weight(2f).height(60.dp).clip(RoundedCornerShape(shapes.sm)).background(vc.primary),
                )
                androidx.compose.foundation.layout.Box(
                    Modifier.weight(1f).height(60.dp).clip(RoundedCornerShape(shapes.sm)).background(vc.secondaryContainer),
                )
                androidx.compose.foundation.layout.Box(
                    Modifier.weight(1f).height(60.dp).clip(RoundedCornerShape(shapes.sm)).background(vc.tertiaryContainer),
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (selected) {
                    Icon(ExpressiveIcons.Check, contentDescription = null, tint = vc.primary, modifier = Modifier.size(22.dp))
                }
                Text(variant.displayName, style = MaterialTheme.typography.titleMedium, color = vc.onSurface)
            }
            Spacer(Modifier.height(4.dp))
            Text(variant.seed, style = PureTvTvType.data, color = vc.onSurfaceVariant)
        }
    }
}

// ── Stream quality ──────────────────────────────────────────────────────

@Composable
private fun StreamQualitySection(
    selected: String,
    onSelect: (StreamQuality) -> Unit,
    lowLatency: Boolean,
    onLowLatencyChange: (Boolean) -> Unit,
    audioNormalizer: Boolean,
    onAudioNormalizerChange: (Boolean) -> Unit,
    audioLevelling: AudioLevelling,
    onAudioLevellingChange: (AudioLevelling) -> Unit,
    audioBoost: Int,
    onAudioBoostChange: (Int) -> Unit,
) {
    val c = PureTvTvTheme.colors
    Column {
        Text(tr(Str.StreamQuality), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            StreamQuality.entries.forEach { quality ->
                TvFilterChip(
                    label = quality.label,
                    selected = selected.equals(quality.name, ignoreCase = true),
                    onClick = { onSelect(quality) },
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        TvDivider()
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(tr(Str.SetLowLatency), style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
                Text(
                    tr(Str.SetLowLatencyHintTv),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
            }
            Switch(checked = lowLatency, onCheckedChange = onLowLatencyChange)
        }
        Spacer(Modifier.height(20.dp))
        TvDivider()
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(tr(Str.SetEvenAudio), style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
                Text(
                    tr(Str.SetEvenAudioHintPhone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
            }
            Switch(checked = audioNormalizer, onCheckedChange = onAudioNormalizerChange)
        }
        // How strongly, only while it is on. Applied live like the switch.
        if (audioNormalizer) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AudioLevelling.entries.forEach { level ->
                    TvFilterChip(
                        label = level.label,
                        selected = level == audioLevelling,
                        onClick = { onAudioLevellingChange(level) },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(audioLevelling.description, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))
        Text(tr(Str.SetAudioBoost), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(6.dp))
        Text(
            tr(Str.SetAudioBoostHint) + if (AudioBoost.mayClip(audioBoost)) " " + tr(Str.SetAudioBoostWarn) else "",
            style = MaterialTheme.typography.bodyMedium,
            color = c.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AudioBoost.CHOICES.forEach { choice ->
                TvFilterChip(
                    label = if (choice == AudioBoost.OFF) tr(Str.AudioBoostOff) else "$choice%",
                    selected = choice == AudioBoost.CHOICES.minByOrNull { kotlin.math.abs(it - audioBoost) },
                    onClick = { onAudioBoostChange(choice) },
                )
            }
        }
    }
}

// ── Remote control ────────────────────────────────────────────────────────

@Composable
private fun RemoteControlSection(
    upDownFlips: Boolean,
    onUpDownFlipsChange: (Boolean) -> Unit,
) {
    val c = PureTvTvTheme.colors
    Column {
        Text(tr(Str.RemoteControl), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(tr(Str.UpDownChangeChannel), style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
                Text(
                    tr(Str.UpDownChangeChannelHint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
            }
            Switch(checked = upDownFlips, onCheckedChange = onUpDownFlipsChange)
        }
    }
}

// ── Chat ──────────────────────────────────────────────────────────────────

@Composable
private fun ChatBadgesSection(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    animateEmotes: Boolean,
    onAnimateEmotesChange: (Boolean) -> Unit,
    chatHistory: Boolean,
    onChatHistoryChange: (Boolean) -> Unit,
) {
    val c = PureTvTvTheme.colors
    Column {
        Text(tr(Str.Chat), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(20.dp))
        ChatSwitchRow(
            title = tr(Str.SetShowBadges),
            body = tr(Str.SetShowBadgesHintPhone),
            checked = enabled,
            onCheckedChange = onEnabledChange,
        )
        Spacer(Modifier.height(20.dp))
        ChatSwitchRow(
            title = tr(Str.SetAnimateEmotes),
            body = tr(Str.SetAnimateEmotesHintTv),
            checked = animateEmotes,
            onCheckedChange = onAnimateEmotesChange,
        )
        Spacer(Modifier.height(20.dp))
        ChatSwitchRow(
            title = tr(Str.SetChatHistory),
            body = tr(Str.SetChatHistoryHintTv),
            checked = chatHistory,
            onCheckedChange = onChatHistoryChange,
        )
    }
}

@Composable
private fun ChatSwitchRow(title: String, body: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val c = PureTvTvTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ChatTextSizeSection(selected: ChatTextSize, onSelect: (ChatTextSize) -> Unit) {
    val c = PureTvTvTheme.colors
    Column {
        Text(tr(Str.ChatTextSize), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(8.dp))
        Text(
            tr(Str.ChatTextSizeHintTv),
            style = MaterialTheme.typography.bodyLarge,
            color = c.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ChatTextSize.entries.forEach { size ->
                TvFilterChip(label = size.label, selected = size == selected, onClick = { onSelect(size) })
            }
        }
    }
}

/** The chat background choices, as (label, opacity). */
private val ChatOpacityChoices = listOf("40%" to 0.4f, "60%" to 0.6f, "85%" to 0.85f, "100%" to 1f)

@Composable
private fun ChatPlacementSection(
    mode: String,
    onModeSelect: (String) -> Unit,
    opacity: Float,
    onOpacitySelect: (Float) -> Unit,
) {
    val c = PureTvTvTheme.colors
    Column {
        Text(tr(Str.ChatPosition), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(8.dp))
        Text(
            tr(Str.ChatPositionHintTv),
            style = MaterialTheme.typography.bodyLarge,
            color = c.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            TvFilterChip(
                label = tr(Str.ChatPlacementOver),
                selected = mode != TV_CHAT_BESIDE_VIDEO,
                onClick = { onModeSelect(TV_CHAT_OVER_VIDEO) },
            )
            TvFilterChip(
                label = tr(Str.BesideTheVideo),
                selected = mode == TV_CHAT_BESIDE_VIDEO,
                onClick = { onModeSelect(TV_CHAT_BESIDE_VIDEO) },
            )
        }
        Spacer(Modifier.height(20.dp))
        TvDivider()
        Spacer(Modifier.height(20.dp))
        Text(tr(Str.ChatBackground), style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
        Text(
            tr(Str.ChatBackgroundHint),
            style = MaterialTheme.typography.bodyMedium,
            color = c.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        // The stored value is matched to the nearest choice, so any saved number
        // still shows one chip as selected.
        val nearest = ChatOpacityChoices.minBy { abs(it.second - opacity) }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ChatOpacityChoices.forEach { choice ->
                TvFilterChip(
                    label = choice.first,
                    selected = choice == nearest,
                    onClick = { onOpacitySelect(choice.second) },
                )
            }
        }
    }
}

// ── Ad blocking ─────────────────────────────────────────────────────────

@Composable
private fun AdBlockSection(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    strategyKey: String,
    onStrategySelect: (AdBlockStrategy) -> Unit,
) {
    val c = PureTvTvTheme.colors
    Column {
        Text(tr(Str.SetAdBlocking), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(tr(Str.Enabled), style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        Spacer(Modifier.height(20.dp))
        TvDivider()
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            AdBlockStrategy.entries.forEach { strategy ->
                TvFilterChip(
                    label = strategyLabel(strategy),
                    selected = strategyKey.equals(strategy.name, ignoreCase = true),
                    onClick = { onStrategySelect(strategy) },
                )
            }
        }
    }
}

private fun strategyLabel(strategy: AdBlockStrategy): String = when (strategy) {
    AdBlockStrategy.PROXY_PRIMARY -> tr(Str.StrategyProxy)
    AdBlockStrategy.MANIFEST_REWRITE_ONLY -> tr(Str.StrategyManifest)
    AdBlockStrategy.DISABLED -> tr(Str.StrategyDisabled)
}

// ── Go-live banner ──────────────────────────────────────────────────────

@Composable
private fun GoLiveSection(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    showNote: Boolean,
    onDismissNote: () -> Unit,
    alertChannels: Set<String>,
    onRemoveChannel: (String) -> Unit,
    onTurnOffAll: () -> Unit,
) {
    val c = PureTvTvTheme.colors
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(tr(Str.GoLiveBanner), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
                Spacer(Modifier.height(8.dp))
                Text(
                    tr(Str.GoLiveBannerHint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.onSurfaceVariant,
                )
            }
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        if (showNote) {
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Text(
                    GoLiveText.PER_CHANNEL_NOTE,
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TvExpressiveButton(text = tr(Str.GotIt), onClick = onDismissNote, style = TvButtonStyle.Outlined)
            }
        }
        if (alertChannels.isEmpty()) {
            Spacer(Modifier.height(20.dp))
            Text(
                tr(Str.NoBannerChannels),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
        } else {
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        trn(Str.BannersForCount, alertChannels.size),
                        style = MaterialTheme.typography.titleMedium,
                        color = c.onSurface,
                    )
                }
                TvExpressiveButton(text = tr(Str.SetTurnOffAll), onClick = onTurnOffAll, style = TvButtonStyle.Outlined)
            }
            alertChannels.sorted().forEach { login ->
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Text(login, style = MaterialTheme.typography.bodyLarge, color = c.onSurface, modifier = Modifier.weight(1f))
                    TvExpressiveButton(text = tr(Str.Remove), onClick = { onRemoveChannel(login) }, style = TvButtonStyle.Outlined)
                }
            }
        }
    }
}

// ── Account ─────────────────────────────────────────────────────────────

@Composable
private fun AccountSection(isLoggedIn: Boolean, username: String?, onLogOut: () -> Unit) {
    val c = PureTvTvTheme.colors
    Column {
        Text(tr(Str.SetAccount), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(20.dp))
        if (isLoggedIn) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(tr(Str.SignedInAs, "name" to (username ?: tr(Str.YourTwitchAccount))), style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
                TvExpressiveButton(text = tr(Str.SignOut), onClick = onLogOut, style = TvButtonStyle.Outlined, icon = ExpressiveIcons.SignOut)
            }
        } else {
            Text(
                tr(Str.NotSignedInTv),
                style = MaterialTheme.typography.bodyLarge,
                color = c.onSurfaceVariant,
            )
        }
    }
}

// ── Software update ─────────────────────────────────────────────────────

@Composable
private fun SoftwareUpdateSection(
    currentVersion: String,
    state: TvUpdateState,
    onCheck: () -> Unit,
    onInstall: (com.puretv.twitch.tv.update.TvUpdateInfo) -> Unit,
    onGrantConsent: () -> Unit,
) {
    val c = PureTvTvTheme.colors
    Column {
        Text(tr(Str.SoftwareUpdate), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(20.dp))
        Text(tr(Str.InstalledVersion, "version" to currentVersion), style = PureTvTvType.data, color = c.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        when (state) {
            is TvUpdateState.Available -> {
                Text(tr(Str.UpdateAvailable, "version" to state.info.versionName), style = PureTvTvType.data, color = c.primary)
                if (state.info.notes.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        state.info.notes.lineSequence().firstOrNull().orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(16.dp))
                TvExpressiveButton(text = tr(Str.DownloadAndInstall), onClick = { onInstall(state.info) }, icon = ExpressiveIcons.Download)
            }
            is TvUpdateState.Downloading -> {
                Text(tr(Str.DownloadingPercent, "percent" to (state.progress * 100).toInt().toString()), style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
            }
            TvUpdateState.Installing ->
                Text(tr(Str.StartingInstaller), style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
            TvUpdateState.Checking ->
                Text(tr(Str.CheckingForUpdates), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
            TvUpdateState.UpToDate -> {
                Text(tr(Str.OnLatestVersion), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                TvExpressiveButton(text = tr(Str.CheckAgain), onClick = onCheck, style = TvButtonStyle.Outlined, icon = ExpressiveIcons.Refresh)
            }
            is TvUpdateState.Error -> {
                Text(state.message, style = MaterialTheme.typography.bodyLarge, color = c.error)
                Spacer(Modifier.height(16.dp))
                TvExpressiveButton(text = tr(Str.TryAgain), onClick = onCheck, style = TvButtonStyle.Outlined, icon = ExpressiveIcons.Refresh)
            }
            is TvUpdateState.NeedsInstallConsent -> {
                Text(
                    tr(Str.UpdateReadyToInstall, "version" to state.info.versionName),
                    style = PureTvTvType.data,
                    color = c.primary,
                )
                Spacer(Modifier.height(8.dp))
                if (state.settingsResolvable) {
                    // Nothing has been downloaded yet, so leaving for Settings
                    // here costs nothing even if this app is stopped on the way.
                    // Coming back re-checks consent and continues on its own.
                    Text(
                        tr(Str.UpdateNeedsPermission),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    TvExpressiveButton(text = tr(Str.AllowAndContinue), onClick = onGrantConsent, icon = ExpressiveIcons.Download)
                } else {
                    // Fire OS publishes no per-app consent screen, so a button
                    // would go nowhere. Directions are the only honest option.
                    Text(
                        tr(Str.UpdateNoPermissionFireTv),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    TvExpressiveButton(text = tr(Str.SetCheckForUpdates), onClick = onCheck, style = TvButtonStyle.Outlined, icon = ExpressiveIcons.Refresh)
                }
            }
            TvUpdateState.Idle ->
                TvExpressiveButton(text = tr(Str.SetCheckForUpdates), onClick = onCheck, style = TvButtonStyle.Outlined, icon = ExpressiveIcons.Refresh)
        }
    }
}

// ── Report a problem ─────────────────────────────────────────────────────

/**
 * A TV has no keyboard and no browser worth using, so the report is a QR: scanned with a
 * phone it opens a new GitHub issue with this app, its version and the device already
 * filled in. The long details are not in the link; on a TV there is little to add to them.
 */
@Composable
private fun ReportProblemSection(version: String) {
    val c = PureTvTvTheme.colors
    val link = remember(version) {
        ProblemReport(
            app = "TV",
            version = version,
            platform = "Android TV ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}), " +
                "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
        ).issueUrl()
    }
    val qr = remember(link) { QrCode.generate(link, 360) }
    Column {
        Text(tr(Str.SetReportProblem), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Spacer(Modifier.height(8.dp))
        Text(tr(Str.ReportProblemTvHint), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        if (qr != null) {
            Spacer(Modifier.height(16.dp))
            // Focusable, so D-pad down reaches it and the page scrolls it into view: the page only
            // scrolls when focus moves, and nothing else in this section takes focus.
            var focused by remember { mutableStateOf(false) }
            androidx.compose.foundation.Image(
                bitmap = qr,
                contentDescription = tr(Str.SetReportProblem),
                modifier = Modifier
                    .size(180.dp)
                    .onFocusChanged { focused = it.isFocused }
                    .then(if (focused) Modifier.border(3.dp, c.primary, RoundedCornerShape(8.dp)) else Modifier)
                    .focusable(),
            )
        }
    }
}
