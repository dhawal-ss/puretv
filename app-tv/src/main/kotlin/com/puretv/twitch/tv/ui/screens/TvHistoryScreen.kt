package com.puretv.twitch.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.puretv.twitch.core.history.HistoryFilter
import com.puretv.twitch.core.history.WatchHistoryEntry
import com.puretv.twitch.core.history.WatchHistoryText
import com.puretv.twitch.core.history.WatchKind
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.link.OpenTarget
import com.puretv.twitch.core.vod.VodFormat
import com.puretv.twitch.tv.ui.TvHistoryViewModel
import com.puretv.twitch.tv.ui.components.ExpressiveIcons
import com.puretv.twitch.tv.ui.components.TvButtonStyle
import com.puretv.twitch.tv.ui.components.TvExpressiveButton
import com.puretv.twitch.tv.ui.components.TvExpressiveIconButton
import com.puretv.twitch.tv.ui.components.TvFilterChip
import com.puretv.twitch.tv.ui.components.TvPageTitle
import com.puretv.twitch.tv.ui.components.tvFocusClickable
import com.puretv.twitch.tv.ui.theme.PureTvTvTheme
import com.puretv.twitch.tv.ui.theme.PureTvTvType
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel

/**
 * What was watched on this TV, live and past broadcasts, grouped Today / This
 * week / Earlier with All / Live / Videos chips. OK on a row picks up where it
 * left off (live if it still is, else its VOD at the saved spot, else the
 * channel); the button beside each row removes it. Clear all asks for a second
 * press, since a remote has no undo. Nothing leaves the device.
 */
@Composable
fun TvHistoryScreen(
    onOpen: (OpenTarget) -> Unit,
    onBack: () -> Unit,
    viewModel: TvHistoryViewModel = koinViewModel(),
) {
    val browser = viewModel.browser
    val state by browser.state.collectAsState()
    val c = PureTvTvTheme.colors
    val firstFocus = remember { FocusRequester() }
    var armedClear by remember { mutableStateOf(false) }

    LaunchedEffect(browser) { browser.open.collect(onOpen) }
    LaunchedEffect(state.loading) {
        if (!state.loading) runCatching { firstFocus.requestFocus() }
    }
    // The second press has to come soon, or Clear all disarms.
    LaunchedEffect(armedClear) {
        if (armedClear) {
            delay(CLEAR_ARMED_MS)
            armedClear = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(c.surface).padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            TvExpressiveIconButton(
                icon = ExpressiveIcons.Back,
                contentDescription = tr(Str.Back),
                onClick = onBack,
                boxSize = 56.dp,
                iconSize = 26.dp,
            )
            TvPageTitle(tr(Str.NavHistory), modifier = Modifier.weight(1f))
            if (!state.isEmpty) {
                TvExpressiveButton(
                    text = tr(if (armedClear) Str.PressAgainToClear else Str.ClearAll),
                    onClick = {
                        if (armedClear) {
                            armedClear = false
                            browser.clearAll()
                        } else {
                            armedClear = true
                        }
                    },
                    style = if (armedClear) TvButtonStyle.Filled else TvButtonStyle.Tonal,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HistoryFilter.entries.forEachIndexed { i, f ->
                TvFilterChip(
                    label = f.label,
                    selected = f == state.filter,
                    onClick = { browser.setFilter(f) },
                    modifier = if (i == 0) Modifier.focusRequester(firstFocus) else Modifier,
                )
            }
        }
        state.message?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = c.error) }
        when {
            state.loading -> Unit
            state.isEmpty -> Text(
                tr(Str.HistoryEmptyHintTv),
                style = MaterialTheme.typography.bodyLarge,
                color = c.onSurfaceVariant,
            )
            state.groups.isEmpty() -> Text(tr(Str.NothingHereTryFilter), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                state.groups.forEach { (group, entries) ->
                    item(key = "header-${group.name}", contentType = "header") {
                        Text(
                            group.label,
                            style = MaterialTheme.typography.titleLarge,
                            color = c.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    items(entries, key = { it.key }, contentType = { "entry" }) { entry ->
                        TvHistoryRow(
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
}

@Composable
private fun TvHistoryRow(entry: WatchHistoryEntry, opening: Boolean, onClick: () -> Unit, onRemove: () -> Unit) {
    val c = PureTvTvTheme.colors
    val shapes = PureTvTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier
                .weight(1f)
                .tvFocusClickable(
                    interaction = interaction,
                    onClick = onClick,
                    restRadius = shapes.card,
                    focusRadius = shapes.cardFocus,
                    color = c.surfaceContainer,
                    focusColor = c.surfaceHigh,
                )
                .padding(12.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.width(176.dp).aspectRatio(16f / 9f).clip(shapes.thumbShape).background(c.surfaceHigh),
            ) {
                // A live preview URL shows the channel now, not the moment watched,
                // so only videos get a picture.
                if (entry.kind == WatchKind.VIDEO && entry.thumbnailUrl.isNotBlank()) {
                    AsyncImage(
                        model = VodFormat.thumbnail(entry.thumbnailUrl),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(ExpressiveIcons.Play, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(36.dp))
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    WatchHistoryText.title(entry),
                    style = MaterialTheme.typography.titleMedium,
                    color = c.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(WatchHistoryText.subtitle(entry), style = PureTvTvType.data, color = c.onSurfaceVariant, maxLines = 1)
                Text(
                    if (opening) tr(Str.Opening) else WatchHistoryText.progress(entry),
                    style = PureTvTvType.dataSmall,
                    color = if (entry.kind == WatchKind.LIVE || opening) c.primary else c.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        TvExpressiveIconButton(
            icon = ExpressiveIcons.Close,
            contentDescription = tr(Str.RemoveFromHistory),
            onClick = onRemove,
            boxSize = 56.dp,
            iconSize = 26.dp,
        )
    }
}

private const val CLEAR_ARMED_MS = 4_000L
