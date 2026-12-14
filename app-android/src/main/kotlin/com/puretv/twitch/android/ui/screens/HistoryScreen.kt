package com.puretv.twitch.android.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.puretv.twitch.android.ui.HistoryViewModel
import com.puretv.twitch.android.ui.components.EmptyState
import com.puretv.twitch.android.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.android.ui.components.ExpressiveCard
import com.puretv.twitch.android.ui.components.ExpressiveFilterChip
import com.puretv.twitch.android.ui.components.ExpressiveIconButton
import com.puretv.twitch.android.ui.components.ExpressiveIcons
import com.puretv.twitch.android.ui.components.PageTitle
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.history.HistoryFilter
import com.puretv.twitch.core.history.WatchHistoryEntry
import com.puretv.twitch.core.history.WatchHistoryText
import com.puretv.twitch.core.history.WatchKind
import com.puretv.twitch.core.link.OpenTarget
import com.puretv.twitch.core.vod.VodFormat
import org.koin.androidx.compose.koinViewModel

/**
 * What the viewer watched, live and past broadcasts, grouped Today / This week /
 * Earlier with All / Live / Videos chips. Tapping a row picks up where they left
 * off (see HistoryViewModel); each row can be removed, or the lot cleared. The
 * history never leaves the phone.
 */
@Composable
fun HistoryScreen(
    onOpen: (OpenTarget) -> Unit,
    onBack: () -> Unit,
    viewModel: HistoryViewModel = koinViewModel(),
) {
    val browser = viewModel.browser
    val state by browser.state.collectAsState()
    val c = PureTvTheme.colors
    var confirmClear by remember { mutableStateOf(false) }

    LaunchedEffect(browser) { browser.open.collect(onOpen) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.surface)
            // A bar-less route, like Settings: it takes the system-bar insets itself.
            .windowInsetsPadding(WindowInsets.systemBars),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 20.dp),
        ) {
            ExpressiveIconButton(
                icon = ExpressiveIcons.Back,
                contentDescription = "Back",
                onClick = onBack,
                style = ExpressiveButtonStyle.Tonal,
            )
            Spacer(Modifier.width(16.dp))
            PageTitle("History", modifier = Modifier.weight(1f))
            if (!state.isEmpty) {
                TextButton(onClick = { confirmClear = true }) {
                    Text("Clear all", color = c.primary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            HistoryFilter.entries.forEach { f ->
                ExpressiveFilterChip(label = f.label, selected = f == state.filter, onClick = { browser.setFilter(f) })
            }
        }
        state.message?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = c.error,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
        when {
            state.loading -> Unit
            state.isEmpty -> EmptyState(
                title = "Nothing watched yet",
                subtitle = "Streams and videos you watch show up here, so you can pick up where you left off. " +
                    "It stays on this device.",
            )
            state.groups.isEmpty() -> EmptyState(title = "Nothing here", subtitle = "Try another filter.")
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                state.groups.forEach { (group, entries) ->
                    item(key = "header-${group.name}", contentType = "header") {
                        Text(
                            group.label,
                            style = MaterialTheme.typography.titleMedium,
                            color = c.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                        )
                    }
                    items(entries, key = { it.key }, contentType = { "entry" }) { entry ->
                        HistoryRow(
                            entry = entry,
                            opening = state.openingKey == entry.key,
                            onClick = { browser.openEntry(entry) },
                            onRemove = { browser.remove(entry) },
                        )
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear watch history?") },
            text = { Text("This removes every entry from this device. Saved video positions for Resume are kept.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    browser.clearAll()
                }) { Text("Clear all") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
            containerColor = c.surfaceHigh,
        )
    }
}

/** A thumbnail (videos) or a live marker, the title and channel, how far in, and Remove. */
@Composable
private fun HistoryRow(entry: WatchHistoryEntry, opening: Boolean, onClick: () -> Unit, onRemove: () -> Unit) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    ExpressiveCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.width(112.dp).aspectRatio(16f / 9f).clip(shapes.thumbShape).background(c.surfaceHigh),
            ) {
                // A live preview URL shows the channel now, not the moment watched, so
                // only videos get a picture.
                if (entry.kind == WatchKind.VIDEO && entry.thumbnailUrl.isNotBlank()) {
                    AsyncImage(
                        model = VodFormat.thumbnail(entry.thumbnailUrl),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(ExpressiveIcons.Play, contentDescription = null, tint = c.onSurfaceVariant)
                }
                if (opening) CircularProgressIndicator(color = c.primary, modifier = Modifier.size(28.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    WatchHistoryText.title(entry),
                    style = MaterialTheme.typography.titleSmall,
                    color = c.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(WatchHistoryText.subtitle(entry), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1)
                Text(
                    WatchHistoryText.progress(entry),
                    style = PureTvType.dataSmall,
                    color = if (entry.kind == WatchKind.LIVE) c.primary else c.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            ExpressiveIconButton(icon = ExpressiveIcons.Close, contentDescription = "Remove from history", onClick = onRemove)
        }
    }
}
