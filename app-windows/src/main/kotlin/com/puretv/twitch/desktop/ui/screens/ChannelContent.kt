package com.puretv.twitch.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.clips.ClipListState
import com.puretv.twitch.core.i18n.LocaleFormat
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import com.puretv.twitch.core.model.ChannelInfo
import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.model.ClipPeriod
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.model.VideoType
import com.puretv.twitch.core.model.formatClipDuration
import com.puretv.twitch.core.vod.VodFormat
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.platform.ShortcutKey
import com.puretv.twitch.desktop.player.formatTimecode
import com.puretv.twitch.desktop.ui.AddOutcome
import com.puretv.twitch.desktop.ui.ChannelViewModel
import com.puretv.twitch.desktop.ui.ClipListViewModel
import com.puretv.twitch.desktop.ui.MultiSession
import com.puretv.twitch.desktop.ui.VodLaunch
import com.puretv.twitch.desktop.ui.VodListState
import com.puretv.twitch.desktop.ui.VodListViewModel
import com.puretv.twitch.desktop.ui.WindowDestination
import com.puretv.twitch.desktop.ui.components.AlertBell
import com.puretv.twitch.desktop.ui.components.AnimatedReveal
import com.puretv.twitch.desktop.ui.components.CoverImage
import com.puretv.twitch.desktop.ui.components.ExpressiveButton
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonSize
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.desktop.ui.components.ExpressiveCard
import com.puretv.twitch.desktop.ui.components.ExpressiveChipRow
import com.puretv.twitch.desktop.ui.components.ExpressiveIconButton
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.ExpressivePanel
import com.puretv.twitch.desktop.ui.components.FollowButton
import com.puretv.twitch.desktop.ui.components.FollowControl
import com.puretv.twitch.desktop.ui.components.LivePill
import com.puretv.twitch.desktop.ui.components.LocalStreamPrewarm
import com.puretv.twitch.desktop.ui.components.MenuAction
import com.puretv.twitch.desktop.ui.components.SegmentedToggle
import com.puretv.twitch.desktop.ui.components.Skeleton
import com.puretv.twitch.desktop.ui.components.SoftImage
import com.puretv.twitch.desktop.ui.components.contextMenu
import com.puretv.twitch.desktop.ui.components.expressiveSurface
import com.puretv.twitch.desktop.ui.components.formatViewerCount
import com.puretv.twitch.desktop.ui.components.rememberAlertBell
import com.puretv.twitch.desktop.ui.components.rememberFollowControl
import com.puretv.twitch.desktop.ui.note
import com.puretv.twitch.desktop.ui.openInNewWindow
import com.puretv.twitch.desktop.ui.rememberDesktopViewModel
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import com.puretv.twitch.desktop.ui.theme.fadeInOnEnter
import com.puretv.twitch.desktop.ui.toTileSource
import kotlinx.coroutines.delay
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf

/**
 * Channel profile: a full-bleed banner that rides the pane's own top corners,
 * an avatar straddling its lower edge, the identity + action row, and a
 * two-column body pairing About / past broadcasts against the audience stats.
 *
 * Only real [ChannelViewModel] state drives this screen: `state.channel`
 * ([com.puretv.twitch.core.model.ChannelInfo]), `state.isLive`, and
 * `isFollowed`, so the header shows strictly the fields Twitch returns for a
 * channel (broadcaster type, total views). No live viewer/game data is
 * surfaced in the header because this screen's own state never exposes it;
 * that lives in [ChannelStatsPanel], which polls independently.
 */
@Composable
fun ChannelContent(
    koin: Koin,
    channelLogin: String,
    onWatch: () -> Unit,
    onPlayVod: (VodLaunch) -> Unit,
    onPlayClip: (ClipInfo) -> Unit = {},
    onBack: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    val viewModel = rememberDesktopViewModel(channelLogin) {
        koin.get<ChannelViewModel> { parametersOf(channelLogin) }
    }
    val state by viewModel.state.collectAsState()
    val c = PureTvTheme.colors

    // Opening a live channel's page is the strongest hint the viewer is about to
    // press Watch: resolve the stream now so playback starts at once.
    val prewarm = LocalStreamPrewarm.current
    LaunchedEffect(state.isLive, channelLogin) {
        if (state.isLive) prewarm?.invoke(channelLogin)
    }

    val channel = state.channel
    // The state has no loading or failed flag, only a channel that is still null. Placeholders
    // stand in for a few seconds; past that the lookup most likely failed, so the page stops
    // pretending it is still loading.
    var gaveUpWaiting by remember(channelLogin) { mutableStateOf(false) }
    LaunchedEffect(channelLogin) {
        delay(CHANNEL_PLACEHOLDER_MS)
        gaveUpWaiting = true
    }
    val displayName = channel?.displayName ?: channelLogin
    val bell = rememberAlertBell(remember { koin.get<DesktopSettingsStore>() }, channelLogin, displayName)
    val follow = rememberFollowControl(
        koin,
        broadcasterId = channel?.id.orEmpty(),
        login = channel?.login.orEmpty(),
        displayName = displayName,
        avatarUrl = channel?.profileImageUrl.orEmpty(),
    )
    val seed = channel?.login ?: channelLogin
    // Prefer the channel's offline banner; fall back to the profile portrait so
    // the duotone seed is never the only thing carrying the header.
    val bannerUrl = channel?.offlineImageUrl?.takeIf { it.isNotBlank() }
        ?: channel?.profileImageUrl?.takeIf { it.isNotBlank() }

    // The channel's videos, once its user id is known; null until then.
    val vods = channel?.id?.let { userId -> rememberPastBroadcasts(koin, userId, channelLogin, onPlayVod) }
    val vodState = vods?.state?.collectAsState()?.value
    // The first videos sit in the column beside the stats panel, as one block, so the
    // panel keeps its place beside them. Every video past those is its own lazy row:
    // paging through a long VOD history used to compose every row ever loaded.
    val inline = vodState?.videos?.take(INLINE_VODS).orEmpty()
    val lazyVods = vodState?.videos?.drop(INLINE_VODS).orEmpty()

    // Past broadcasts or clips, under one heading. Clips load the first time their tab
    // is shown, so a page opened only to press Watch asks Twitch for none.
    var section by remember(channelLogin) { mutableStateOf(ChannelSection.VIDEOS) }
    val clips = channel?.id?.let { userId -> rememberChannelClips(koin, userId, channelLogin, onPlayClip) }
    val clipState = clips?.vm?.state?.collectAsState()?.value
    LaunchedEffect(section, clips) { if (section == ChannelSection.CLIPS) clips?.vm?.start() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The clip grid fills the column beside the stats panel; as many cards as fit at
        // a readable size, never fewer than two.
        val clipColumns = clipColumnsFor(maxWidth - 64.dp - STATS_PANEL_WIDTH - 16.dp)
        // Rows of cards, so the grid pages lazily inside the page's one LazyColumn (a lazy
        // grid can't nest in it). The first rows sit beside the stats panel, like the videos.
        val clipRows = clipState?.clips?.chunked(clipColumns).orEmpty()
        val inlineClipRows = clipRows.take(INLINE_CLIP_ROWS)
        val lazyClipRows = clipRows.drop(INLINE_CLIP_ROWS)
        val sectionSwitch: @Composable () -> Unit = {
            SegmentedToggle(
                options = ChannelSection.entries,
                selected = section,
                label = { it.label },
                onSelect = { section = it },
                height = 40.dp,
            )
        }

        LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
            // The content pane itself is clipped to PureTvTheme.shapes.paneShape, and
            // this banner sits flush at its top edge, so the top corners round for
            // free; the banner's own bottom edge is a plain cut, mid-scroll.
            item(key = "banner") {
                Box(modifier = Modifier.fillMaxWidth().height(240.dp)) {
                    CoverImage(imageUrl = bannerUrl, seed = seed, contentDescription = displayName, modifier = Modifier.fillMaxSize())
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(0f to c.surface.copy(alpha = 0f), 0.6f to c.surface.copy(alpha = 0.5f), 1f to c.surface),
                        ),
                    )
                    ExpressiveIconButton(
                        icon = ExpressiveIcons.Back,
                        contentDescription = tr(Str.Back),
                        onClick = onBack,
                        style = ExpressiveButtonStyle.Tonal,
                        modifier = Modifier.align(Alignment.TopStart).padding(20.dp),
                    )
                }
            }

            item(key = "top") {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp)) {
                    IdentityRow(
                        displayName = displayName,
                        channel = channel,
                        isLive = state.isLive,
                        follow = follow,
                        bell = bell,
                        onWatch = onWatch,
                        onWatchInNewWindow = { openInNewWindow(WindowDestination.Stream(channelLogin)) },
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            AboutPanel(channel?.description, loading = channel == null && !gaveUpWaiting)
                            Spacer(Modifier.height(28.dp))
                            when (section) {
                                ChannelSection.VIDEOS ->
                                    if (vods != null && vodState != null) PastBroadcastsHead(vods, vodState, inline, sectionSwitch)
                                ChannelSection.CLIPS ->
                                    if (clips != null && clipState != null) ClipsHead(clips, clipState, inlineClipRows, clipColumns, sectionSwitch)
                            }
                        }
                        ChannelStatsPanel(koin = koin, channelLogin = channelLogin)
                    }
                }
            }

            if (section == ChannelSection.VIDEOS && vods != null) {
                items(lazyVods, key = { "vod:${it.id}" }) { v ->
                    // Lined up under the column above: the page gutter plus the stats panel's width and gap.
                    Box(Modifier.padding(start = 32.dp, end = 32.dp + STATS_PANEL_WIDTH + 16.dp, top = 8.dp).fadeInOnEnter()) {
                        vods.Row(v)
                    }
                }
            }
            if (section == ChannelSection.CLIPS && clips != null) {
                // Keyed by the row's first clip: the list never repeats a clip, so no two rows share one.
                items(lazyClipRows, key = { row -> "cliprow:${row.first().slug}" }) { row ->
                    Box(Modifier.padding(start = 32.dp, end = 32.dp + STATS_PANEL_WIDTH + 16.dp, top = 16.dp).fadeInOnEnter()) {
                        ClipGridRow(clips, row, clipColumns)
                    }
                }
            }

            item(key = "footer") {
                Column(Modifier.padding(horizontal = 32.dp)) {
                    if (section == ChannelSection.VIDEOS && vodState?.cursor != null && vods != null) {
                        Spacer(Modifier.height(12.dp))
                        ExpressiveButton(
                            text = tr(if (vodState.loading) Str.LoadingShort else Str.LoadMore),
                            onClick = vods.vm::loadMore,
                            style = ExpressiveButtonStyle.Outlined,
                            enabled = !vodState.loading,
                        )
                    }
                    if (section == ChannelSection.CLIPS && clips != null && clipState != null && clipState.clips.isNotEmpty()) {
                        when {
                            // A later page failed: the clips shown stay, with a way to ask again.
                            clipState.failed -> {
                                Spacer(Modifier.height(16.dp))
                                ExpressiveButton(text = tr(Str.ClipsLoadMoreFailed), onClick = clips.vm.list::retry, style = ExpressiveButtonStyle.Outlined)
                            }
                            clipState.cursor != null -> {
                                Spacer(Modifier.height(16.dp))
                                ExpressiveButton(
                                    text = tr(if (clipState.loading) Str.LoadingShort else Str.LoadMore),
                                    onClick = clips.vm.list::loadMore,
                                    style = ExpressiveButtonStyle.Outlined,
                                    enabled = !clipState.loading,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(40.dp))
                }
            }
        }
    }
}

/** How many videos sit beside the stats panel before the rest become lazy rows; enough to outrun the panel. */
private const val INLINE_VODS = 8

/** The stats panel's fixed width (see [ChannelStatsPanel]). */
private val STATS_PANEL_WIDTH = 300.dp

/**
 * The 144dp hero avatar, the display name + live pill, the metadata line, and
 * the primary actions, straddling the banner's lower edge by -72dp.
 */
@Composable
private fun IdentityRow(
    displayName: String,
    channel: ChannelInfo?,
    isLive: Boolean,
    follow: FollowControl?,
    bell: AlertBell,
    onWatch: () -> Unit,
    onWatchInNewWindow: () -> Unit,
) {
    val c = PureTvTheme.colors

    // Four large buttons need about 750dp. Beside the name they only fit on a
    // wide window; otherwise they would squeeze the name column to nothing (the
    // name vanished and "Partner" wrapped one letter per line), so below that
    // they get their own line under the name.
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().offset(y = (-72).dp)) {
        val inline = maxWidth >= 1180.dp
        val actions: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ExpressiveButton(
                    text = tr(if (isLive) Str.WatchNow else Str.ChannelIsOfflineButton),
                    onClick = onWatch,
                    style = ExpressiveButtonStyle.Filled,
                    size = ExpressiveButtonSize.Large,
                    icon = ExpressiveIcons.Play,
                    enabled = isLive,
                )
                FollowButton(follow, size = ExpressiveButtonSize.Large)
                ExpressiveButton(
                    text = tr(if (bell.on) Str.SetAlertsOn else Str.NotifyMe),
                    onClick = bell.toggle,
                    style = if (bell.on) ExpressiveButtonStyle.Tonal else ExpressiveButtonStyle.Outlined,
                    size = ExpressiveButtonSize.Large,
                    icon = if (bell.on) ExpressiveIcons.NotifyOn else ExpressiveIcons.Notify,
                )
                ExpressiveButton(
                    text = tr(Str.WatchInNewWindow),
                    onClick = onWatchInNewWindow,
                    style = ExpressiveButtonStyle.Outlined,
                    size = ExpressiveButtonSize.Large,
                    icon = ExpressiveIcons.OpenInNew,
                    enabled = isLive,
                )
            }
        }
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                HeroAvatar(displayName = displayName, imageUrl = channel?.profileImageUrl)
                Spacer(Modifier.width(20.dp))
                Column(modifier = Modifier.weight(1f).padding(bottom = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            displayName,
                            style = MaterialTheme.typography.displayMedium,
                            color = c.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // The live state arrives a moment after the page opens; the pill
                        // fades in beside the name instead of popping.
                        AnimatedVisibility(
                            visible = isLive,
                            enter = fadeIn(PureTvMotion.fade(PureTvMotion.Medium, PureTvMotion.Decelerate)) +
                                expandHorizontally(PureTvMotion.resize(), expandFrom = Alignment.Start),
                            exit = fadeOut(PureTvMotion.fade(PureTvMotion.Fast, PureTvMotion.Accelerate)) +
                                shrinkHorizontally(PureTvMotion.resize(), shrinkTowards = Alignment.Start),
                        ) {
                            LivePill(Modifier.padding(start = 14.dp), pulse = true)
                        }
                    }
                    // Metadata line: mono, real ChannelInfo fields only, separated by " · ".
                    val meta = buildList {
                        channel?.broadcasterType?.takeIf { it.isNotBlank() }
                            ?.let { add(LocaleFormat.broadcasterType(it)) }
                        channel?.viewCount?.takeIf { it > 0 }
                            ?.let { add(trn(Str.ViewsCount, it, "count" to formatViewerCount(it))) }
                    }
                    // Both lines arrive after the page opens (the channel loads, a follow is
                    // confirmed); they ease in under the name instead of jolting it upward.
                    AnimatedReveal(meta.takeIf { it.isNotEmpty() }?.joinToString("  ·  ")) { line ->
                        Column {
                            Spacer(Modifier.height(8.dp))
                            Text(line, style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                        }
                    }
                    AnimatedReveal(follow?.message ?: bell.message) { message ->
                        Column {
                            Spacer(Modifier.height(8.dp))
                            Text(message, style = MaterialTheme.typography.bodyMedium, color = c.primary)
                        }
                    }
                }
                if (inline) actions()
            }
            if (!inline) {
                Spacer(Modifier.height(16.dp))
                actions()
            }
        }
    }
}

/**
 * The avatar rests at 48dp radius and morphs to a full circle (72dp, half its
 * 144dp box) on hover. Built directly on [expressiveSurface] rather than
 * [com.puretv.twitch.desktop.ui.components.Avatar], which has no morph.
 */
@Composable
private fun HeroAvatar(displayName: String, imageUrl: String?) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .size(144.dp)
            .hoverable(interaction)
            .expressiveSurface(
                interaction = interaction,
                restRadius = 48.dp,
                hoverRadius = 72.dp,
                color = c.surfaceHigh,
                borderWidth = 5.dp,
                borderColor = c.surface,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (!imageUrl.isNullOrBlank()) {
            // The tile's own surfaceHigh fill is the placeholder the portrait fades in over.
            SoftImage(
                url = imageUrl,
                contentDescription = displayName,
                placeholder = Color.Transparent,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                displayName.take(1).uppercase(),
                style = MaterialTheme.typography.displayMedium,
                color = c.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun AboutPanel(description: String?, loading: Boolean) {
    val c = PureTvTheme.colors
    ExpressivePanel(modifier = Modifier.fillMaxWidth()) {
        Column {
            Text(tr(Str.About), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(12.dp))
            // While the channel loads, placeholder lines rather than "hasn't written a bio
            // yet" (which was a false statement for the first half second); the bio then
            // cross-fades in while the panel eases to its height.
            AnimatedContent(
                targetState = loading,
                transitionSpec = { PureTvMotion.contentSwap() },
                label = "aboutBio",
            ) { isLoading ->
                if (isLoading) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Skeleton(Modifier.fillMaxWidth(0.92f).height(16.dp).clip(PureTvTheme.shapes.smShape))
                        Skeleton(Modifier.fillMaxWidth(0.64f).height(16.dp).clip(PureTvTheme.shapes.smShape))
                    }
                } else {
                    val text = description?.takeIf { it.isNotBlank() }
                    Text(
                        text ?: tr(Str.NoBio),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (text != null) c.onSurfaceVariant else c.outline,
                    )
                }
            }
        }
    }
}

/** A channel's past broadcasts: the list's view model and what its rows need. */
@Stable
private class PastBroadcasts(
    val vm: VodListViewModel,
    val channelLogin: String,
    val session: MultiSession,
    val onPlayVod: (VodLaunch) -> Unit,
) {
    val state get() = vm.state

    // What the add and pop out buttons did, for a few seconds.
    var note by mutableStateOf<String?>(null)

    @Composable
    fun Row(v: VideoInfo, modifier: Modifier = Modifier) {
        val windowInfo = LocalWindowInfo.current
        VodRow(
            v,
            modifier = modifier,
            // Ctrl held opens the video in a new window instead of here.
            onClick = {
                if (ShortcutKey.isHeld(windowInfo.keyboardModifiers)) {
                    openInNewWindow(WindowDestination.Vod(v.id, channelLogin, v.title, v.thumbnailUrl))
                } else {
                    onPlayVod(VodLaunch(v.id, channelLogin, v.title, v.thumbnailUrl))
                }
            },
            channelLogin = channelLogin,
            onAddToMulti = {
                val outcome = session.addVod(v.toTileSource(channelLogin))
                note = outcome.note(popped = false)
                // A new tile is in the grid, which only shows on the multi-stream screen: go there.
                if (outcome == AddOutcome.Added) session.requestGrid()
            },
            onPopOut = { note = session.popOutVod(v.toTileSource(channelLogin)).note(popped = true) },
        )
    }
}

@Composable
private fun rememberPastBroadcasts(koin: Koin, userId: String, channelLogin: String, onPlayVod: (VodLaunch) -> Unit): PastBroadcasts {
    val vm = rememberDesktopViewModel(userId) { koin.get<VodListViewModel> { parametersOf(userId) } }
    val session = remember { koin.get<MultiSession>() }
    val latestPlay by rememberUpdatedState(onPlayVod)
    val list = remember(vm, channelLogin) { PastBroadcasts(vm, channelLogin, session) { latestPlay(it) } }
    LaunchedEffect(list.note) {
        if (list.note != null) {
            delay(3_000)
            list.note = null
        }
    }
    return list
}

/** The heading, filters and state line of the videos, then the first [inline] rows. */
@Composable
private fun PastBroadcastsHead(
    list: PastBroadcasts,
    state: VodListState,
    inline: List<VideoInfo>,
    sectionSwitch: @Composable () -> Unit,
) {
    val c = PureTvTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeadingRow(tr(Str.PastBroadcasts), sectionSwitch)
        AnimatedReveal(list.note) { Text(it, style = PureTvType.data, color = c.primary) }
        Spacer(Modifier.height(14.dp))
        ExpressiveChipRow(
            options = VOD_FILTERS,
            selected = state.filter,
            label = ::vodFilterLabel,
            onSelect = list.vm::setFilter,
        )
        Spacer(Modifier.height(16.dp))
        // The block eases to its new height as the first page lands or a filter empties it,
        // so the rows below (and the scroll position) never jump by a whole list at once.
        Column(modifier = Modifier.fillMaxWidth().animateContentSize(PureTvMotion.resize())) {
            when {
                state.error != null -> Text(tr(Str.VideosLoadFailed), style = PureTvType.data, color = c.outline, modifier = Modifier.fadeInOnEnter())
                state.videos.isEmpty() && !state.loading -> Text(tr(Str.NoSavedVideos), style = PureTvType.data, color = c.outline, modifier = Modifier.fadeInOnEnter())
                // First page (or a new filter) on its way: rows shaped like the real ones.
                state.videos.isEmpty() -> VodRowSkeletons()
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                inline.forEach { v ->
                    // Keyed, so only rows that are new (a fresh page, a new filter) fade in.
                    key(v.id) { list.Row(v, Modifier.fadeInOnEnter()) }
                }
            }
        }
    }
}

/** A VOD row: 150x84 thumbnail with its duration chip, title + mono meta, a tonal play button. */
@Composable
private fun VodRow(
    v: VideoInfo,
    onClick: () -> Unit,
    channelLogin: String,
    onAddToMulti: () -> Unit,
    onPopOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val inNewWindow = WindowDestination.Vod(v.id, channelLogin, v.title, v.thumbnailUrl)

    ExpressiveCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().contextMenu(
            actions = {
                listOf(
                    MenuAction(tr(Str.OpenInNewWindow)) { openInNewWindow(inNewWindow) },
                    MenuAction(tr(Str.AddToMulti), onAddToMulti),
                    MenuAction(tr(Str.PopOutOwnWindow), onPopOut),
                )
            },
            onMiddleClick = { openInNewWindow(inNewWindow) },
        ),
        contentPadding = 12.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(modifier = Modifier.size(width = 150.dp, height = 84.dp).clip(shapes.thumbShape)) {
                CoverImage(imageUrl = VodFormat.thumbnail(v.thumbnailUrl), seed = v.id, contentDescription = v.title, modifier = Modifier.fillMaxSize())
                Text(
                    formatTimecode(v.durationSeconds * 1000),
                    style = PureTvType.dataSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(shapes.pillShape)
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    v.title.ifBlank { tr(Str.Untitled) },
                    style = MaterialTheme.typography.titleMedium,
                    color = c.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    trn(Str.ViewsCount, v.viewCount, "count" to formatViewerCount(v.viewCount)) + "  ·  " + LocaleFormat.isoDate(v.createdAt),
                    style = PureTvType.data,
                    color = c.onSurfaceVariant,
                )
            }
            ExpressiveIconButton(
                icon = ExpressiveIcons.Add,
                contentDescription = tr(Str.AddNameToMulti, "name" to v.title),
                onClick = onAddToMulti,
                boxSize = 40.dp,
            )
            ExpressiveIconButton(
                icon = ExpressiveIcons.OpenInNew,
                contentDescription = tr(Str.PopOutName, "name" to v.title),
                onClick = onPopOut,
                boxSize = 40.dp,
            )
            ExpressiveIconButton(
                icon = ExpressiveIcons.Play,
                contentDescription = tr(Str.PlayName, "name" to v.title),
                onClick = onClick,
                style = ExpressiveButtonStyle.Tonal,
                boxSize = 48.dp,
            )
        }
    }
}

/** Three placeholders the shape of [VodRow] (12dp padding, 150x84 thumb, two lines), for the first page. */
@Composable
private fun VodRowSkeletons() {
    val shapes = PureTvTheme.shapes
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(3) {
            Row(
                modifier = Modifier.fillMaxWidth().clip(shapes.cardShape).background(PureTvTheme.colors.surfaceLow).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Skeleton(Modifier.size(width = 150.dp, height = 84.dp).clip(shapes.thumbShape))
                Column(Modifier.weight(1f)) {
                    Skeleton(Modifier.fillMaxWidth(0.7f).height(16.dp).clip(shapes.smShape))
                    Spacer(Modifier.height(8.dp))
                    Skeleton(Modifier.fillMaxWidth(0.4f).height(12.dp).clip(shapes.smShape))
                }
            }
        }
    }
}

/** How long the About placeholder waits for the channel before falling back to its no-bio text. */
private const val CHANNEL_PLACEHOLDER_MS = 4_000L

// Backed directly by VodListViewModel's real `filter: VideoType?` state (null = "All").
private val VOD_FILTERS: List<VideoType?> = listOf(null, VideoType.ARCHIVE, VideoType.HIGHLIGHT, VideoType.UPLOAD)

private fun vodFilterLabel(type: VideoType?): String = when (type) {
    null -> tr(Str.FilterAll)
    VideoType.ARCHIVE -> tr(Str.VodFilterBroadcasts)
    VideoType.HIGHLIGHT -> tr(Str.VodFilterHighlights)
    VideoType.UPLOAD -> tr(Str.VodFilterUploads)
    // VOD_FILTERS never offers this, but the ViewModel's filter type includes it.
    VideoType.UNKNOWN -> tr(Str.FilterAll)
}

/** The two lists under a channel's About panel. */
private enum class ChannelSection(private val labelKey: Str) {
    VIDEOS(Str.FilterVideos), CLIPS(Str.Clips);

    val label: String get() = tr(labelKey)
}

/** The section's heading with the Videos / Clips switch at its end. */
@Composable
private fun SectionHeadingRow(title: String, sectionSwitch: @Composable () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineMedium, color = PureTvTheme.colors.onSurface, modifier = Modifier.weight(1f))
        sectionSwitch()
    }
}

/** How many rows of clips sit beside the stats panel before the rest become lazy rows. */
private const val INLINE_CLIP_ROWS = 2

/** The narrowest a clip card gets before the grid drops a column. */
private val CLIP_CARD_MIN_WIDTH = 240.dp

/** Columns of clip cards for a column [width] wide: as many as fit at [CLIP_CARD_MIN_WIDTH], from two to five. */
internal fun clipColumnsFor(width: androidx.compose.ui.unit.Dp): Int =
    (((width + CLIP_GRID_GAP) / (CLIP_CARD_MIN_WIDTH + CLIP_GRID_GAP)).toInt()).coerceIn(2, 5)

private val CLIP_GRID_GAP = 16.dp

/** A channel's clips: the list's view model and what its cards need. */
@Stable
private class ChannelClips(val vm: ClipListViewModel, val onPlayClip: (ClipInfo) -> Unit)

@Composable
private fun rememberChannelClips(koin: Koin, userId: String, channelLogin: String, onPlayClip: (ClipInfo) -> Unit): ChannelClips {
    val vm = rememberDesktopViewModel("clips:$userId") { koin.get<ClipListViewModel> { parametersOf(userId, channelLogin) } }
    val latestPlay by rememberUpdatedState(onPlayClip)
    return remember(vm) { ChannelClips(vm) { latestPlay(it) } }
}

/** The clips' heading, period chips and state line, then the first [rows] of the grid. */
@Composable
private fun ClipsHead(
    clips: ChannelClips,
    state: ClipListState,
    rows: List<List<ClipInfo>>,
    columns: Int,
    sectionSwitch: @Composable () -> Unit,
) {
    val c = PureTvTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeadingRow(tr(Str.Clips), sectionSwitch)
        Spacer(Modifier.height(14.dp))
        ExpressiveChipRow(
            options = ClipPeriod.entries,
            selected = state.period,
            label = { it.label },
            onSelect = clips.vm.list::setPeriod,
        )
        Spacer(Modifier.height(16.dp))
        // Eases to its new height as a period's first page lands, as the videos do.
        Column(modifier = Modifier.fillMaxWidth().animateContentSize(PureTvMotion.resize())) {
            when {
                state.failed && state.clips.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(tr(Str.ClipsLoadFailed), style = PureTvType.data, color = c.outline, modifier = Modifier.fadeInOnEnter())
                    ExpressiveButton(text = tr(Str.TryAgain), onClick = clips.vm.list::retry, style = ExpressiveButtonStyle.Outlined, size = ExpressiveButtonSize.Small)
                }
                state.isEmpty -> Text(
                    tr(
                        when (state.period) {
                            ClipPeriod.ALL_TIME -> Str.NoClipsYet
                            ClipPeriod.LAST_30_DAYS -> Str.NoClipsLast30Days
                            ClipPeriod.LAST_7_DAYS -> Str.NoClipsLast7Days
                        },
                    ),
                    style = PureTvType.data,
                    color = c.outline,
                    modifier = Modifier.fadeInOnEnter(),
                )
                state.clips.isEmpty() -> ClipGridSkeletons(columns)
            }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                rows.forEach { row ->
                    key(row.first().slug) { ClipGridRow(clips, row, columns, Modifier.fadeInOnEnter()) }
                }
            }
        }
    }
}

/** One row of the grid; a short last row keeps the cards their full width. */
@Composable
private fun ClipGridRow(clips: ChannelClips, row: List<ClipInfo>, columns: Int, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CLIP_GRID_GAP)) {
        row.forEach { clip -> ClipCard(clip, onPlay = clips.onPlayClip, modifier = Modifier.weight(1f)) }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

/**
 * A clip card, built like the stream and video cards: 16:9 art in a tonal card with
 * the duration chip the video rows use, then the title, views and who clipped it.
 * Ctrl-click and middle-click open it in a new window, as videos do.
 */
@Composable
private fun ClipCard(clip: ClipInfo, onPlay: (ClipInfo) -> Unit, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val windowInfo = LocalWindowInfo.current
    val inNewWindow = WindowDestination.Clip(clip)
    ExpressiveCard(
        onClick = {
            if (ShortcutKey.isHeld(windowInfo.keyboardModifiers)) openInNewWindow(inNewWindow) else onPlay(clip)
        },
        modifier = modifier.contextMenu(
            actions = { listOf(MenuAction(tr(Str.OpenInNewWindow)) { openInNewWindow(inNewWindow) }) },
            onMiddleClick = { openInNewWindow(inNewWindow) },
        ),
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shapes.thumbShape)) {
                CoverImage(imageUrl = clip.thumbnailUrl, seed = clip.slug, contentDescription = clip.title, modifier = Modifier.fillMaxSize())
                Text(
                    formatClipDuration(clip.durationSeconds),
                    style = PureTvType.dataSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(shapes.pillShape)
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Column(Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 6.dp)) {
                Text(
                    clip.title.ifBlank { tr(Str.UntitledClip) },
                    style = MaterialTheme.typography.titleMedium,
                    color = c.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    listOfNotNull(
                        trn(Str.ViewsCount, clip.viewCount, "count" to formatViewerCount(clip.viewCount)),
                        clip.creatorName.takeIf { it.isNotBlank() }?.let { tr(Str.ClipBy, "name" to it) },
                    ).joinToString("  ·  "),
                    style = PureTvType.data,
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (clip.gameName.isNotBlank()) {
                    Text(clip.gameName, style = MaterialTheme.typography.bodyMedium, color = c.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** A row of placeholders the shape of [ClipCard], while a period's first page loads. */
@Composable
private fun ClipGridSkeletons(columns: Int) {
    val shapes = PureTvTheme.shapes
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CLIP_GRID_GAP)) {
        repeat(columns) {
            Column(Modifier.weight(1f).clip(shapes.cardShape).background(PureTvTheme.colors.surfaceLow).padding(10.dp)) {
                Skeleton(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shapes.thumbShape))
                Spacer(Modifier.height(12.dp))
                Skeleton(Modifier.fillMaxWidth(0.8f).height(16.dp).clip(shapes.smShape))
                Spacer(Modifier.height(8.dp))
                Skeleton(Modifier.fillMaxWidth(0.5f).height(12.dp).clip(shapes.smShape))
            }
        }
    }
}
