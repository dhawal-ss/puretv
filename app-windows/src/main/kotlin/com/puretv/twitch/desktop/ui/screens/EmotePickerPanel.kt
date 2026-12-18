package com.puretv.twitch.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import com.puretv.twitch.desktop.ui.chat.ShiftBackspaceTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.emotes.EmoteSource
import com.puretv.twitch.core.emotes.PickableEmote
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.ui.components.EmoteGlyph
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.desktop.ui.components.ExpressiveDivider
import com.puretv.twitch.desktop.ui.components.ExpressiveIconButton
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.expressiveClickable
import com.puretv.twitch.desktop.ui.components.expressiveSurface
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import com.puretv.twitch.desktop.ui.theme.fadeInOnEnter

/** The section label shown above each provider's tiles, in encounter order. */
private fun EmoteSource.categoryLabel(): String = when (this) {
    EmoteSource.TWITCH_CHANNEL -> tr(Str.EmoteChannel)
    EmoteSource.TWITCH_USER -> tr(Str.EmoteYours)
    EmoteSource.TWITCH_GLOBAL -> tr(Str.EmoteGlobal)
    EmoteSource.BTTV -> "BetterTTV"
    EmoteSource.FFZ -> "FrankerFaceZ"
    EmoteSource.SEVENTV -> "7TV"
}

/**
 * A Cinémathèque-styled emote picker shown directly above the chat composer.
 * Filters [emotes] by code substring (case-insensitive) via the search field,
 * groups the result by provider and renders it as an adaptive grid of clickable
 * tiles under kicker headers. Each tap fires [onPick]; [onDismiss] closes the panel.
 */
@Composable
fun EmotePickerPanel(
    emotes: List<PickableEmote>,
    onPick: (PickableEmote) -> Unit,
    onDismiss: () -> Unit,
    // True while the search field has focus, so the player hotkeys stand down while typing.
    onSearchFocusChanged: (Boolean) -> Unit = {},
    /** Says which providers are not loading ([com.puretv.twitch.core.emotes.emoteHealthNotice]), or null. */
    notice: String? = null,
    /** Fetches every provider's emotes again; no button when null. */
    onRefresh: (() -> Unit)? = null,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    var query by remember { mutableStateOf("") }
    var lockedNote by remember { mutableStateOf<String?>(null) }
    // A closed picker takes its focus with it without a final focus event.
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onSearchFocusChanged(false) } }
    val filtered = remember(query, emotes) {
        if (query.isBlank()) emotes
        else emotes.filter { it.code.contains(query.trim(), ignoreCase = true) }
    }
    // groupBy preserves both key-encounter order and per-key member order, so the
    // headers fall out in the same channel/global/third-party order buildPickableEmotes
    // already established, so no re-sort is needed.
    val grouped = remember(filtered) { filtered.groupBy { it.source } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .background(c.surfaceContainer, shapes.cardShape),
    ) {
        // Header: search field + close affordance.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val searchInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .hoverable(searchInteraction)
                    .expressiveSurface(
                        interaction = searchInteraction,
                        restRadius = 22.dp,
                        hoverRadius = shapes.md,
                        color = c.surfaceHigh,
                    )
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(tr(Str.SearchEmotes), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                ShiftBackspaceTextField(
                    value = query,
                    onValueChange = { query = it },
                    textStyle = TextStyle(color = c.onSurface, fontSize = MaterialTheme.typography.bodyMedium.fontSize),
                    cursorBrush = SolidColor(c.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onSearchFocusChanged(it.isFocused) },
                )
            }
            if (onRefresh != null) {
                ExpressiveIconButton(
                    icon = ExpressiveIcons.Refresh,
                    contentDescription = tr(Str.RefreshEmotes),
                    onClick = onRefresh,
                    style = ExpressiveButtonStyle.Text,
                    boxSize = 32.dp,
                    iconSize = 16.dp,
                )
            }
            ExpressiveIconButton(
                icon = ExpressiveIcons.Close,
                contentDescription = tr(Str.CloseEmotePicker),
                onClick = onDismiss,
                style = ExpressiveButtonStyle.Text,
                boxSize = 32.dp,
                iconSize = 16.dp,
            )
        }
        // A provider that is down is said so, instead of leaving its section missing.
        val shownNotice = lockedNote ?: notice
        if (shownNotice != null) {
            Text(
                shownNotice,
                color = c.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 14.dp).padding(bottom = 8.dp),
            )
        }
        ExpressiveDivider()

        // "No emotes" and the grid fade in when one replaces the other (alpha only: this
        // sits in the chat column of a playing stream, so its height changes in one step).
        if (filtered.isEmpty()) {
            Text(
                tr(Str.NoEmotes),
                color = c.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fadeInOnEnter(PureTvMotion.Fast + 60).padding(horizontal = 12.dp, vertical = 18.dp),
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(34.dp),
                modifier = Modifier
                    .fadeInOnEnter(PureTvMotion.Fast + 60)
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 220.dp),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                grouped.forEach { (source, group) ->
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            source.categoryLabel().uppercase(),
                            style = PureTvType.kicker,
                            color = c.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, bottom = 4.dp, start = 2.dp),
                        )
                    }
                    items(group, key = { it.source.name + ":" + it.code }) { emote ->
                        EmoteTile(emote) { picked ->
                            if (picked.locked) {
                                lockedNote = tr(Str.EmoteLocked, "emote" to picked.code)
                            } else {
                                lockedNote = null
                                onPick(picked)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One tile: a squircle at rest that rounds further out and lights up on hover. */
@Composable
private fun EmoteTile(emote: PickableEmote, onPick: (PickableEmote) -> Unit) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(34.dp)
            .alpha(if (emote.locked) 0.35f else 1f)
            .expressiveClickable(
                interaction = interaction,
                onClick = { onPick(emote) },
                restRadius = 10.dp,
                hoverRadius = 17.dp,
                hoverColor = c.surfaceHighest,
                pressScale = 1f,
            ),
        contentAlignment = Alignment.Center,
    ) {
        EmoteGlyph(emote.imageUrl, emote.code, emote.animated, 28.dp, naturalAspect = false, staticUrl = emote.staticUrl, stillWhileLoading = true)
    }
}
