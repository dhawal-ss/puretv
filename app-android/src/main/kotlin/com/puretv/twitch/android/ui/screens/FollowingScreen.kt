package com.puretv.twitch.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.AsyncImage
import com.puretv.twitch.android.ui.FollowingViewModel
import com.puretv.twitch.android.ui.components.ExpressiveButton
import com.puretv.twitch.android.ui.components.ExpressiveButtonSize
import com.puretv.twitch.android.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.android.ui.components.ExpressiveCard
import com.puretv.twitch.android.ui.components.ExpressiveIcons
import com.puretv.twitch.android.ui.components.ExpressivePanel
import com.puretv.twitch.android.ui.components.DropsPill
import com.puretv.twitch.android.ui.components.LivePill
import com.puretv.twitch.android.ui.components.LiveUptimeText
import com.puretv.twitch.android.ui.components.PageTitle
import com.puretv.twitch.android.ui.components.SegmentedToggle
import com.puretv.twitch.android.ui.components.StreamCardSkeleton
import com.puretv.twitch.android.ui.components.expressiveClickable
import com.puretv.twitch.android.ui.components.formatViewerCount
import com.puretv.twitch.android.ui.components.rememberLiveUptime
import com.puretv.twitch.android.ui.components.rememberNotificationPermissionRequest
import com.puretv.twitch.android.ui.components.streamThumbUrl
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.android.ui.theme.itemMotion
import com.puretv.twitch.core.follows.FOLLOWING_REFRESH_INTERVAL_MS
import com.puretv.twitch.core.follows.FollowRow
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel

/**
 * Following, mirroring the desktop screen's shape on a phone: a kicker,
 * [PageTitle], a short intro, a "Live · N" heading with a [SegmentedToggle]
 * that switches the live section between a two-column card grid and
 * full-width rows, then an "Offline · N" heading over a single flat
 * container. Built entirely on [FollowingViewModel], which now drives
 * `FollowedChannelsSource` directly, so both sections agree with the data
 * desktop's followed rail shows.
 *
 * Long-pressing any follow turns that channel's go-live alerts on or off;
 * a channel with alerts on says so under its name.
 */
private enum class FollowingLayout(private val labelKey: Str) {
    GRID(Str.LayoutGrid), LIST(Str.LayoutList);

    val label: String get() = tr(labelKey)
}

@Composable
fun FollowingScreen(
    onOpenStream: (String) -> Unit,
    onOpenChannel: (String) -> Unit,
    onOpenLogin: () -> Unit,
    viewModel: FollowingViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val alertSet by viewModel.alertLogins.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, viewModel) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.refreshIfIdle()
                delay(FOLLOWING_REFRESH_INTERVAL_MS)
            }
        }
    }
    // Turning a bell on needs the notification permission on Android 13+, same as the
    // channel and stream bells; turning one off never asks.
    val askPermission = rememberNotificationPermissionRequest()
    val toggleAlerts: (String) -> Unit = { login ->
        if (login.lowercase() !in alertSet) askPermission()
        viewModel.toggleAlerts(login)
    }
    val c = PureTvTheme.colors
    var layout by remember { mutableStateOf(FollowingLayout.GRID) }
    val noData = state.live.isEmpty() && state.offline.isEmpty()

    // Top inset only: this screen has no app bar, so it owns the status bar itself,
    // while the tab bar below owns the navigation bar. The M3 default (systemBars)
    // would pad the bottom a second time on top of the tab bar.
    Scaffold(
        containerColor = c.surfaceLowest,
        contentWindowInsets = WindowInsets.statusBars,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
        ) {
            item(key = "header") { FollowingHeader() }

            when {
                !state.isLoggedIn -> item(key = "signed-out") {
                    Column(Modifier.then(itemMotion())) {
                        Spacer(Modifier.height(24.dp))
                        SignedOutPanel(onSignIn = onOpenLogin)
                    }
                }

                // isLoading is only ever true while there's no data yet, so this
                // never flashes on a background refresh.
                state.isLoading && noData -> item(key = "loading") {
                    Column(Modifier.then(itemMotion())) {
                        Spacer(Modifier.height(24.dp))
                        LoadingList()
                    }
                }

                state.errored && noData -> item(key = "error") {
                    Column(Modifier.then(itemMotion())) {
                        Spacer(Modifier.height(24.dp))
                        MessagePanel(
                            title = tr(Str.FollowingLoadFailed),
                            message = state.errorReason ?: tr(Str.LastRequestFailed),
                            actionLabel = tr(Str.TryAgain),
                            onAction = { viewModel.refresh() },
                        )
                    }
                }

                noData -> item(key = "empty") {
                    Column(Modifier.then(itemMotion())) {
                        Spacer(Modifier.height(24.dp))
                        MessagePanel(
                            title = tr(Str.NoFollowsYet),
                            message = tr(Str.NoFollowsYetHintPhone),
                        )
                    }
                }

                // One lazy item per row (a pair of cards in the grid), not one item
                // holding every follow: someone following hundreds of channels had
                // all of them, and their avatar requests, composed on the first frame.
                else -> {
                    item(key = "live-header", contentType = "heading") {
                        Column(Modifier.then(itemMotion())) {
                            Spacer(Modifier.height(24.dp))
                            LiveSectionHeader(count = state.live.size, layout = layout, onLayoutChange = { layout = it })
                            Spacer(Modifier.height(14.dp))
                            if (state.live.isEmpty()) {
                                Text(
                                    tr(Str.NoFollowsLiveNow),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = c.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (layout == FollowingLayout.GRID) {
                        val pairs = state.live.chunked(2)
                        itemsIndexed(pairs, key = { _, pair -> "live-pair:" + pair.first().login }, contentType = { _, _ -> "live-pair" }) { i, pair ->
                            Box(Modifier.then(itemMotion()).padding(top = if (i > 0) 14.dp else 0.dp)) {
                                LiveGridRow(pair, onOpenStream, alertSet, toggleAlerts)
                            }
                        }
                    } else {
                        itemsIndexed(state.live, key = { _, row -> "live:" + row.login }, contentType = { _, _ -> "live-row" }) { i, row ->
                            Box(Modifier.then(itemMotion()).padding(top = if (i > 0) 4.dp else 0.dp)) {
                                LiveListRow(
                                    row,
                                    onClick = { onOpenStream(row.login) },
                                    alerts = row.login.lowercase() in alertSet,
                                    onToggleAlerts = { toggleAlerts(row.login) },
                                )
                            }
                        }
                    }

                    if (state.offline.isNotEmpty()) {
                        item(key = "offline-header", contentType = "heading") {
                            Column(Modifier.then(itemMotion())) {
                                Spacer(Modifier.height(28.dp))
                                Text(tr(Str.Offline) + " · " + state.offline.size, style = MaterialTheme.typography.headlineMedium, color = c.onSurface)
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                        val last = state.offline.lastIndex
                        itemsIndexed(state.offline, key = { _, row -> "off:" + row.login }, contentType = { _, _ -> "offline-row" }) { i, row ->
                            // The rows still read as one rounded panel: the first and last
                            // carry its corners.
                            OfflineListRow(
                                row,
                                shape = offlineRowShape(PureTvTheme.shapes.cardShape, first = i == 0, last = i == last),
                                onOpenChannel = onOpenChannel,
                                alerts = row.login.lowercase() in alertSet,
                                onToggleAlerts = toggleAlerts,
                                modifier = Modifier.then(itemMotion()),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FollowingHeader() {
    val c = PureTvTheme.colors
    Column {
        Text(tr(Str.YourFollows).uppercase(), style = PureTvType.kicker, color = c.primary)
        Spacer(Modifier.height(8.dp))
        PageTitle(tr(Str.NavFollowing))
        Spacer(Modifier.height(8.dp))
        Text(
            tr(Str.FollowingIntroPhone),
            style = MaterialTheme.typography.bodyLarge,
            color = c.onSurfaceVariant,
        )
    }
}

@Composable
private fun SignedOutPanel(onSignIn: () -> Unit) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(tr(Str.SignInToSeeLive), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(8.dp))
            Text(
                tr(Str.FollowingSignInHintPhone),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            ExpressiveButton(
                text = tr(Str.ConnectWithTwitch),
                onClick = onSignIn,
                style = ExpressiveButtonStyle.Filled,
                size = ExpressiveButtonSize.Medium,
                icon = ExpressiveIcons.SignIn,
            )
        }
    }
}

@Composable
private fun MessagePanel(
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val c = PureTvTheme.colors
    ExpressivePanel {
        Column {
            Text(title, style = MaterialTheme.typography.titleLarge, color = c.onSurface)
            Spacer(Modifier.height(8.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(20.dp))
                ExpressiveButton(text = actionLabel, onClick = onAction, style = ExpressiveButtonStyle.Tonal, size = ExpressiveButtonSize.Small)
            }
        }
    }
}

/** Card-shaped shimmer placeholders, content-sized so they are safe inside a lazy item. */
@Composable
private fun LoadingList() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(4) { StreamCardSkeleton(modifier = Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun LiveSectionHeader(count: Int, layout: FollowingLayout, onLayoutChange: (FollowingLayout) -> Unit) {
    val c = PureTvTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(tr(Str.FilterLive) + " · " + count, style = MaterialTheme.typography.headlineMedium, color = c.onSurface)
        Spacer(Modifier.weight(1f))
        SegmentedToggle(
            options = FollowingLayout.entries,
            selected = layout,
            label = { it.label },
            onSelect = onLayoutChange,
        )
    }
}

/** One row of up to two grid cards; a lone trailing card pads out with a weighted spacer so it keeps a stable width. */
@Composable
private fun LiveGridRow(
    rowItems: List<FollowRow>,
    onOpenChannel: (String) -> Unit,
    alertLogins: Set<String>,
    onToggleAlerts: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        rowItems.forEach { row ->
            LiveFollowCard(
                row,
                onClick = { onOpenChannel(row.login) },
                alerts = row.login.lowercase() in alertLogins,
                onToggleAlerts = { onToggleAlerts(row.login) },
                modifier = Modifier.weight(1f),
            )
        }
        repeat(2 - rowItems.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun LiveFollowCard(
    row: FollowRow,
    onClick: () -> Unit,
    alerts: Boolean,
    onToggleAlerts: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    var menuOpen by remember { mutableStateOf(false) }
    ExpressiveCard(onClick = onClick, onLongClick = { menuOpen = true }, modifier = modifier) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shapes.thumbShape)) {
                AsyncImage(
                    model = streamThumbUrl(row.thumbnailUrl, 440, 248),
                    contentDescription = row.displayName,
                    modifier = Modifier.fillMaxSize().background(c.surfaceHigh),
                    contentScale = ContentScale.Crop,
                )
                Box(Modifier.fillMaxSize().background(c.cardScrim))
                LivePill(modifier = Modifier.align(Alignment.TopStart).padding(8.dp), height = 20.dp, pulse = false)
                if (row.dropsEnabled) DropsPill(Modifier.align(Alignment.TopEnd).padding(8.dp))
                LiveUptimeText(startedAt = row.startedAt, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
                Text(
                    formatViewerCount(row.viewerCount.toLong()),
                    style = PureTvType.dataSmall,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                )
            }
            Column(modifier = Modifier.padding(top = 10.dp).heightIn(min = 40.dp)) {
                Text(row.displayName, style = MaterialTheme.typography.titleMedium, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (row.gameName.isNotBlank()) {
                    Text(row.gameName, style = MaterialTheme.typography.bodySmall, color = c.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FollowNotes(pureTvOnly = row.pureTvOnly, alerts = alerts)
            }
            AlertsMenu(open = menuOpen, alerts = alerts, onDismiss = { menuOpen = false }, onToggle = onToggleAlerts)
        }
    }
}

/** The List-mode alternative to [LiveFollowCard]: a full-width row, same facts, denser. */
@Composable
private fun LiveListRow(row: FollowRow, onClick: () -> Unit, alerts: Boolean, onToggleAlerts: () -> Unit) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = shapes.sm,
                pressRadius = shapes.md,
                color = c.surfaceLow,
                onLongClick = { menuOpen = true },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box(modifier = Modifier.size(width = 104.dp, height = 58.dp).clip(shapes.thumbShape)) {
            AsyncImage(
                model = streamThumbUrl(row.thumbnailUrl, 240, 135),
                contentDescription = row.displayName,
                modifier = Modifier.fillMaxSize().background(c.surfaceHigh),
                contentScale = ContentScale.Crop,
            )
            Box(Modifier.fillMaxSize().background(c.cardScrim))
            LivePill(modifier = Modifier.align(Alignment.TopStart).padding(6.dp), height = 18.dp, pulse = false)
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f).heightIn(min = 40.dp)) {
            Text(row.displayName, style = MaterialTheme.typography.titleMedium, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (row.gameName.isNotBlank()) {
                Text(row.gameName, style = MaterialTheme.typography.bodySmall, color = c.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // The 104dp thumbnail has no room for a second corner badge, so the
            // uptime rides on the watching line instead.
            val uptime = rememberLiveUptime(row.startedAt)
            Text(
                listOfNotNull(
                    trn(Str.WatchingCount, row.viewerCount.toLong(), "count" to formatViewerCount(row.viewerCount.toLong())),
                    uptime?.let { tr(Str.LiveFor, "time" to it) },
                ).joinToString(" · "),
                style = PureTvType.dataSmall,
                color = c.onSurfaceVariant,
                maxLines = 1,
            )
            FollowNotes(pureTvOnly = row.pureTvOnly, alerts = alerts)
            AlertsMenu(open = menuOpen, alerts = alerts, onDismiss = { menuOpen = false }, onToggle = onToggleAlerts)
        }
    }
}

/** The single surfaceLow container holding every offline follow as a flat row list. */
@Composable
private fun OfflineListRow(
    row: FollowRow,
    shape: Shape,
    onOpenChannel: (String) -> Unit,
    alerts: Boolean,
    onToggleAlerts: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(PureTvTheme.colors.surfaceLow),
    ) {
        OfflineRow(
            row,
            onClick = { onOpenChannel(row.login) },
            alerts = alerts,
            onToggleAlerts = { onToggleAlerts(row.login) },
        )
    }
}

/** One offline row's share of the panel's rounding: the top corners on the first, the bottom ones on the last. */
private fun offlineRowShape(panel: CornerBasedShape, first: Boolean, last: Boolean): Shape {
    val square = CornerSize(0.dp)
    return panel.copy(
        topStart = if (first) panel.topStart else square,
        topEnd = if (first) panel.topEnd else square,
        bottomStart = if (last) panel.bottomStart else square,
        bottomEnd = if (last) panel.bottomEnd else square,
    )
}

/**
 * FollowRow has no last-seen or last-played field for an offline channel
 * (gameName is only ever populated from a live stream), so this row carries
 * just the name, not an invented secondary line. A long-press turns this channel's
 * go-live alerts on or off, like every other row.
 */
@Composable
private fun OfflineRow(row: FollowRow, onClick: () -> Unit, alerts: Boolean, onToggleAlerts: () -> Unit) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 0.dp,
                pressRadius = 0.dp,
                onLongClick = { menuOpen = true },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        FollowAvatar(displayName = row.displayName, imageUrl = row.avatarUrl, size = 44.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                row.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = c.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FollowNotes(pureTvOnly = row.pureTvOnly, alerts = alerts)
            AlertsMenu(open = menuOpen, alerts = alerts, onDismiss = { menuOpen = false }, onToggle = onToggleAlerts)
        }
        ExpressiveButton(
            text = tr(Str.ViewChannel),
            onClick = onClick,
            style = ExpressiveButtonStyle.Outlined,
            size = ExpressiveButtonSize.Small,
        )
    }
}

/** The long-press menu on a follow: turn that channel's go-live alerts on or off. */
@Composable
private fun AlertsMenu(open: Boolean, alerts: Boolean, onDismiss: () -> Unit, onToggle: () -> Unit) {
    val c = PureTvTheme.colors
    DropdownMenu(expanded = open, onDismissRequest = onDismiss, containerColor = c.surfaceHigh) {
        DropdownMenuItem(
            text = {
                Text(
                    tr(if (alerts) Str.AlertsTurnOff else Str.AlertsTurnOn),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.onSurface,
                )
            },
            onClick = {
                onDismiss()
                onToggle()
            },
        )
    }
}

/**
 * The quiet line under a follow's name: "PureTV follow" for one followed in PureTV
 * but not on Twitch, and whether its go-live alerts are on. Nothing when neither.
 */
@Composable
private fun FollowNotes(pureTvOnly: Boolean, alerts: Boolean) {
    val notes = listOfNotNull(tr(Str.PureTvFollow).takeIf { pureTvOnly }, tr(Str.AlertsOnDesc).takeIf { alerts })
    if (notes.isEmpty()) return
    Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = PureTvTheme.colors.onSurfaceVariant, maxLines = 1)
}

/** Circular avatar with an initial-letter fallback for a blank/unresolved [imageUrl]. */
@Composable
private fun FollowAvatar(displayName: String, imageUrl: String?, size: Dp) {
    val c = PureTvTheme.colors
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(c.surfaceHigh),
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
                style = MaterialTheme.typography.titleMedium,
                color = c.onSurfaceVariant,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
