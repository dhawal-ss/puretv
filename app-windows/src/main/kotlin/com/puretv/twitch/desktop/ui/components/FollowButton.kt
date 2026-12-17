package com.puretv.twitch.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.puretv.twitch.core.follows.ChannelFollow
import com.puretv.twitch.core.follows.FollowKind
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.follows.LocalFollow
import com.puretv.twitch.core.follows.channel
import com.puretv.twitch.core.follows.holds
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import com.puretv.twitch.desktop.platform.openInBrowser
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.popIn
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.koin.core.Koin

/**
 * One channel's follow button: how it is followed ([state]), a short confirmation to
 * show for a few seconds after a tap ([message]), and what the button can do.
 */
@Stable
class FollowControl(
    val displayName: String,
    val state: ChannelFollow,
    val message: String?,
    val follow: () -> Unit,
    val unfollow: () -> Unit,
    val openOnTwitch: () -> Unit,
)

/**
 * The follow state of one channel, for its buttons. A PureTV follow is saved on this
 * computer at once and works signed out. Twitch's own follow is asked about only while
 * signed in, and can only be changed on twitch.tv: the button opens the channel there,
 * and when this window gets focus back it asks Twitch again.
 *
 * Null while the channel is not known yet (blank [login]) and on the viewer's own
 * channel; callers show a disabled button for the first.
 */
@Composable
fun rememberFollowControl(
    koin: Koin,
    broadcasterId: String,
    login: String,
    displayName: String,
    avatarUrl: String = "",
): FollowControl? {
    val status = remember { koin.get<FollowStatus>() }
    val settingsStore = remember { koin.get<DesktopSettingsStore>() }
    val loggedIn by settingsStore.loggedInState.collectAsState()
    val userId = if (loggedIn) settingsStore.sessionUserId.orEmpty() else ""
    val snapshot by status.state.collectAsState()
    val local by (status.local?.follows ?: NO_LOCAL_FOLLOWS).collectAsState()
    val scope = rememberCoroutineScope()
    var message by remember(broadcasterId) { mutableStateOf<String?>(null) }

    LaunchedEffect(message) {
        if (message != null) {
            delay(CONFIRMATION_MS)
            message = null
        }
    }
    LaunchedEffect(userId, broadcasterId) {
        if (userId.isNotBlank() && broadcasterId.isNotBlank()) status.check(userId, broadcasterId)
    }

    // Back from twitch.tv: armed before the browser opens, and checked once this window
    // has lost focus to the browser and then got it back. Firing on the first focused
    // value instead could run before the browser takes focus, find nothing changed,
    // and miss the real return.
    val focused = LocalWindowInfo.current.isWindowFocused
    var awaitingReturn by remember(broadcasterId) { mutableStateOf(false) }
    var leftWindow by remember(broadcasterId) { mutableStateOf(false) }
    LaunchedEffect(focused, awaitingReturn) {
        if (!awaitingReturn) return@LaunchedEffect
        if (!focused) {
            leftWindow = true
        } else if (leftWindow) {
            awaitingReturn = false
            leftWindow = false
            if (userId.isNotBlank() && broadcasterId.isNotBlank()) {
                scope.launch {
                    val result = status.recheckAfterVisit(userId, broadcasterId, login)
                    if (result.changed) {
                        message = tr(if (result.after == true) Str.FollowNowOnTwitch else Str.UnfollowedOnTwitch, "name" to displayName)
                    }
                }
            }
        }
    }

    if (login.isBlank() || (userId.isNotBlank() && broadcasterId == userId)) return null

    val state = snapshot.takeIf { userId.isNotBlank() && it.userId == userId }?.channel(broadcasterId, login, local)
        ?: ChannelFollow(twitch = null, local = local.holds(broadcasterId, login))
    // The same control while nothing it shows or acts on changes. Built fresh on every
    // call, it kept every bar holding a follow button from skipping, so the stream's top
    // bar recomposed whenever its screen did.
    return remember(displayName, state, message, broadcasterId, login, avatarUrl, userId) { FollowControl(
        displayName = displayName,
        state = state,
        message = message,
        follow = {
            scope.launch {
                status.followLocally(LocalFollow(broadcasterId, login.lowercase(), displayName, avatarUrl, System.currentTimeMillis()))
                message = FollowStatus.FOLLOWED_IN_PURETV
            }
        },
        unfollow = {
            scope.launch {
                status.unfollowLocally(broadcasterId, login)
                message = tr(Str.UnfollowedName, "name" to displayName)
            }
        },
        openOnTwitch = {
            awaitingReturn = true
            leftWindow = false
            if (!openInBrowser(FollowStatus.channelUrl(login))) {
                awaitingReturn = false
                message = tr(Str.CouldNotOpenTwitch)
            } else if (state.kind == FollowKind.TWITCH) {
                // Said here too, for the stream header, which opens twitch.tv without the menu.
                message = tr(Str.UnfollowOnTwitchOpened)
            }
        },
    ) }
}

/**
 * The follow button. Not followed: "Follow" saves a PureTV follow. Followed: with
 * [menus], a tap opens a small menu of what can be done from here; without (beside a
 * video, where a menu would fall under the native video surface), a PureTV follow is
 * removed directly and a Twitch follow opens twitch.tv. A null [control] (channel not
 * loaded yet) shows a disabled "Follow".
 */
@Composable
fun FollowButton(
    control: FollowControl?,
    modifier: Modifier = Modifier,
    size: ExpressiveButtonSize = ExpressiveButtonSize.Medium,
    notFollowedStyle: ExpressiveButtonStyle = ExpressiveButtonStyle.Outlined,
    iconOnly: Boolean = false,
    menus: Boolean = true,
) {
    var menu by remember { mutableStateOf(false) }
    val kind = control?.state?.kind ?: FollowKind.NONE
    val following = kind != FollowKind.NONE
    val onClick: () -> Unit = {
        when {
            control == null -> Unit
            !following -> control.follow()
            menus -> menu = true
            kind == FollowKind.PURETV -> control.unfollow()
            else -> control.openOnTwitch()
        }
    }
    // "Following" for both kinds: the bars were sized for it, and the menu and the
    // content description say which kind it is.
    val label = tr(if (following) Str.FollowButtonFollowing else Str.Follow)
    Box(modifier) {
        if (iconOnly) {
            ExpressiveIconButton(
                icon = if (following) ExpressiveIcons.Check else ExpressiveIcons.Add,
                contentDescription = describe(control, kind, menus),
                onClick = onClick,
                style = if (following) ExpressiveButtonStyle.Tonal else notFollowedStyle,
                enabled = control != null,
            )
        } else {
            ExpressiveButton(
                text = label,
                onClick = onClick,
                // "Follow" → "Following" widens the pill; ExpressiveButton eases its own width.
                modifier = Modifier.semantics { contentDescription = describe(control, kind, menus) },
                style = if (following) ExpressiveButtonStyle.Tonal else notFollowedStyle,
                size = size,
                icon = if (following) ExpressiveIcons.Check else ExpressiveIcons.Add,
                enabled = control != null,
            )
        }
        if (menu && control != null && following) {
            FollowMenu(control, onDismiss = { menu = false })
        }
    }
}

/** What the button does, for screen readers and the icon-only button. */
private fun describe(control: FollowControl?, kind: FollowKind, menus: Boolean): String {
    val name = control?.displayName.orEmpty()
    return when (kind) {
        FollowKind.NONE -> tr(Str.FollowName, "name" to name).trim()
        FollowKind.PURETV -> tr(if (menus) Str.FollowingInPureTvName else Str.FollowingInPureTvNameUnfollow, "name" to name)
        FollowKind.TWITCH -> tr(if (menus) Str.FollowingOnTwitchName else Str.FollowingOnTwitchNameUnfollow, "name" to name)
    }
}

/**
 * What a followed channel's button offers. A PureTV follow can be removed here, or made
 * on Twitch too. A Twitch follow can only be removed on Twitch, which the menu says
 * before offering the trip.
 */
@Composable
private fun FollowMenu(control: FollowControl, onDismiss: () -> Unit) {
    val c = PureTvTheme.colors
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val provider = remember(gap) { BelowAnchor(gap) }
    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        Column(
            modifier = Modifier
                .width(MENU_WIDTH)
                .popIn()
                .background(c.surfaceHighest, PureTvTheme.shapes.cardShape)
                .padding(6.dp),
        ) {
            when (control.state.kind) {
                FollowKind.NONE -> Unit
                FollowKind.PURETV -> {
                    MenuRow(tr(Str.Unfollow), ExpressiveIcons.Close) {
                        onDismiss()
                        control.unfollow()
                    }
                    MenuRow(tr(Str.FollowOnTwitchToo), ExpressiveIcons.OpenInNew) {
                        onDismiss()
                        control.openOnTwitch()
                    }
                }
                FollowKind.TWITCH -> {
                    Text(
                        FollowStatus.twitchExplanation(control.displayName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                    MenuRow(tr(Str.UnfollowOnTwitch), ExpressiveIcons.OpenInNew) {
                        onDismiss()
                        control.openOnTwitch()
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 12.dp,
                hoverRadius = 8.dp,
                color = Color.Transparent,
                hoverColor = c.surfaceHigh,
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = c.onSurface, maxLines = 1)
    }
}

/** Under the button, left edges lined up, kept inside the window. */
private class BelowAnchor(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = anchorBounds.left.coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val below = anchorBounds.bottom + gap
        val y = if (below + popupContentSize.height <= windowSize.height) below else (anchorBounds.top - gap - popupContentSize.height)
        return IntOffset(x, y.coerceAtLeast(0))
    }
}

private val MENU_WIDTH = 300.dp

private const val CONFIRMATION_MS = 3_500L

private val NO_LOCAL_FOLLOWS = MutableStateFlow(emptyList<LocalFollow>())
