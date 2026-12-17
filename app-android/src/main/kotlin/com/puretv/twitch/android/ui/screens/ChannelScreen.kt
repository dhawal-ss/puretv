package com.puretv.twitch.android.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.puretv.twitch.android.ui.ChannelUiState
import com.puretv.twitch.android.ui.ChannelViewModel
import com.puretv.twitch.android.ui.ClipListViewModel
import com.puretv.twitch.android.ui.VodLaunch
import com.puretv.twitch.android.ui.components.AlertBell
import com.puretv.twitch.android.ui.components.ErrorState
import com.puretv.twitch.android.ui.components.ExpressiveButton
import com.puretv.twitch.android.ui.components.ExpressiveButtonSize
import com.puretv.twitch.android.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.android.ui.components.ExpressiveCard
import com.puretv.twitch.android.ui.components.ExpressiveFilterChip
import com.puretv.twitch.android.ui.components.ExpressiveIconButton
import com.puretv.twitch.android.ui.components.ExpressiveIcons
import com.puretv.twitch.android.ui.components.ExpressivePanel
import com.puretv.twitch.android.ui.components.FollowButton
import com.puretv.twitch.android.ui.components.FollowControl
import com.puretv.twitch.android.ui.components.FollowSnackbarHost
import com.puretv.twitch.android.ui.components.FullScreenLoading
import com.puretv.twitch.android.ui.components.LivePill
import com.puretv.twitch.android.ui.components.SegmentedToggle
import com.puretv.twitch.android.ui.components.formatViewerCount
import com.puretv.twitch.android.ui.components.rememberAlertBell
import com.puretv.twitch.android.ui.components.rememberFollowControl
import com.puretv.twitch.android.ui.theme.PureTvMotion
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.clips.ClipListController
import com.puretv.twitch.core.clips.ClipListState
import com.puretv.twitch.core.i18n.LocaleFormat
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.model.ClipPeriod
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.model.VideoType
import com.puretv.twitch.core.model.formatClipDuration
import com.puretv.twitch.core.vod.VodFormat
import java.time.Instant
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * SECTION 06.4 — channel profile: a banner that fades into the surface, an
 * avatar straddling its lower edge, identity + live status, the watch CTA, and
 * an About panel, then the channel's past videos.
 *
 * "Follow" saves a PureTV follow on this device at once; a channel followed on
 * Twitch shows as such, and only twitch.tv can unfollow it (see
 * [rememberFollowControl]). On the viewer's own channel there is no follow button.
 */
@Composable
fun ChannelScreen(
    channelLogin: String,
    onWatch: () -> Unit,
    onOpenVod: (VodLaunch) -> Unit,
    onBack: () -> Unit,
    onOpenClip: (ClipInfo) -> Unit = {},
) {
    val viewModel: ChannelViewModel = koinViewModel(parameters = { parametersOf(channelLogin) })
    val state by viewModel.state.collectAsState()
    val c = PureTvTheme.colors
    val snackbar = remember { SnackbarHostState() }

    // Videos or clips under the About panel. Clips load the first time their tab is
    // shown, so a page opened only to press Watch asks Twitch for none.
    var section by rememberSaveable(channelLogin) { mutableStateOf(ChannelSection.VIDEOS) }
    val channelId = state.channel?.id?.takeIf { it.isNotBlank() }
    val clips: ClipListViewModel? = channelId?.let { id ->
        koinViewModel(key = "clips:$id", parameters = { parametersOf(id, channelLogin) })
    }
    val clipState = clips?.state?.collectAsState()?.value
    LaunchedEffect(section, clips) { if (section == ChannelSection.CLIPS) clips?.start() }
    val now = remember { System.currentTimeMillis() }

    // No tab bar under this route, so the screen owns the navigation-bar inset
    // itself. Bottom only: the banner above stays flush against the top edge.
    Box(modifier = Modifier.fillMaxSize().background(c.surface).navigationBarsPadding()) {
        // Loading, error and the channel itself cross-fade, as on Home, so the
        // page dissolves in rather than cutting from a spinner.
        val phase = when {
            state.isLoading -> ChannelPhase.Loading
            state.channel == null -> ChannelPhase.Error
            else -> ChannelPhase.Content
        }
        AnimatedContent(
            targetState = phase,
            transitionSpec = { PureTvMotion.SwapEnter togetherWith PureTvMotion.SwapExit },
            label = "channel-phase",
            modifier = Modifier.fillMaxSize(),
        ) { shown ->
            Column(modifier = Modifier.fillMaxSize()) {
                when (shown) {
                    ChannelPhase.Loading -> {
                        BackHeader(onBack)
                        FullScreenLoading()
                    }
                    ChannelPhase.Error -> {
                        BackHeader(onBack)
                        ErrorState(message = state.error ?: tr(Str.ChannelNotFound), onRetry = viewModel::retry)
                    }
                    ChannelPhase.Content -> ChannelBody(
                        state = state,
                        channelLogin = channelLogin,
                        snackbar = snackbar,
                        onWatch = onWatch,
                        onBack = onBack,
                        sections = {
                            sectionSwitch(section) { section = it }
                            when (section) {
                                ChannelSection.VIDEOS -> videosSection(
                                    state = state,
                                    now = now,
                                    onFilter = viewModel::setVideoFilter,
                                    onLoadMore = viewModel::loadMoreVideos,
                                    onRetry = viewModel::retryVideos,
                                    onOpen = onOpenVod,
                                )
                                ChannelSection.CLIPS -> if (clips != null && clipState != null) {
                                    clipsSection(state = clipState, list = clips.list, onOpen = onOpenClip)
                                }
                            }
                        },
                    )
                }
            }
        }
        FollowSnackbarHost(snackbar, modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

private enum class ChannelPhase { Loading, Error, Content }

/** Back affordance for the loading/error states, which have no banner to sit the button on. */
@Composable
private fun BackHeader(onBack: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp)) {
        ExpressiveIconButton(
            icon = ExpressiveIcons.Back,
            contentDescription = tr(Str.Back),
            onClick = onBack,
            style = ExpressiveButtonStyle.Tonal,
        )
    }
}

@Composable
private fun ChannelBody(
    state: ChannelUiState,
    channelLogin: String,
    snackbar: SnackbarHostState,
    onWatch: () -> Unit,
    onBack: () -> Unit,
    sections: LazyListScope.() -> Unit,
) {
    val c = PureTvTheme.colors
    val channel = state.channel
    val displayName = channel?.displayName ?: channelLogin
    val bell = rememberAlertBell(channelLogin, displayName)
    val follow = rememberFollowControl(
        broadcasterId = channel?.id.orEmpty(),
        login = channel?.login ?: channelLogin,
        displayName = displayName,
        avatarUrl = channel?.profileImageUrl.orEmpty(),
        checkOnShow = true,
        snackbar = snackbar,
    )
    // Prefer the channel's offline banner; fall back to the profile portrait so
    // the header is never a flat placeholder square.
    val bannerUrl = channel?.offlineImageUrl?.takeIf { it.isNotBlank() }
        ?: channel?.profileImageUrl?.takeIf { it.isNotBlank() }

    // One lazy list for the whole page, so a long run of videos or clips composes
    // only the cards on screen rather than every page loaded so far.
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "banner") {
            // heightIn(min = ...) rather than a fixed height: the aspect ratio drives
            // the real height, the floor only guards a pathologically narrow window.
            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp)) {
                if (!bannerUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = bannerUrl,
                        contentDescription = displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    )
                } else {
                    Box(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(c.surfaceHigh))
                }
                Box(
                    modifier = Modifier.matchParentSize().background(
                        Brush.verticalGradient(0f to c.surface.copy(alpha = 0f), 0.6f to c.surface.copy(alpha = 0.5f), 1f to c.surface),
                    ),
                )
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Back,
                    contentDescription = tr(Str.Back),
                    onClick = onBack,
                    style = ExpressiveButtonStyle.Tonal,
                    // The banner runs edge to edge under the status bar; the button must not.
                    modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(16.dp),
                )
            }
        }

        item(key = "identity") {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                IdentityBlock(displayName = displayName, state = state, follow = follow, bell = bell, onWatch = onWatch)
                Spacer(Modifier.height(24.dp))
                AboutPanel(channel?.description)
                Spacer(Modifier.height(24.dp))
            }
        }
        sections()
        item(key = "end") { Spacer(Modifier.height(32.dp)) }
    }
}

/**
 * The 96dp hero avatar and the name / live status / watch CTA that follow it,
 * shifted up as one block so the avatar straddles the banner's bottom edge.
 */
@Composable
private fun IdentityBlock(
    displayName: String,
    state: ChannelUiState,
    follow: FollowControl?,
    bell: AlertBell,
    onWatch: () -> Unit,
) {
    val c = PureTvTheme.colors
    val channel = state.channel
    val liveStream = state.liveStream

    Column(modifier = Modifier.offset(y = (-40).dp)) {
        HeroAvatar(displayName = displayName, imageUrl = channel?.profileImageUrl)
        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                displayName,
                style = MaterialTheme.typography.displaySmall,
                color = c.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (state.isLive) {
                Spacer(Modifier.width(10.dp))
                LivePill(trailing = liveStream?.viewerCount?.let { trn(Str.ViewerCount, it.toLong(), "count" to formatViewerCount(it.toLong())) })
            }
        }

        if (state.isLive && !liveStream?.title.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                liveStream?.title.orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                color = c.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Metadata line: mono, real ChannelInfo/StreamInfo fields only, joined by " · ".
        val meta = buildList {
            if (state.isLive) liveStream?.gameName?.takeIf { it.isNotBlank() }?.let { add(it) }
            channel?.broadcasterType?.takeIf { it.isNotBlank() }?.let { add(LocaleFormat.broadcasterType(it)) }
            channel?.viewCount?.takeIf { it > 0 }?.let { add(trn(Str.ViewsCount, it.toLong(), "count" to formatViewerCount(it.toLong()))) }
        }
        if (meta.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(meta.joinToString("  ·  "), style = PureTvType.data, color = c.onSurfaceVariant)
        } else if (!state.isLive) {
            Spacer(Modifier.height(6.dp))
            Text(tr(Str.Offline), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }

        Spacer(Modifier.height(16.dp))
        ExpressiveButton(
            text = tr(if (state.isLive) Str.WatchNow else Str.ChannelIsOfflineButton),
            onClick = onWatch,
            style = ExpressiveButtonStyle.Filled,
            size = ExpressiveButtonSize.Large,
            icon = ExpressiveIcons.Play,
            enabled = state.isLive,
            modifier = Modifier.fillMaxWidth(),
        )
        if (follow != null) {
            Spacer(Modifier.height(10.dp))
            FollowButton(follow, modifier = Modifier.fillMaxWidth())
        }
        // Alerts are per channel and do not need a follow (see LiveFollowsMonitor),
        // so the bell stays available whether or not the viewer follows.
        Spacer(Modifier.height(10.dp))
        ExpressiveButton(
            text = tr(if (bell.on) Str.SetAlertsOn else Str.NotifyMeWhenLive),
            onClick = bell.toggle,
            style = if (bell.on) ExpressiveButtonStyle.Tonal else ExpressiveButtonStyle.Outlined,
            size = ExpressiveButtonSize.Large,
            icon = if (bell.on) ExpressiveIcons.NotifyOn else ExpressiveIcons.Notify,
            modifier = Modifier.fillMaxWidth(),
        )
        bell.message?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = c.primary)
        }
    }
}

/** Static (non-interactive) avatar: there is nothing to press on a phone's channel header. */
@Composable
private fun HeroAvatar(displayName: String, imageUrl: String?) {
    val c = PureTvTheme.colors

    Box(
        modifier = Modifier
            .size(96.dp)
            .clip(CircleShape)
            .background(c.surface)
            .padding(4.dp)
            .clip(CircleShape)
            .background(c.surfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        } else {
            Text(
                displayName.take(1).uppercase(),
                style = MaterialTheme.typography.displaySmall,
                color = c.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun AboutPanel(description: String?) {
    val c = PureTvTheme.colors
    ExpressivePanel(modifier = Modifier.fillMaxWidth()) {
        Column {
            Text(tr(Str.About), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(10.dp))
            val text = description?.takeIf { it.isNotBlank() }
            Text(
                text ?: tr(Str.NoBio),
                style = MaterialTheme.typography.bodyLarge,
                color = if (text != null) c.onSurfaceVariant else c.outline,
            )
        }
    }
}

/** The filter chips, in the order Twitch's own channel page uses. Null is "All". */
private val VIDEO_FILTERS: List<VideoType?> = listOf(null, VideoType.ARCHIVE, VideoType.HIGHLIGHT, VideoType.UPLOAD)

private fun filterLabel(type: VideoType?): String = when (type) {
    null -> tr(Str.FilterAll)
    VideoType.ARCHIVE -> tr(Str.PastBroadcasts)
    VideoType.HIGHLIGHT -> tr(Str.VodFilterHighlights)
    VideoType.UPLOAD -> tr(Str.VodFilterUploads)
    VideoType.UNKNOWN -> tr(Str.Other)
}

/** The two lists under a channel's About panel. */
private enum class ChannelSection(private val labelKey: Str) {
    VIDEOS(Str.FilterVideos), CLIPS(Str.Clips);

    val label: String get() = tr(labelKey)
}

/** The side gutter every section item keeps, matching the identity block above. */
private val SectionPadding = Modifier.padding(horizontal = 20.dp)

/** The Videos / Clips switch at the head of the lists. */
private fun LazyListScope.sectionSwitch(section: ChannelSection, onSelect: (ChannelSection) -> Unit) {
    item(key = "section-switch") {
        SegmentedToggle(
            options = ChannelSection.entries,
            selected = section,
            label = { it.label },
            onSelect = onSelect,
            height = 44.dp,
            modifier = SectionPadding,
        )
    }
}

/**
 * Past broadcasts, highlights and uploads (Helix /videos), a page at a time, as
 * rows of the page's lazy list.
 */
private fun LazyListScope.videosSection(
    state: ChannelUiState,
    now: Long,
    onFilter: (VideoType?) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (VodLaunch) -> Unit,
) {
    item(key = "video-filters") {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VIDEO_FILTERS.forEach { type ->
                ExpressiveFilterChip(
                    label = filterLabel(type),
                    selected = state.videoFilter == type,
                    onClick = { onFilter(type) },
                )
            }
        }
    }
    items(state.videos, key = { "video:${it.id}" }) { video ->
        Box(SectionPadding.padding(bottom = 12.dp)) {
            VideoCard(
                video = video,
                now = now,
                onClick = {
                    onOpen(
                        VodLaunch(
                            vodId = video.id,
                            channelLogin = video.userLogin,
                            title = video.title,
                            thumbnailUrl = VodFormat.thumbnail(video.thumbnailUrl),
                        ),
                    )
                },
            )
        }
    }
    item(key = "video-footer") {
        val c = PureTvTheme.colors
        Column(SectionPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                state.videosLoading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = c.primary)
                }
                state.videosError != null -> {
                    Text(state.videosError, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    ExpressiveButton(text = tr(Str.TryAgain), onClick = onRetry, style = ExpressiveButtonStyle.Tonal)
                }
                state.videos.isEmpty() -> Text(
                    tr(
                        when (state.videoFilter) {
                            null, VideoType.UNKNOWN -> Str.NoVideosYet
                            VideoType.ARCHIVE -> Str.NoPastBroadcastsYet
                            VideoType.HIGHLIGHT -> Str.NoHighlightsYet
                            VideoType.UPLOAD -> Str.NoUploadsYet
                        },
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.outline,
                )
                state.videoCursor != null -> ExpressiveButton(
                    text = tr(Str.LoadMore),
                    onClick = onLoadMore,
                    style = ExpressiveButtonStyle.Tonal,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Two clip cards to a row: a phone held upright fits two 16:9 thumbnails that still read. */
private const val CLIP_COLUMNS = 2

/**
 * A channel's most viewed clips in the picked period, as a two-wide grid built from
 * rows of the page's lazy list (a lazy grid cannot nest in it).
 */
private fun LazyListScope.clipsSection(state: ClipListState, list: ClipListController, onOpen: (ClipInfo) -> Unit) {
    item(key = "clip-periods") {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ClipPeriod.entries.forEach { period ->
                ExpressiveFilterChip(label = period.label, selected = state.period == period, onClick = { list.setPeriod(period) })
            }
        }
    }
    // Keyed by each row's first clip: the list never repeats a clip, so no two rows share one.
    items(state.clips.chunked(CLIP_COLUMNS), key = { row -> "cliprow:${row.first().slug}" }) { row ->
        Row(SectionPadding.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { clip -> ClipCard(clip, onClick = { onOpen(clip) }, modifier = Modifier.weight(1f)) }
            repeat(CLIP_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    item(key = "clip-footer") {
        val c = PureTvTheme.colors
        Column(SectionPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                state.loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = c.primary)
                }
                state.failed -> {
                    Text(
                        tr(if (state.clips.isEmpty()) Str.ClipsLoadFailed else Str.ClipsMoreLoadFailed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                    ExpressiveButton(text = tr(Str.TryAgain), onClick = list::retry, style = ExpressiveButtonStyle.Tonal)
                }
                state.isEmpty -> Text(
                    tr(
                        when (state.period) {
                            ClipPeriod.ALL_TIME -> Str.NoClipsYet
                            ClipPeriod.LAST_30_DAYS -> Str.NoClipsLast30Days
                            ClipPeriod.LAST_7_DAYS -> Str.NoClipsLast7Days
                        },
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.outline,
                )
                state.cursor != null -> ExpressiveButton(
                    text = tr(Str.LoadMore),
                    onClick = list::loadMore,
                    style = ExpressiveButtonStyle.Tonal,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** One clip, built like [VideoCard]: thumbnail with its length, then the title, views and clipper. */
@Composable
private fun ClipCard(clip: ClipInfo, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    ExpressiveCard(onClick = onClick, modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shapes.thumbShape).background(c.surfaceHigh)) {
                AsyncImage(
                    model = clip.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Text(
                    formatClipDuration(clip.durationSeconds),
                    style = PureTvType.dataSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Text(
                clip.title.ifBlank { tr(Str.UntitledClip) },
                style = MaterialTheme.typography.titleSmall,
                color = c.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                trn(Str.ViewsCount, clip.viewCount.toLong(), "count" to formatViewerCount(clip.viewCount.toLong())),
                style = PureTvType.data,
                color = c.onSurfaceVariant,
                maxLines = 1,
            )
            if (clip.creatorName.isNotBlank()) {
                Text(tr(Str.ClipBy, "name" to clip.creatorName), style = PureTvType.data, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** One video: thumbnail with its length, then the title and when it aired. */
@Composable
private fun VideoCard(video: VideoInfo, now: Long, onClick: () -> Unit) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    ExpressiveCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.width(148.dp).aspectRatio(16f / 9f).clip(shapes.thumbShape).background(c.surfaceHigh)) {
                AsyncImage(
                    model = VodFormat.thumbnail(video.thumbnailUrl),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Text(
                    VodFormat.timecode(video.durationSeconds * 1000),
                    style = PureTvType.dataSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    video.title.ifBlank { tr(Str.Untitled) },
                    style = MaterialTheme.typography.titleSmall,
                    color = c.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val aired = runCatching { Instant.parse(video.createdAt).toEpochMilli() }.getOrNull()
                val meta = listOfNotNull(
                    aired?.let { VodFormat.age(it, now) },
                    trn(Str.ViewsCount, video.viewCount.toLong(), "count" to formatViewerCount(video.viewCount.toLong())),
                )
                Text(meta.joinToString("  ·  "), style = PureTvType.data, color = c.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}
