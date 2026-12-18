package com.puretv.twitch.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.puretv.twitch.core.api.ChannelSearchResult
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.ui.SearchViewModel
import com.puretv.twitch.desktop.ui.components.Avatar
import com.puretv.twitch.desktop.ui.components.EditorialEmptyState
import com.puretv.twitch.desktop.ui.components.ExpressiveIconButton
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.LivePill
import com.puretv.twitch.desktop.ui.components.channelWindowMenu
import com.puretv.twitch.desktop.ui.components.handCursor
import com.puretv.twitch.desktop.ui.components.pressScale
import com.puretv.twitch.desktop.ui.rememberDesktopViewModel
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import org.koin.core.Koin

@Composable
fun SearchContent(
    koin: Koin,
    onOpenChannel: (String) -> Unit,
    onOpenStream: (String) -> Unit,
    initialQuery: String? = null,
    // A category picked from the results, with the query that found it, so coming back
    // from the category finds the same search still there.
    onOpenCategory: (gameId: String, gameName: String, query: String) -> Unit = { _, _, _ -> },
    // Bumped by Ctrl+K / Ctrl+F: put the cursor back in the box even when Search is already open.
    focusRequests: Int = 0,
) {
    val viewModel = rememberDesktopViewModel { koin.get<SearchViewModel>() }
    // A window opened on a search starts with its words already typed.
    LaunchedEffect(initialQuery) { initialQuery?.let { viewModel.onQueryChange(it) } }
    val state by viewModel.state.collectAsState()
    val c = PureTvTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 36.dp, start = 32.dp, end = 32.dp, bottom = 40.dp),
    ) {
        SearchField(query = state.query, onQueryChange = viewModel::onQueryChange, focusRequests = focusRequests)

        // Error / searching / empty / results cross-fade into one another rather than
        // cutting; new results within the same state update in place (rows fade per key).
        val mode = when {
            state.error != null -> SearchMode.Error
            state.isSearching -> SearchMode.Searching
            state.results.isEmpty() && state.categories.isEmpty() -> SearchMode.Empty
            else -> SearchMode.Results
        }
        AnimatedContent(
            targetState = mode,
            transitionSpec = { PureTvMotion.contentSwap() },
            label = "searchState",
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { shownMode ->
        Column(Modifier.fillMaxSize()) {
        when (shownMode) {
            SearchMode.Error -> {
                EditorialEmptyState(
                    kicker = tr(Str.NavSearch),
                    title = tr(Str.SearchFailed),
                    message = state.error.orEmpty(),
                    actionLabel = tr(Str.Retry),
                    onAction = { viewModel.retry() },
                    modifier = Modifier.padding(top = 24.dp),
                )
            }

            SearchMode.Searching -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        color = c.primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(tr(Str.Searching), style = PureTvType.data, color = c.onSurfaceVariant)
                }
            }

            SearchMode.Empty -> {
                EditorialEmptyState(
                    kicker = tr(Str.NavSearch),
                    title = tr(if (state.query.length >= 2) Str.NoMatches else Str.FindAChannel),
                    message = if (state.query.length >= 2) {
                        tr(Str.SearchNoMatch, "query" to state.query)
                    } else {
                        tr(Str.SearchHint)
                    },
                    modifier = Modifier.padding(top = 24.dp),
                )
            }

            SearchMode.Results -> {
                // Categories first (issue #41: search used to find channels only), as a
                // row of posters that open the category's live streams.
                if (state.categories.isNotEmpty()) {
                    SectionLabel(tr(Str.Categories), Modifier.padding(top = 24.dp, bottom = 12.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(state.categories, key = { it.id }) { game ->
                            GameTile(
                                name = game.name,
                                boxArtUrl = game.boxArtUrl,
                                onClick = { onOpenCategory(game.id, game.name, state.query) },
                                modifier = Modifier
                                    .animateItem(PureTvMotion.itemFadeIn(), PureTvMotion.itemPlacement(), PureTvMotion.itemFadeOut())
                                    .width(132.dp),
                                gameId = game.id,
                                viewers = game.viewers,
                            )
                        }
                    }
                }
                if (state.results.isNotEmpty()) {
                    SectionLabel(tr(Str.Channels), Modifier.padding(top = 24.dp, bottom = 12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(PureTvTheme.shapes.card))
                            .background(c.surfaceLow),
                    ) {
                        // Container clips its children, so the first and last row inherit
                        // its rounding without each row needing its own corner logic.
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(state.results, key = { it.id }) { result ->
                                SearchResultRow(
                                    result = result,
                                    onClick = { if (result.is_live) onOpenStream(result.broadcaster_login) else onOpenChannel(result.broadcaster_login) },
                                    modifier = Modifier.animateItem(PureTvMotion.itemFadeIn(), PureTvMotion.itemPlacement(), PureTvMotion.itemFadeOut()),
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        }
    }
}

private enum class SearchMode { Error, Searching, Empty, Results }

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = PureTvTheme.colors.onSurface, modifier = modifier)
}

/**
 * The morphing search bar: a real editable [BasicTextField] wearing the pill's
 * clothes. It shares one interaction source between the outer hover and the
 * field's own focus, so the corner squares off on either.
 */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier, focusRequests: Int = 0) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    // Opening Search puts the cursor in the box, so you can type straight away.
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focusRequests) { runCatching { focusRequester.requestFocus() } }
    val radius by animateDpAsState(
        targetValue = if (hovered || focused) 20.dp else 32.dp,
        animationSpec = PureTvMotion.morph(),
        label = "searchFieldRadius",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .hoverable(interaction)
            .clip(RoundedCornerShape(radius))
            .background(c.surfaceHigh)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            imageVector = ExpressiveIcons.Search,
            contentDescription = null,
            tint = c.onSurfaceVariant,
            modifier = Modifier.size(26.dp),
        )

        Box(modifier = Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    tr(Str.SearchPlaceholder),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                interactionSource = interaction,
                textStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, color = c.onSurface),
                cursorBrush = SolidColor(c.primary),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        }

        // The clear button fades in with the first letter rather than popping into the bar.
        AnimatedVisibility(
            visible = query.isNotEmpty(),
            enter = fadeIn(PureTvMotion.fade(PureTvMotion.Fast)) + scaleIn(PureTvMotion.move(PureTvMotion.Medium, PureTvMotion.Decelerate), initialScale = 0.8f),
            exit = fadeOut(PureTvMotion.fade(PureTvMotion.Fast)) + scaleOut(PureTvMotion.move(PureTvMotion.Fast, PureTvMotion.Accelerate), targetScale = 0.8f),
        ) {
            ExpressiveIconButton(
                icon = ExpressiveIcons.Close,
                contentDescription = tr(Str.ClearSearch),
                onClick = { onQueryChange("") },
                boxSize = 44.dp,
                iconSize = 22.dp,
            )
        }
    }
}

@Composable
private fun SearchResultRow(result: ChannelSearchResult, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val rowColor by animateColorAsState(
        targetValue = if (hovered) c.surfaceHigh else Color.Transparent,
        animationSpec = PureTvMotion.effectsFast(),
        label = "rowHover",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .channelWindowMenu(result.broadcaster_login, result.is_live)
            // The same press-in every other row has; the hover fill alone gave no click cue.
            .pressScale(interaction, PureTvMotion.CardPressScale)
            .hoverable(interaction)
            .handCursor()
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .background(rowColor)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // The search/channels result carries a profile image, not a stream still,
        // so the channel reads best as an Avatar rather than a 16:10 cover.
        Avatar(
            displayName = result.display_name,
            imageUrl = result.thumbnail_url.takeIf { it.isNotBlank() },
            size = 52,
        )

        Column(modifier = Modifier.weight(1f)) {
            Text(
                result.display_name,
                style = MaterialTheme.typography.titleMedium,
                color = c.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (result.is_live) result.game_name.ifBlank { result.title.ifBlank { tr(Str.FilterLive) } } else tr(Str.Offline),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // No viewer count exists on the search model, so live results show a bare
        // LIVE pill rather than LivePill's trailing-count form.
        if (result.is_live) {
            LivePill()
        }
    }
}
