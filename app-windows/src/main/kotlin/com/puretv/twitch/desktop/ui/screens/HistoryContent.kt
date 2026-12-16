package com.puretv.twitch.desktop.ui.screens

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.history.HistoryFilter
import com.puretv.twitch.core.history.WatchHistoryEntry
import com.puretv.twitch.core.history.WatchHistoryText
import com.puretv.twitch.core.history.WatchKind
import com.puretv.twitch.core.link.OpenTarget
import com.puretv.twitch.core.vod.VodFormat
import com.puretv.twitch.desktop.ui.HistoryViewModel
import com.puretv.twitch.desktop.ui.components.CoverImage
import com.puretv.twitch.desktop.ui.components.EditorialEmptyState
import com.puretv.twitch.desktop.ui.components.ExpressiveButton
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonSize
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.desktop.ui.components.ExpressiveChipRow
import com.puretv.twitch.desktop.ui.components.ExpressiveIconButton
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.MenuAction
import com.puretv.twitch.desktop.ui.components.PageTitle
import com.puretv.twitch.desktop.ui.components.contextMenu
import com.puretv.twitch.desktop.ui.components.expressiveClickable
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType

/**
 * What the viewer watched, live and past broadcasts, grouped Today / This week /
 * Earlier with All / Live / Videos chips. Clicking a row picks up where they left off
 * (the stream if it is still on, its VOD at the saved place once it has ended, or the
 * channel); each row can be removed (the button shows on hover, or right-click), or
 * the lot cleared after a confirm. The history never leaves this computer.
 *
 * One [LazyColumn] holds the page, every row its own keyed item, so a long history
 * costs only the rows on screen.
 */
@Composable
fun HistoryContent(
    viewModel: HistoryViewModel,
    onOpen: (OpenTarget) -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    val browser = viewModel.browser
    val state by browser.state.collectAsState()
    val c = PureTvTheme.colors
    var confirmClear by remember { mutableStateOf(false) }
    val latestOnOpen by rememberUpdatedState(onOpen)

    LaunchedEffect(browser) { browser.open.collect { latestOnOpen(it) } }
    // Nothing left to clear: drop a pending confirm.
    LaunchedEffect(state.isEmpty) { if (state.isEmpty) confirmClear = false }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 36.dp, bottom = 40.dp),
    ) {
        item(key = "header", contentType = "header") { HistoryHeader() }

        if (!state.isEmpty) {
            item(key = "toolbar", contentType = "toolbar") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ExpressiveChipRow(
                        options = HistoryFilter.entries.toList(),
                        selected = state.filter,
                        label = { it.label },
                        onSelect = browser::setFilter,
                        modifier = Modifier.weight(1f),
                    )
                    ClearAll(
                        confirming = confirmClear,
                        onAsk = { confirmClear = true },
                        onConfirm = {
                            confirmClear = false
                            browser.clearAll()
                        },
                        onCancel = { confirmClear = false },
                    )
                }
            }
        }

        state.message?.let { message ->
            item(key = "message", contentType = "message") {
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.error,
                    modifier = historyMotion().padding(vertical = 8.dp),
                )
            }
        }

        when {
            state.loading -> Unit
            state.isEmpty -> item(key = "empty", contentType = "empty") {
                EditorialEmptyState(
                    kicker = "History",
                    title = "Nothing watched yet",
                    message = "Streams and videos you watch show up here, so you can pick up where you left off. " +
                        "It stays on this computer.",
                    modifier = historyMotion(),
                )
            }
            state.groups.isEmpty() -> item(key = "none", contentType = "empty") {
                EditorialEmptyState(
                    kicker = state.filter.label,
                    title = "Nothing here",
                    message = "Nothing under this filter yet. Try another one.",
                    modifier = historyMotion(),
                )
            }
            else -> state.groups.forEach { (group, entries) ->
                item(key = "group:${group.name}", contentType = "group") {
                    Text(
                        group.label,
                        style = MaterialTheme.typography.headlineMedium,
                        color = c.onSurface,
                        modifier = historyMotion().padding(top = 28.dp, bottom = 12.dp),
                    )
                }
                items(entries, key = { it.key }, contentType = { "entry" }) { entry ->
                    HistoryRow(
                        entry = entry,
                        opening = state.openingKey == entry.key,
                        onClick = { browser.openEntry(entry) },
                        onRemove = { browser.remove(entry) },
                        modifier = historyMotion().padding(bottom = 4.dp),
                    )
                }
            }
        }
    }
}

/** A row fades in where it lands, eases when the rows above change, and fades out when removed. */
private fun LazyItemScope.historyMotion(): Modifier =
    Modifier.animateItem(PureTvMotion.itemFadeIn(), PureTvMotion.itemPlacement(), PureTvMotion.itemFadeOut())

@Composable
private fun HistoryHeader() {
    val c = PureTvTheme.colors
    Column {
        Text("Watch history".uppercase(), style = PureTvType.kicker, color = c.primary)
        Spacer(Modifier.height(10.dp))
        PageTitle("History")
        Spacer(Modifier.height(8.dp))
        Text(
            "Streams and past broadcasts you watched, newest first. Pick one to carry on from where you left off; " +
                "a broadcast that has ended opens in its video at the same moment. Kept only on this computer.",
            style = MaterialTheme.typography.bodyLarge,
            color = c.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 620.dp),
        )
    }
}

/** "Clear all", and in its place a confirm before anything is removed. */
@Composable
private fun ClearAll(confirming: Boolean, onAsk: () -> Unit, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val c = PureTvTheme.colors
    if (!confirming) {
        ExpressiveButton(text = "Clear all", onClick = onAsk, style = ExpressiveButtonStyle.Outlined, size = ExpressiveButtonSize.Small)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Remove every entry? Resume positions are kept.",
            style = MaterialTheme.typography.bodyMedium,
            color = c.onSurfaceVariant,
        )
        ExpressiveButton(text = "Cancel", onClick = onCancel, style = ExpressiveButtonStyle.Text, size = ExpressiveButtonSize.Small)
        ExpressiveButton(text = "Clear all", onClick = onConfirm, style = ExpressiveButtonStyle.Filled, size = ExpressiveButtonSize.Small)
    }
}

/**
 * One entry, in the shape of the Following list rows: a thumbnail (videos; a live
 * preview would show the channel now, not the moment watched), the title, channel and
 * game, how far in, and Remove while the pointer is over it.
 */
@Composable
private fun HistoryRow(
    entry: WatchHistoryEntry,
    opening: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val live = entry.kind == WatchKind.LIVE
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .contextMenu({ listOf(MenuAction("Remove from history", onRemove)) })
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = shapes.sm,
                hoverRadius = shapes.md,
                hoverColor = c.surfaceHigh,
                pressScale = PureTvMotion.CardPressScale,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box(
            modifier = Modifier.size(width = 120.dp, height = 68.dp).clip(shapes.thumbShape),
            contentAlignment = Alignment.Center,
        ) {
            CoverImage(
                imageUrl = if (!live && entry.thumbnailUrl.isNotBlank()) VodFormat.thumbnail(entry.thumbnailUrl, 240, 135) else null,
                seed = entry.login,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
            if (live) Icon(ExpressiveIcons.Play, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                WatchHistoryText.title(entry),
                style = MaterialTheme.typography.titleMedium,
                color = c.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                WatchHistoryText.subtitle(entry),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (opening) "Opening…" else WatchHistoryText.progress(entry),
                style = PureTvType.data,
                color = if (live) c.primary else c.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(16.dp))
        // Always holds its place, so the text never shifts when Remove fades in.
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            androidx.compose.animation.AnimatedVisibility(
                visible = hovered,
                enter = fadeIn(PureTvMotion.fade(PureTvMotion.Fast)),
                exit = fadeOut(PureTvMotion.fade(PureTvMotion.Fast)),
            ) {
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Close,
                    contentDescription = "Remove from history",
                    onClick = onRemove,
                    boxSize = 40.dp,
                    iconSize = 20.dp,
                )
            }
        }
    }
}
