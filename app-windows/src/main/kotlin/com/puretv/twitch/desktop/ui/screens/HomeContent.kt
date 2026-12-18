package com.puretv.twitch.desktop.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.stream.dropsEnabled
import com.puretv.twitch.core.playback.FlipOrigin
import com.puretv.twitch.core.vod.WatchProgress
import com.puretv.twitch.desktop.data.WatchProgressStore
import com.puretv.twitch.desktop.ui.FollowCardState
import com.puretv.twitch.desktop.ui.HomeViewModel
import com.puretv.twitch.desktop.ui.VodLaunch
import com.puretv.twitch.desktop.ui.components.AnimatedCountText
import com.puretv.twitch.desktop.ui.components.AnimatedReveal
import com.puretv.twitch.desktop.ui.components.Avatar
import com.puretv.twitch.desktop.ui.components.CoverImage
import com.puretv.twitch.desktop.ui.components.EditorialEmptyState
import com.puretv.twitch.desktop.ui.components.ExpressiveButton
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonSize
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.desktop.ui.components.ExpressiveCard
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.ExpressivePanel
import com.puretv.twitch.desktop.ui.components.FollowButton
import com.puretv.twitch.desktop.ui.components.FollowControl
import com.puretv.twitch.desktop.ui.components.DropsPill
import com.puretv.twitch.desktop.ui.components.LivePill
import com.puretv.twitch.desktop.ui.components.SectionHeading
import com.puretv.twitch.desktop.ui.components.ShieldPill
import com.puretv.twitch.desktop.ui.components.SplitButton
import com.puretv.twitch.desktop.ui.components.StreamCardSkeleton
import com.puretv.twitch.desktop.ui.components.channelWindowMenu
import com.puretv.twitch.desktop.ui.components.expressiveClickable
import com.puretv.twitch.desktop.ui.components.formatViewerCount
import com.puretv.twitch.desktop.ui.components.handCursor
import com.puretv.twitch.desktop.ui.components.liveThumbnailUrl
import com.puretv.twitch.desktop.ui.components.prewarmStreamOnHover
import com.puretv.twitch.desktop.ui.components.rememberFollowControl
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import com.puretv.twitch.desktop.ui.theme.StaggerLedger
import com.puretv.twitch.desktop.ui.theme.staggerIn
import org.koin.core.Koin

/**
 * Home in the Material 3 Expressive language, one scroll container throughout:
 *
 *  1. [HomeHero] spotlights the one most relevant live stream: the first followed
 *     channel that's live, else the top live stream. Skipped when nothing is live,
 *     never invented.
 *  2. "Continue watching": a row of resume cards that tapers width by index (400 /
 *     250 / 150 / 88dp), the mockup's signature move, each carrying its own
 *     progress bar.
 *  3. "From channels you follow": the local follow list has no destination screen
 *     of its own in this app (unlike the mockup, which gives it one), so it keeps
 *     living here, restyled to the same card language as "Live now".
 *  4. "Live now": a grid of [StreamGridCard]s, as many columns as the window fits.
 *
 * Signed out, the same page fills from the public directory (anonymous GQL in
 * core), with a gentle [SignInPrompt] where follows would come from and a
 * "Popular categories" shelf, since a viewer with no follows needs a way in.
 *
 * Everything lives in ONE [LazyVerticalGrid] (adaptive columns, at least 280dp each) rather than a
 * LazyColumn wrapping a nested LazyVerticalGrid: a full-span `item` carries the
 * hero, each heading and the continue-watching shelf, while the stream cards are
 * ordinary grid cells. That keeps the whole page one scroll container that stays
 * cheap with hundreds of streams, since only the grid cells on screen compose.
 */
@Composable
fun HomeContent(
    koin: Koin,
    // Held by App for the window's lifetime, with the grid's scroll and the entrance ledger, so
    // coming back to Home is instant: same cards, same scroll position, no second cascade.
    viewModel: HomeViewModel,
    gridState: LazyGridState,
    stagger: StaggerLedger,
    onOpenChannel: (String) -> Unit,
    // Live cards and the hero play the stream; offline cards, avatars and names open the channel.
    onOpenStream: (String) -> Unit,
    onResumeVod: (VodLaunch) -> Unit,
    onOpenCategory: (gameId: String, gameName: String) -> Unit,
    onOpenBrowse: () -> Unit,
    onSignIn: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    // Each visit: refresh underneath if what is shown is over a minute old.
    LaunchedEffect(viewModel) { viewModel.refreshIfStale() }

    val flipOrigin = remember { koin.get<FlipOrigin>() }
    val watchStore = remember { koin.get<WatchProgressStore>() }
    val progressMap by watchStore.progress.collectAsState()
    val continueItems = remember(progressMap) { watchStore.continueWatching() }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = STREAM_CARD_MIN_WIDTH),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 32.dp, end = 32.dp, top = 36.dp, bottom = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Every section is keyed and animated as a lazy item, so loading → content is a
        // cross-fade: the skeletons fade out where they stood while the sections fade in,
        // and a shelf that turns up later (continue watching, follows) eases the rest down
        // instead of shoving it.
        when {
            state.isLoading -> {
                item(key = "loading_heading", span = { GridItemSpan(maxLineSpan) }) {
                    SectionHeading(title = tr(Str.LiveNow), modifier = Modifier.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = PureTvMotion.itemFadeOut()))
                }
                gridItems(List(8) { it }, key = { "skeleton_$it" }) {
                    StreamCardSkeleton(Modifier.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = PureTvMotion.itemFadeOut()))
                }
            }

            else -> {
                val hero = featuredStream(state.following, state.topStreams)
                if (hero != null) {
                    item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                        // A new spotlight (a follow went live, the top stream changed) cross-fades
                        // in place rather than swapping under the cursor.
                        AnimatedContent(
                            targetState = hero,
                            contentKey = { it.login },
                            transitionSpec = { PureTvMotion.contentSwap() },
                            label = "homeHero",
                            modifier = sectionMotion(),
                        ) { shown ->
                            // The same follow state the channel page and stream header use.
                            val follow = rememberFollowControl(koin, shown.userId, shown.login, shown.userName)
                            HomeHero(
                                hero = shown,
                                follow = follow,
                                onWatch = {
                                    flipOrigin.record(emptyList()) // flips use the live follows
                                    onOpenStream(shown.login)
                                },
                                onOpenChannel = { onOpenChannel(shown.login) },
                            )
                        }
                    }
                }

                if (continueItems.isNotEmpty()) {
                    item(key = "continue", span = { GridItemSpan(maxLineSpan) }) {
                        Column(sectionMotion().padding(top = 20.dp)) {
                            SectionHeading(title = tr(Str.ContinueWatching))
                            Spacer(Modifier.height(16.dp))
                            LazyRow(
                                modifier = Modifier.fillMaxWidth().height(200.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                itemsIndexed(continueItems, key = { _, p -> p.vodId }) { index, p ->
                                    ContinueWatchingCard(
                                        progress = p,
                                        width = continueCardWidth(index),
                                        onClick = { onResumeVod(VodLaunch(p.vodId, p.channelLogin, p.title, p.thumbnailUrl)) },
                                        onRemove = { watchStore.remove(p.vodId) },
                                        // Removing a card fades it out while the rest slide over.
                                        modifier = Modifier.animateItem(PureTvMotion.itemFadeIn(), PureTvMotion.itemPlacement(), PureTvMotion.itemFadeOut()),
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.following.isNotEmpty()) {
                    item(key = "following", span = { GridItemSpan(maxLineSpan) }) {
                        Column(sectionMotion().padding(top = 20.dp)) {
                            SectionHeading(title = tr(Str.HomeFromFollows))
                            Spacer(Modifier.height(16.dp))
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                items(state.following, key = { "fav_${it.login}" }) { ch ->
                                    StreamGridCard(
                                        channelName = ch.displayName,
                                        avatarUrl = ch.avatarUrl.takeIf { it.isNotBlank() },
                                        isLive = ch.isLive,
                                        thumbnailUrl = if (ch.isLive) sizedThumbUrl(ch.thumbnailUrl, 440, 248) else null,
                                        viewerCount = ch.viewerCount,
                                        game = ch.gameName,
                                        title = ch.title,
                                        onClick = {
                                            flipOrigin.record(emptyList()) // flips use the live follows
                                            if (ch.isLive) onOpenStream(ch.login) else onOpenChannel(ch.login)
                                        },
                                        onOpenChannel = { onOpenChannel(ch.login) },
                                        dropsEnabled = ch.dropsEnabled,
                                        modifier = Modifier
                                            .animateItem(PureTvMotion.itemFadeIn(), PureTvMotion.itemPlacement(), PureTvMotion.itemFadeOut())
                                            .width(240.dp).prewarmStreamOnHover(ch.login, live = ch.isLive).channelWindowMenu(ch.login, ch.isLive),
                                    )
                                }
                            }
                        }
                    }
                }

                // Signed out, Home still fills from the public directory; the
                // one thing missing is the viewer's own follows, so ask gently.
                if (!state.isLoggedIn) {
                    item(key = "sign_in", span = { GridItemSpan(maxLineSpan) }) {
                        SignInPrompt(onSignIn = onSignIn, modifier = sectionMotion().padding(top = 20.dp))
                    }
                }

                if (!state.isLoggedIn && state.topGames.isNotEmpty()) {
                    item(key = "games", span = { GridItemSpan(maxLineSpan) }) {
                        Column(sectionMotion().padding(top = 20.dp)) {
                            SectionHeading(title = tr(Str.HomePopularCategories), actionLabel = tr(Str.SeeAll), onAction = onOpenBrowse)
                            Spacer(Modifier.height(16.dp))
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                items(state.topGames, key = { "game_${it.id}" }) { game ->
                                    GameTile(
                                        name = game.name,
                                        boxArtUrl = game.boxArtUrl,
                                        onClick = { onOpenCategory(game.id, game.name) },
                                        gameId = game.id,
                                        modifier = Modifier.width(150.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.topStreams.isNotEmpty()) {
                    item(key = "live_heading", span = { GridItemSpan(maxLineSpan) }) {
                        SectionHeading(title = tr(Str.LiveNow), modifier = sectionMotion().padding(top = 20.dp))
                    }
                    gridItemsIndexed(state.topStreams, key = { _, it -> "live_${it.id}" }) { index, stream ->
                        StreamGridCard(
                            channelName = stream.userName,
                            avatarUrl = null,
                            isLive = true,
                            thumbnailUrl = sizedThumbUrl(stream.thumbnailUrl, 440, 248),
                            viewerCount = stream.viewerCount,
                            game = stream.gameName,
                            title = stream.title,
                            onClick = {
                                // PageUp/PageDown in the player flip through this row.
                                flipOrigin.record(state.topStreams.map { it.userLogin })
                                onOpenStream(stream.userLogin)
                            },
                            onOpenChannel = { onOpenChannel(stream.userLogin) },
                            dropsEnabled = stream.dropsEnabled,
                            // staggerIn owns the entrance; the item's own fade-in would fade it twice.
                            modifier = Modifier.animateItem(fadeInSpec = null, placementSpec = PureTvMotion.itemPlacement(), fadeOutSpec = PureTvMotion.itemFadeOut())
                                .staggerIn(index, stream.id, stagger).prewarmStreamOnHover(stream.userLogin).channelWindowMenu(stream.userLogin, true),
                        )
                    }
                } else if (state.following.isEmpty()) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        Box(sectionMotion()) {
                            when {
                                state.isLoggedIn -> EditorialEmptyState(
                                    kicker = tr(Str.NothingLive),
                                    title = tr(Str.NoLiveStreams),
                                    message = tr(Str.HomeSessionMayHaveExpired),
                                )
                                state.loadFailed -> EditorialEmptyState(
                                    kicker = tr(Str.LiveNow),
                                    title = tr(Str.HomeLoadFailed),
                                    message = tr(Str.CheckConnectionTryAgain),
                                    actionLabel = tr(Str.Retry),
                                    onAction = { viewModel.refresh() },
                                )
                                else -> EditorialEmptyState(
                                    kicker = tr(Str.NothingLive),
                                    title = tr(Str.NoLiveStreams),
                                    message = tr(Str.CheckBackSoon),
                                    actionLabel = tr(Str.Refresh),
                                    onAction = { viewModel.refresh() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A full-width Home section: fades in when it arrives after the first layout, and eases when others push it. */
private fun LazyGridItemScope.sectionMotion(): Modifier =
    Modifier.animateItem(PureTvMotion.itemFadeIn(), PureTvMotion.itemPlacement(), PureTvMotion.itemFadeOut())

/**
 * The signed-out nudge: one slim panel, copy on the left and a Sign in button
 * on the right, so it reads as an offer rather than a gate. Everything else
 * on Home works without an account.
 */
@Composable
private fun SignInPrompt(onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    ExpressivePanel(modifier = modifier.fillMaxWidth(), padding = 24.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f)) {
                Text(tr(Str.HomeSignInTitle), style = MaterialTheme.typography.titleLarge, color = c.onSurface)
                Spacer(Modifier.height(6.dp))
                Text(
                    tr(Str.HomeSignInHint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
            }
            ExpressiveButton(
                text = tr(Str.SignIn),
                onClick = onSignIn,
                style = ExpressiveButtonStyle.Filled,
                size = ExpressiveButtonSize.Medium,
            )
        }
    }
}

/** The single stream to spotlight in the hero, with its display copy resolved. */
private data class Featured(
    val login: String,
    // Real Twitch channel id: the follow button asks Twitch about it and saves it
    // with a PureTV follow.
    val userId: String,
    val userName: String,
    val title: String,
    val gameName: String,
    val viewerCount: Int,
    val imageUrl: String?,
    val followed: Boolean,
)

/** Prefer the first followed channel that's live; else the top live stream. */
private fun featuredStream(following: List<FollowCardState>, top: List<StreamInfo>): Featured? {
    following.firstOrNull { it.isLive }?.let { f ->
        return Featured(
            login = f.login,
            userId = f.userId,
            userName = f.displayName,
            title = f.title.ifBlank { f.displayName },
            gameName = f.gameName,
            viewerCount = f.viewerCount,
            imageUrl = sizedThumbUrl(f.thumbnailUrl, 1280, 720),
            followed = true,
        )
    }
    top.firstOrNull()?.let { s ->
        return Featured(
            login = s.userLogin,
            userId = s.userId,
            userName = s.userName,
            title = s.title.ifBlank { s.userName },
            gameName = s.gameName,
            viewerCount = s.viewerCount,
            imageUrl = sizedThumbUrl(s.thumbnailUrl, 1280, 720),
            followed = false,
        )
    }
    return null
}

/**
 * 340dp full-bleed art with a horizontal scrim (readable text needs less than
 * two thirds of the width), status pills, the display title, a mono meta line,
 * then Watch now (a [SplitButton], since the caret is a placeholder for a
 * future quality/source picker) beside a live Follow/Following toggle.
 */
@Composable
private fun HomeHero(
    hero: Featured,
    follow: FollowControl?,
    onWatch: () -> Unit,
    onOpenChannel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    // The height follows the copy rather than being pinned. A long stream title
    // wraps to a second line at narrower window widths, and against a fixed height
    // that pushed the buttons out through the bottom edge of the card.
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 340.dp)
            .clip(shapes.heroShape),
    ) {
        CoverImage(hero.imageUrl, hero.userName, hero.title, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(c.heroScrim))
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.64f)
                .padding(40.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LivePill(pulse = true)
                ShieldPill(tr(Str.AdsBlocked))
                Text(
                    tr(if (hero.followed) Str.HomeFromAFollow else Str.LiveNow).uppercase(),
                    style = PureTvType.kicker,
                    color = c.onSurface.copy(alpha = 0.72f),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                hero.title,
                style = MaterialTheme.typography.displayLarge,
                color = c.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    hero.userName,
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.channelLink(onOpenChannel),
                )
                if (hero.gameName.isNotBlank()) {
                    Text("·", color = c.onSurface.copy(alpha = 0.5f))
                    Text(
                        hero.gameName,
                        style = MaterialTheme.typography.bodyLarge,
                        color = c.onSurface.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text("·", color = c.onSurface.copy(alpha = 0.5f))
                AnimatedCountText(
                    trn(Str.WatchingCount, hero.viewerCount, "count" to formatViewerCount(hero.viewerCount)),
                    style = PureTvType.data,
                    color = c.onSurface.copy(alpha = 0.82f),
                    rank = hero.viewerCount.toLong(),
                )
            }
            Spacer(Modifier.height(28.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SplitButton(
                    text = tr(Str.WatchNow),
                    icon = ExpressiveIcons.Play,
                    onClick = onWatch,
                    trailingIcon = ExpressiveIcons.ExpandMore,
                    onTrailingClick = onWatch,
                )
                FollowButton(follow, size = ExpressiveButtonSize.XLarge)
            }
            AnimatedReveal(follow?.message) { message ->
                Column {
                    Spacer(Modifier.height(10.dp))
                    Text(message, style = MaterialTheme.typography.bodyMedium, color = c.onSurface.copy(alpha = 0.82f))
                }
            }
        }
    }
}

/**
 * A resume card whose [width] tapers by shelf position (see [continueCardWidth]):
 * the widest carries a title, meta line and progress bar; the narrowest is art
 * and a bare progress sliver. The remove affordance stays on every tier so no
 * entry becomes un-removable just because it scrolled into a thin slot.
 */
@Composable
private fun ContinueWatchingCard(
    progress: WatchProgress,
    width: Dp,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }
    val fraction = (progress.positionMs.toFloat() / progress.durationMs.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val showText = width >= 150.dp
    val showMeta = width >= 250.dp
    val wide = width >= 400.dp
    // The tier width follows the card's place on the shelf; when one is removed the next
    // grows into its slot instead of snapping wider. A tween: it feeds layout.
    val shownWidth by animateDpAsState(width, PureTvMotion.resize(), label = "continueWidth")

    Box(
        modifier
            .width(shownWidth)
            .fillMaxHeight()
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = shapes.card,
                hoverRadius = shapes.cardMorph,
            ),
    ) {
        CoverImage(vodThumbUrl(progress.thumbnailUrl), progress.channelLogin, progress.title, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(c.cardScrim))

        if (showText) {
            Column(Modifier.align(Alignment.BottomStart).padding(if (wide) 20.dp else 16.dp)) {
                Text(
                    progress.title.ifBlank { tr(Str.HistoryUntitledVideo) },
                    style = if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                    color = c.onSurface,
                    maxLines = if (wide) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showMeta) {
                    Spacer(Modifier.height(6.dp))
                    val remaining = (progress.durationMs - progress.positionMs).coerceAtLeast(0)
                    val meta = listOfNotNull(
                        progress.channelLogin.takeIf { it.isNotBlank() },
                        formatTimeLeft(remaining),
                    ).joinToString(" · ")
                    Text(meta, style = PureTvType.data, color = c.onSurface.copy(alpha = 0.7f))
                }
                Spacer(Modifier.height(if (wide) 14.dp else 12.dp))
                ProgressTrack(fraction, Modifier.fillMaxWidth())
            }
        } else {
            ProgressTrack(fraction, Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp))
        }

        val removeSize = if (showText) 26.dp else 20.dp
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(removeSize)
                .clip(CircleShape)
                .background(c.surfaceLowest.copy(alpha = 0.6f)),
        ) {
            Icon(
                Icons.Filled.Close,
                contentDescription = tr(Str.RemoveFromContinue),
                tint = c.onSurface,
                modifier = Modifier.size(if (showText) 15.dp else 12.dp),
            )
        }
    }
}

/** Progress fill in [PureTvTheme.colors.primary] over a translucent track. */
@Composable
private fun ProgressTrack(fraction: Float, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    Box(
        modifier
            .height(6.dp)
            .clip(PureTvTheme.shapes.pillShape)
            .background(c.onSurface.copy(alpha = 0.24f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .clip(PureTvTheme.shapes.pillShape)
                .background(c.primary),
        )
    }
}

/**
 * The "Live now" grid card, also reused for the followed-channels shelf: a 16:9
 * [CoverImage] with a [LivePill] and mono viewer count when live, or a dimmed
 * cover plus centered [Avatar] and an OFFLINE label when not, then the channel
 * row and stream title below the art.
 */
@Composable
private fun StreamGridCard(
    channelName: String,
    avatarUrl: String?,
    isLive: Boolean,
    thumbnailUrl: String?,
    viewerCount: Int,
    game: String,
    title: String,
    onClick: () -> Unit,
    // The avatar and name open the channel page; the rest of the card plays (or, offline, opens) it.
    onOpenChannel: (() -> Unit)? = null,
    dropsEnabled: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    ExpressiveCard(onClick = onClick, modifier = modifier) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(shapes.thumbShape),
            ) {
                if (isLive) {
                    CoverImage(thumbnailUrl, channelName, title, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(c.cardScrim))
                    LivePill(modifier = Modifier.align(Alignment.TopStart).padding(10.dp))
                    if (dropsEnabled) DropsPill(Modifier.align(Alignment.TopEnd).padding(10.dp))
                    Text(
                        formatViewerCount(viewerCount),
                        style = PureTvType.data,
                        color = c.onSurface,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
                    )
                } else {
                    CoverImage(null, channelName, null, Modifier.fillMaxSize().alpha(0.4f))
                    Avatar(channelName, avatarUrl, size = 44, modifier = Modifier.align(Alignment.Center))
                    Text(
                        tr(Str.Offline).uppercase(),
                        style = PureTvType.dataSmall,
                        color = c.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = if (onOpenChannel != null) Modifier.channelLink(onOpenChannel) else Modifier,
            ) {
                Avatar(channelName, avatarUrl, size = 32)
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        channelName,
                        style = MaterialTheme.typography.titleMedium,
                        color = c.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = if (isLive) game else tr(Str.Offline)
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isLive) c.primary else c.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (isLive && title.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Width by shelf position: 400 / 250 / 150dp, then a constant 88dp sliver. */
private fun continueCardWidth(index: Int): Dp = when (index) {
    0 -> 400.dp
    1 -> 250.dp
    2 -> 150.dp
    else -> 88.dp
}

/** "2:41:12 left" past the hour mark, else "41:12 left". */
private fun formatTimeLeft(remainingMs: Long): String {
    val totalSeconds = remainingMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    val time = if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
    return tr(Str.TimeLeft, "time" to time)

}

/** A live stream's preview, kept fresh (see [liveThumbnailUrl]). Null when blank. */
private fun sizedThumbUrl(raw: String, width: Int, height: Int): String? = liveThumbnailUrl(raw, width, height)

/**
 * Fill Twitch's VOD thumbnail template, which uses %{width}/%{height} (percent-brace),
 * distinct from stream/game thumbnails which use {width}/{height} (see [sizedThumbUrl]).
 * Null when blank.
 */
private fun vodThumbUrl(raw: String): String? =
    raw.takeIf { it.isNotBlank() }?.replace("%{width}", "320")?.replace("%{height}", "180")

/**
 * A channel's name or avatar inside a card that plays its stream: a click here opens the
 * channel page instead, as on twitch.tv. It takes the click, so the card underneath does
 * not also start the stream.
 */
private fun Modifier.channelLink(onClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    handCursor().clickable(interactionSource = interaction, indication = null, onClick = onClick)
}
