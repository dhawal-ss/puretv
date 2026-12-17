package com.puretv.twitch.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.follows.FollowRow
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.ui.FollowedRailState
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType

/**
 * The followed "Live now" rail rendered inside NavigationRail, expanded state only.
 * [onOpenChannel] opens a channel page and [onOpenStream] a live channel's stream: a
 * live row plays, as on Twitch, and an offline one shows the channel.
 * [onSignIn] switches the shell to the Account tab.
 *
 * The parent already supplies the section's top padding and paints the
 * surfaceContainer ground this sits on, so every row here only owns its own
 * horizontal padding and hover fill.
 *
 * Right-clicking a row turns that channel's go-live alerts on or off
 * ([alertLogins] holds the lowercased logins with the bell on, shown as a small bell).
 */
@Composable
fun FollowedRail(
    state: FollowedRailState,
    onToggleOffline: () -> Unit,
    onOpenChannel: (String) -> Unit,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenStream: (String) -> Unit = onOpenChannel,
    alertLogins: Set<String> = emptySet(),
    onToggleAlerts: ((String) -> Unit)? = null,
) {
    @Composable
    fun RailEntry(row: FollowRow) {
        val alerts = row.login.lowercase() in alertLogins
        if (onToggleAlerts == null) {
            FollowRowItem(row, alerts, onClick = { if (row.isLive) onOpenStream(row.login) else onOpenChannel(row.login) })
            return
        }
        ContextMenuArea(
            items = {
                listOf(ContextMenuItem(tr(if (alerts) Str.AlertsTurnOff else Str.AlertsTurnOn)) { onToggleAlerts(row.login) })
            },
        ) {
            FollowRowItem(row, alerts, onClick = { if (row.isLive) onOpenStream(row.login) else onOpenChannel(row.login) })
        }
    }
    val c = PureTvTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        if (!state.isLoggedIn) {
            Text(tr(Str.LiveNow).uppercase(), style = PureTvType.kicker, color = c.onSurfaceVariant, modifier = Modifier.padding(horizontal = 26.dp))
            Spacer(Modifier.height(10.dp))
            SignInPrompt(onSignIn)
            return@Column
        }

        Text(tr(Str.LiveNow).uppercase(), style = PureTvType.kicker, color = c.onSurfaceVariant, modifier = Modifier.padding(horizontal = 26.dp))
        Spacer(Modifier.height(10.dp))

        // Explicit loading bar while the first load (cold start OR just-signed-in) is in flight.
        // isLoading is only true when there's no data yet, so this never flashes on the 60s poll
        // refresh once the list is populated.
        // It folds away when the list lands instead of yanking the list up 10dp in one frame.
        // (The rail sits beside the video, never over it, so its own height may animate.)
        AnimatedReveal(Unit.takeIf { state.isLoading }) {
            Column {
                LinearProgressIndicator(
                    color = c.primary,
                    trackColor = c.outlineVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp).height(2.dp),
                )
                Spacer(Modifier.height(8.dp))
            }
        }

        // LazyColumn (not Column+verticalScroll): only on-screen rows compose, so a power
        // user with hundreds of live/offline follows no longer measures+composes them all at
        // once when the rail or the Offline section expands. Bounded height comes from the
        // parent's Modifier.weight(1f), so this is a safe virtualization swap.
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp)) {
            val noData = state.live.isEmpty() && state.offline.isEmpty()
            when {
                // Distinguish first-load-in-flight and load-failure from a genuinely
                // empty follow list, so neither is mistaken for "nobody's live".
                // Keyed, so the skeleton fades out as the rows (or a message) fade in.
                state.isLoading && noData -> item(key = "loading") {
                    LoadingSkeleton(Modifier.animateItem(fadeInSpec = null, placementSpec = null, fadeOutSpec = PureTvMotion.itemFadeOut()))
                }
                state.errored && noData -> item(key = "error") {
                    Text(
                        tr(Str.FollowsLoadFailed),
                        color = c.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .animateItem(PureTvMotion.itemFadeIn(), PureTvMotion.itemPlacement(), PureTvMotion.itemFadeOut())
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
                state.live.isEmpty() -> item(key = "none_live") {
                    Text(
                        tr(Str.NoFollowedLive),
                        color = c.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .animateItem(PureTvMotion.itemFadeIn(), PureTvMotion.itemPlacement(), PureTvMotion.itemFadeOut())
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
                // Keyed by login (live + offline are disjoint, so keys stay unique across both).
                else -> items(state.live, key = { it.login }) { Box(Modifier.animateItem(PureTvMotion.itemFadeIn(), PureTvMotion.itemPlacement(), PureTvMotion.itemFadeOut())) { RailEntry(it) } }
            }

            if (state.offline.isNotEmpty()) {
                item(key = "offline_toggle") { OfflineToggleRow(expanded = state.offlineExpanded, count = state.offline.size, onClick = onToggleOffline) }
                if (state.offlineExpanded) {
                    items(state.offline, key = { it.login }) { Box(Modifier.animateItem(PureTvMotion.itemFadeIn(), PureTvMotion.itemPlacement(), PureTvMotion.itemFadeOut())) { RailEntry(it) } }
                }
            }
        }
    }
}

/** Sign-in nudge shown in place of the list when nobody is logged in. */
@Composable
private fun SignInPrompt(onSignIn: () -> Unit) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val ink by animateColorAsState(if (hovered) c.onPrimaryContainer else c.primary, PureTvMotion.effectsFast(), label = "signInInk")
    Text(
        tr(Str.SignInToSeeLive),
        style = MaterialTheme.typography.bodyMedium,
        color = ink,
        modifier = Modifier
            .fillMaxWidth()
            .hoverable(interaction)
            .handCursor()
            .clickable(interactionSource = interaction, indication = null, onClick = onSignIn)
            .padding(horizontal = 26.dp, vertical = 6.dp),
    )
}

/** The rail is 236dp wide plus the 8dp gutter; a context menu must not reach past it. */
private const val RAIL_MENU_LIMIT = 244

/** One live/offline row: a pill that squares off to [PureTvTheme.shapes.pillMorph] on hover. */
@Composable
private fun FollowRowItem(row: FollowRow, alerts: Boolean, onClick: () -> Unit) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .prewarmStreamOnHover(row.login, live = row.isLive)
            // The menu stays inside the rail: past it is the native video surface.
            .channelWindowMenu(row.login, row.isLive, keepLeftOf = RAIL_MENU_LIMIT)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = shapes.pill,
                hoverRadius = shapes.pillMorph,
                hoverColor = c.surfaceHigh,
                pressScale = PureTvMotion.CardPressScale,
            )
            .padding(horizontal = 14.dp)
            .height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val avatar = row.avatarUrl
        if (avatar.isNullOrBlank()) {
            Box(
                modifier = Modifier.size(28.dp).clip(CircleShape).background(c.primary),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    row.displayName.take(1).uppercase().ifEmpty { "?" },
                    style = PureTvType.dataSmall,
                    color = c.surfaceLowest,
                    fontWeight = FontWeight.Bold,
                )
            }
        } else {
            SoftImage(
                url = avatar,
                contentDescription = row.displayName,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(28.dp).clip(CircleShape),
            )
        }

        Column(Modifier.weight(1f)) {
            Text(
                row.displayName,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = c.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.isLive && row.gameName.isNotBlank()) {
                Text(
                    row.gameName,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (alerts) {
            Icon(ExpressiveIcons.NotifyOn, contentDescription = tr(Str.AlertsOnDesc), tint = c.primary, modifier = Modifier.size(14.dp))
        }

        if (row.isLive) {
            // The 60s poll moves the count: it rolls to the new figure instead of snapping.
            AnimatedCountText(formatViewerCount(row.viewerCount), style = PureTvType.dataSmall, color = c.onSurfaceVariant, rank = row.viewerCount.toLong())
        }
    }
}

/** The "Offline (N)" expand/collapse row, styled as the same pill as a follow row. */
@Composable
private fun OfflineToggleRow(expanded: Boolean, count: Int, onClick: () -> Unit) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = shapes.pill,
                hoverRadius = shapes.pillMorph,
                hoverColor = c.surfaceHigh,
            )
            .padding(horizontal = 14.dp)
            .height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (expanded) ExpressiveIcons.ExpandLess else ExpressiveIcons.ExpandMore,
            contentDescription = null,
            tint = c.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Text(tr(Str.OfflineCount, "count" to count), style
 = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
    }
}

/**
 * Placeholder rows shown while the first load is in flight, so the rail visibly reads
 * as "working" rather than empty. Same shimmer as every other loading state.
 */
@Composable
private fun LoadingSkeleton(modifier: Modifier = Modifier, rows: Int = 5) {
    Column(modifier) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Skeleton(Modifier.size(28.dp).clip(CircleShape))
                Skeleton(Modifier.weight(1f).height(10.dp).clip(PureTvTheme.shapes.smShape))
            }
        }
    }
}
