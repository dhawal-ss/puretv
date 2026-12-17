package com.puretv.twitch.android.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.puretv.twitch.android.ui.SearchViewModel
import com.puretv.twitch.android.ui.components.EmptyState
import com.puretv.twitch.android.ui.components.ErrorState
import com.puretv.twitch.android.ui.components.ExpressiveButton
import com.puretv.twitch.android.ui.components.ExpressiveButtonSize
import com.puretv.twitch.android.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.android.ui.components.ExpressiveIconButton
import com.puretv.twitch.android.ui.components.ExpressiveIcons
import com.puretv.twitch.android.ui.components.FollowIconButton
import com.puretv.twitch.android.ui.components.FollowListCheck
import com.puretv.twitch.android.ui.components.FollowSnackbarHost
import com.puretv.twitch.android.ui.components.FullScreenLoading
import com.puretv.twitch.android.ui.components.LivePill
import com.puretv.twitch.android.ui.components.expressiveClickable
import com.puretv.twitch.android.ui.components.rememberFollowControl
import com.puretv.twitch.android.ui.theme.PureTvMotion
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.itemMotion
import com.puretv.twitch.core.api.ChannelSearchResult
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.GameInfo
import org.koin.androidx.compose.koinViewModel

/**
 * SECTION 06.4: channel and category search with debounce-on-type (Helix Search
 * Channels and Search Categories, asked together). Matching categories lead, as
 * a row of compact box-art tiles, then the channels.
 */
@Composable
fun SearchScreen(onOpenChannel: (String) -> Unit, onOpenCategory: (gameId: String, name: String) -> Unit) {
    val viewModel: SearchViewModel = koinViewModel()
    val state by viewModel.state.collectAsState()
    val focusManager = LocalFocusManager.current
    // Follow confirmations. The screen sits above the tab bar, so this does too.
    val snackbar = remember { SnackbarHostState() }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            SearchField(
                query = state.query,
                onQueryChange = viewModel::onQueryChange,
                onSubmit = {
                    viewModel.commitSearch()
                    focusManager.clearFocus()
                },
            )
            Spacer(Modifier.height(16.dp))

            // The idle prompt, the spinner, the results and the empty and error
            // states cross-fade into one another rather than cutting; typing
            // within one state (results narrowing) stays in place.
            val phase = when {
                state.error != null -> SearchPhase.Error
                state.isSearching && state.results.isEmpty() && state.categories.isEmpty() -> SearchPhase.Loading
                state.query.length < 2 -> SearchPhase.Idle
                state.results.isEmpty() && state.categories.isEmpty() -> SearchPhase.NoResults
                else -> SearchPhase.Results
            }
            AnimatedContent(
                targetState = phase,
                transitionSpec = { PureTvMotion.SwapEnter togetherWith PureTvMotion.SwapExit },
                label = "search-phase",
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) { shown ->
                when (shown) {
                    SearchPhase.Error -> ErrorState(
                        message = state.error.orEmpty(),
                        onRetry = { viewModel.onQueryChange(state.query) },
                    )
                    SearchPhase.Loading -> FullScreenLoading()
                    SearchPhase.Idle -> if (state.recentSearches.isEmpty()) {
                        EmptyState(
                            title = tr(Str.SearchTwitch),
                            subtitle = tr(Str.SearchTwitchHint),
                        )
                    } else {
                        RecentSearches(
                            recent = state.recentSearches,
                            onPick = viewModel::onQueryChange,
                            onClear = viewModel::clearHistory,
                        )
                    }
                    SearchPhase.NoResults -> EmptyState(
                        title = tr(Str.NoMatches),
                        subtitle = tr(Str.NothingMatchesQuery, "query" to state.query),
                    )
                    SearchPhase.Results -> SearchResults(
                        results = state.results,
                        categories = state.categories,
                        snackbar = snackbar,
                        onOpenChannel = { login ->
                            viewModel.commitSearch()
                            onOpenChannel(login)
                        },
                        onOpenCategory = { game ->
                            viewModel.commitSearch()
                            onOpenCategory(game.id, game.name)
                        },
                    )
                }
            }
        }
        FollowSnackbarHost(snackbar, modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

/**
 * The morphing search bar: a real editable [BasicTextField] wearing the pill's
 * clothes. There is no hover on a phone, so the corner square-off is driven by
 * FOCUS rather than press, the same way the field's own cursor and keyboard
 * already are.
 */
@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val radius by animateDpAsState(
        targetValue = if (focused) 16.dp else shapes.pill,
        animationSpec = PureTvMotion.MorphSpring,
        label = "searchFieldRadius",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(radius.coerceAtLeast(0.dp)))
            .background(c.surfaceHigh)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = ExpressiveIcons.Search,
            contentDescription = null,
            tint = c.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )

        Box(modifier = Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    tr(Str.SearchPlaceholderPhone),
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                interactionSource = interaction,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.onSurface),
                cursorBrush = SolidColor(c.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                // Search is live (debounced), so the IME action just saves the term
                // to recents and dismisses the keyboard to reveal the results.
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Only present once there is something to clear, so the field does not
        // carry a dead-looking control on first open.
        if (query.isNotEmpty()) {
            ExpressiveIconButton(
                icon = ExpressiveIcons.Close,
                contentDescription = tr(Str.ClearSearch),
                onClick = { onQueryChange("") },
                boxSize = 36.dp,
                iconSize = 18.dp,
            )
        }
    }
}

/**
 * One scrolling list: the "Categories" row (when any match) and then the
 * channels, so with the keyboard up the tiles scroll away instead of squeezing
 * the channel list. The channel rows read as one [PureTvTheme.shapes.card]
 * container on [surfaceLow][PureTvTheme.colors]: only the first and last row
 * are rounded, on their outer corners.
 */
@Composable
private fun SearchResults(
    results: List<ChannelSearchResult>,
    categories: List<GameInfo>,
    snackbar: SnackbarHostState,
    onOpenChannel: (String) -> Unit,
    onOpenCategory: (GameInfo) -> Unit,
) {
    val c = PureTvTheme.colors
    val corner = PureTvTheme.shapes.card
    // Which of these channels the viewer follows, from the cached follow list.
    FollowListCheck(remember(results) { results.map { it.id } })
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (categories.isNotEmpty()) {
            item(key = "section:categories") {
                Column(modifier = Modifier.padding(bottom = 16.dp)) {
                    SearchSectionLabel(tr(Str.Categories))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                        items(categories, key = { it.id }) { game ->
                            SearchCategoryTile(game = game, onClick = { onOpenCategory(game) })
                        }
                    }
                }
            }
            if (results.isNotEmpty()) item(key = "section:channels") { SearchSectionLabel(tr(Str.Channels)) }
        }
        itemsIndexed(results, key = { _, result -> result.id }) { index, result ->
            val shape = RoundedCornerShape(
                topStart = if (index == 0) corner else 0.dp,
                topEnd = if (index == 0) corner else 0.dp,
                bottomStart = if (index == results.lastIndex) corner else 0.dp,
                bottomEnd = if (index == results.lastIndex) corner else 0.dp,
            )
            SearchResultRow(
                result,
                snackbar = snackbar,
                onClick = { onOpenChannel(result.broadcaster_login) },
                modifier = Modifier.then(itemMotion()).clip(shape).background(c.surfaceLow),
            )
        }
    }
}

@Composable
private fun SearchSectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = PureTvTheme.colors.onSurface,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

/**
 * A compact box-art tile for the search row: smaller than Browse's
 * [GameTile][com.puretv.twitch.android.ui.components.GameTile] so the row stays
 * short above the channels, with the same press morph and art.
 */
@Composable
private fun SearchCategoryTile(game: GameInfo, onClick: () -> Unit) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }

    Column(modifier = Modifier.width(84.dp)) {
        AsyncImage(
            model = game.boxArtUrl.replace("{width}", "188").replace("{height}", "250"),
            contentDescription = game.name,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .expressiveClickable(
                    interaction = interaction,
                    onClick = onClick,
                    restRadius = shapes.card,
                    pressRadius = shapes.cardMorph,
                    color = c.surfaceHigh,
                ),
            contentScale = ContentScale.Crop,
        )
        Text(
            game.name,
            style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
}

@Composable
private fun SearchResultRow(
    result: ChannelSearchResult,
    snackbar: SnackbarHostState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 0.dp,
                pressRadius = 0.dp,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // The search result carries a profile image, not a stream still, so it
        // reads best as a round avatar rather than a 16:9 thumbnail.
        SearchAvatar(displayName = result.display_name, imageUrl = result.thumbnail_url.takeIf { it.isNotBlank() })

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

        // No viewer count on the search model, so live results get a bare LIVE
        // pill rather than LivePill's trailing-count form.
        if (result.is_live) LivePill(pulse = false)

        // Follow in PureTV, or what can be done about an existing follow (see
        // rememberFollowControl); absent until the follow state is known.
        rememberFollowControl(
            broadcasterId = result.id,
            login = result.broadcaster_login,
            displayName = result.display_name,
            avatarUrl = result.thumbnail_url,
            checkOnShow = false,
            snackbar = snackbar,
        )?.let { FollowIconButton(it) }
    }
}

@Composable
private fun SearchAvatar(displayName: String, imageUrl: String?, size: Dp = 48.dp) {
    val c = PureTvTheme.colors
    if (!imageUrl.isNullOrBlank()) {
        AsyncImage(
            model = imageUrl,
            contentDescription = displayName,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape).background(c.surfaceHigh),
        )
    } else {
        Box(
            modifier = Modifier.size(size).clip(CircleShape).background(c.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                displayName.take(1).uppercase(),
                style = MaterialTheme.typography.labelLarge,
                color = c.onPrimaryContainer,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun RecentSearches(recent: List<String>, onPick: (String) -> Unit, onClear: () -> Unit) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr(Str.RecentSearches), style = MaterialTheme.typography.titleMedium, color = c.onSurface)
            ExpressiveButton(tr(Str.Clear), onClear, style = ExpressiveButtonStyle.Text, size = ExpressiveButtonSize.Small)
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(shapes.cardShape)
                .background(c.surfaceLow),
        ) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(recent, key = { it }) { term ->
                    val interaction = remember(term) { MutableInteractionSource() }
                    Text(
                        term,
                        style = MaterialTheme.typography.bodyLarge,
                        color = c.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(interactionSource = interaction, indication = null) { onPick(term) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }
}

private enum class SearchPhase { Error, Loading, Idle, NoResults, Results }
