package com.puretv.twitch.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.puretv.twitch.android.ui.VodLaunch
import com.puretv.twitch.android.ui.components.ExpressiveCard
import com.puretv.twitch.android.ui.components.ExpressiveFilterChip
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.model.VideoType
import com.puretv.twitch.core.vod.VodFormat
import java.time.Instant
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.puretv.twitch.android.ui.ChannelUiState
import com.puretv.twitch.android.ui.ChannelViewModel
import com.puretv.twitch.android.ui.components.AlertBell
import com.puretv.twitch.android.ui.components.ErrorState
import com.puretv.twitch.android.ui.components.ExpressiveButton
import com.puretv.twitch.android.ui.components.ExpressiveButtonSize
import com.puretv.twitch.android.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.android.ui.components.ExpressiveIconButton
import com.puretv.twitch.android.ui.components.ExpressiveIcons
import com.puretv.twitch.android.ui.components.ExpressivePanel
import com.puretv.twitch.android.ui.components.FollowButton
import com.puretv.twitch.android.ui.components.FollowSnackbarHost
import androidx.compose.material3.SnackbarHostState
import com.puretv.twitch.android.ui.components.FollowControl
import com.puretv.twitch.android.ui.components.FullScreenLoading
import com.puretv.twitch.android.ui.components.LivePill
import com.puretv.twitch.android.ui.components.formatViewerCount
import com.puretv.twitch.android.ui.components.rememberAlertBell
import com.puretv.twitch.android.ui.components.rememberFollowControl
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import com.puretv.twitch.android.ui.theme.PureTvMotion
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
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
fun ChannelScreen(channelLogin: String, onWatch: () -> Unit, onOpenVod: (VodLaunch) -> Unit, onBack: () -> Unit) {
    val viewModel: ChannelViewModel = koinViewModel(parameters = { parametersOf(channelLogin) })
    val state by viewModel.state.collectAsState()
    val c = PureTvTheme.colors
    val snackbar = remember { SnackbarHostState() }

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
                        ErrorState(message = state.error ?: "Channel not found.", onRetry = viewModel::retry)
                    }
                    ChannelPhase.Content -> ChannelBody(
                        state = state,
                        channelLogin = channelLogin,
                        snackbar = snackbar,
                        onWatch = onWatch,
                        onBack = onBack,
                        videos = {
                            VideosSection(
                                state = state,
                                onFilter = viewModel::setVideoFilter,
                                onLoadMore = viewModel::loadMoreVideos,
                                onRetry = viewModel::retryVideos,
                                onOpen = onOpenVod,
                            )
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
            contentDescription = "Back",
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
    videos: @Composable () -> Unit,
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

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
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
                contentDescription = "Back",
                onClick = onBack,
                style = ExpressiveButtonStyle.Tonal,
                // The banner runs edge to edge under the status bar; the button must not.
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(16.dp),
            )
        }

        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            IdentityBlock(displayName = displayName, state = state, follow = follow, bell = bell, onWatch = onWatch)
            Spacer(Modifier.height(24.dp))
            AboutPanel(channel?.description)
            Spacer(Modifier.height(24.dp))
            videos()
            Spacer(Modifier.height(32.dp))
        }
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
                LivePill(trailing = liveStream?.viewerCount?.let { "${formatViewerCount(it.toLong())} viewers" })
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
            channel?.broadcasterType?.takeIf { it.isNotBlank() }?.let { add(it.replaceFirstChar(Char::uppercase)) }
            channel?.viewCount?.takeIf { it > 0 }?.let { add("${formatViewerCount(it.toLong())} views") }
        }
        if (meta.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(meta.joinToString("  ·  "), style = PureTvType.data, color = c.onSurfaceVariant)
        } else if (!state.isLive) {
            Spacer(Modifier.height(6.dp))
            Text("Offline", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }

        Spacer(Modifier.height(16.dp))
        ExpressiveButton(
            text = if (state.isLive) "Watch now" else "Channel is offline",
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
            text = if (bell.on) "Alerts on" else "Notify me when live",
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
            Text("About", style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(10.dp))
            val text = description?.takeIf { it.isNotBlank() }
            Text(
                text ?: "This channel hasn't written a bio yet.",
                style = MaterialTheme.typography.bodyLarge,
                color = if (text != null) c.onSurfaceVariant else c.outline,
            )
        }
    }
}

/** The filter chips, in the order Twitch's own channel page uses. Null is "All". */
private val VIDEO_FILTERS: List<VideoType?> = listOf(null, VideoType.ARCHIVE, VideoType.HIGHLIGHT, VideoType.UPLOAD)

private fun filterLabel(type: VideoType?): String = when (type) {
    null -> "All"
    VideoType.ARCHIVE -> "Past broadcasts"
    VideoType.HIGHLIGHT -> "Highlights"
    VideoType.UPLOAD -> "Uploads"
    VideoType.UNKNOWN -> "Other"
}

/**
 * Past broadcasts, highlights and uploads (Helix /videos), a page at a time.
 * A plain column rather than a lazy list: it sits inside the page's own scroll,
 * and a page is only twenty cards.
 */
@Composable
private fun VideosSection(
    state: ChannelUiState,
    onFilter: (VideoType?) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (VodLaunch) -> Unit,
) {
    val c = PureTvTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Videos", style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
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

        val now = remember { System.currentTimeMillis() }
        state.videos.forEach { video ->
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

        when {
            state.videosLoading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = c.primary)
            }
            state.videosError != null -> {
                Text(state.videosError, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                ExpressiveButton(text = "Try again", onClick = onRetry, style = ExpressiveButtonStyle.Tonal)
            }
            state.videos.isEmpty() -> Text(
                if (state.videoFilter == null) "No videos yet." else "No ${filterLabel(state.videoFilter).lowercase()} yet.",
                style = MaterialTheme.typography.bodyLarge,
                color = c.outline,
            )
            state.videoCursor != null -> ExpressiveButton(
                text = "Load more",
                onClick = onLoadMore,
                style = ExpressiveButtonStyle.Tonal,
                modifier = Modifier.fillMaxWidth(),
            )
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
                    video.title.ifBlank { "Untitled" },
                    style = MaterialTheme.typography.titleSmall,
                    color = c.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val aired = runCatching { Instant.parse(video.createdAt).toEpochMilli() }.getOrNull()
                val meta = listOfNotNull(
                    aired?.let { VodFormat.age(it, now) },
                    "${formatViewerCount(video.viewCount.toLong())} views",
                )
                Text(meta.joinToString("  ·  "), style = PureTvType.data, color = c.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}
