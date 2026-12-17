package com.puretv.twitch.android.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.puretv.twitch.android.data.SessionManager
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.core.follows.ChannelFollow
import com.puretv.twitch.core.follows.FollowKind
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.follows.LocalFollow
import com.puretv.twitch.core.follows.channel
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.session.SessionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * One channel's follow button: how the viewer follows it, and what each action does.
 *
 * - [follow] saves a PureTV follow on this device right away.
 * - [unfollow] removes a PureTV follow (Twitch follows can't be removed from here).
 * - [openOnTwitch] sends the viewer to the channel on twitch.tv (or the Twitch app),
 *   the only place a Twitch follow can be made or removed; PureTV re-checks when
 *   they come back.
 */
class FollowControl(
    val displayName: String,
    val state: ChannelFollow,
    /** A short confirmation for a few seconds, where there is no snackbar to show it. */
    val message: String?,
    val follow: () -> Unit,
    val unfollow: () -> Unit,
    val openOnTwitch: () -> Unit,
)

/**
 * The follow state of one channel, or null when there should be no button: signed out
 * or the viewer's own channel.
 *
 * Twitch's answer comes from one check when [checkOnShow] (the channel page) or from
 * [FollowListCheck] (lists); PureTV follows come from the device's own list. After a
 * trip to twitch.tv that this button started, only this channel is asked about again
 * when PureTV comes back to the foreground ([FollowStatus.recheckAfterVisit]); other
 * resumes ask nothing. Confirmations go to [snackbar] when given, else to
 * [FollowControl.message].
 */
@Composable
fun rememberFollowControl(
    broadcasterId: String,
    login: String,
    displayName: String,
    avatarUrl: String,
    checkOnShow: Boolean,
    snackbar: SnackbarHostState? = null,
): FollowControl? {
    val session by koinInject<SessionManager>().state.collectAsState()
    val status = koinInject<FollowStatus>()
    val snapshot by status.state.collectAsState()
    val local by (status.local?.follows ?: NO_LOCAL_FOLLOWS).collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val userId = (session as? SessionState.LoggedIn)?.userId.orEmpty()
    // Saveable: the activity can be recreated while the viewer is on twitch.tv.
    var awaitingReturn by rememberSaveable(broadcasterId) { mutableStateOf(false) }
    var message by remember(broadcasterId) { mutableStateOf<String?>(null) }

    fun say(text: String) {
        if (snackbar != null) scope.launch { snackbar.showSnackbar(text, withDismissAction = false) } else message = text
    }

    LaunchedEffect(message) {
        if (message != null) {
            delay(CONFIRMATION_MS)
            message = null
        }
    }
    LaunchedEffect(userId, broadcasterId, checkOnShow) {
        if (checkOnShow && userId.isNotBlank()) status.check(userId, broadcasterId)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!awaitingReturn || userId.isBlank()) return@LifecycleEventEffect
        awaitingReturn = false
        scope.launch {
            val result = status.recheckAfterVisit(userId, broadcasterId, login)
            if (result.changed) {
                say(tr(if (result.after == true) Str.FollowNowOnTwitch else Str.UnfollowedOnTwitch, "name" to displayName))
            }
        }
    }

    if (userId.isBlank() || broadcasterId.isBlank() || broadcasterId == userId) return null

    val openOnTwitch = {
        // Armed before leaving, so the resume on the way back always sees it.
        awaitingReturn = true
        if (!openOnTwitch(context, login)) {
            awaitingReturn = false
            say(tr(Str.CouldNotOpenTwitch))
        }
    }
    return FollowControl(
        displayName = displayName,
        state = snapshot.takeIf { it.userId == userId }?.channel(broadcasterId, login, local)
            ?: ChannelFollow(twitch = null, local = local.any { it.matches(broadcasterId, login) }),
        message = message,
        follow = {
            scope.launch {
                status.followLocally(
                    LocalFollow(broadcasterId, login.lowercase(), displayName, avatarUrl, System.currentTimeMillis()),
                )
                if (snackbar != null) {
                    val result = snackbar.showSnackbar(
                        FollowStatus.FOLLOWED_IN_PURETV,
                        actionLabel = tr(Str.AlsoOnTwitch),
                        duration = SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) openOnTwitch()
                } else {
                    message = FollowStatus.FOLLOWED_IN_PURETV
                }
            }
        },
        unfollow = {
            scope.launch {
                status.unfollowLocally(broadcasterId, login)
                say(tr(Str.UnfollowedName, "name" to displayName))
            }
        },
        openOnTwitch = openOnTwitch,
    )
}

/** Opens the channel on twitch.tv: the Twitch app if installed, else the browser. */
private fun openOnTwitch(context: Context, login: String): Boolean = try {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(FollowStatus.channelUrl(login)))
        .addCategory(Intent.CATEGORY_BROWSABLE)
    context.startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
}

/**
 * Fills in the Twitch follow state of a list of channels (search results) from the
 * cached follow list: one shared request for the page instead of one per row.
 */
@Composable
fun FollowListCheck(broadcasterIds: List<String>) {
    val session by koinInject<SessionManager>().state.collectAsState()
    val status = koinInject<FollowStatus>()
    val userId = (session as? SessionState.LoggedIn)?.userId.orEmpty()
    LaunchedEffect(userId, broadcasterIds) {
        if (userId.isNotBlank()) status.checkAll(userId, broadcasterIds)
    }
}

/**
 * The channel page's full-width follow button. Not followed: "Follow" saves a PureTV
 * follow at once. Followed: "Following" opens a menu with what can be done from here.
 */
@Composable
fun FollowButton(control: FollowControl, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    var menu by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        Box {
            when (control.state.kind) {
                FollowKind.NONE -> ExpressiveButton(
                    text = tr(Str.Follow),
                    onClick = control.follow,
                    style = ExpressiveButtonStyle.Outlined,
                    size = ExpressiveButtonSize.Large,
                    icon = ExpressiveIcons.Add,
                    modifier = Modifier.fillMaxWidth(),
                )
                FollowKind.PURETV, FollowKind.TWITCH -> ExpressiveButton(
                    text = tr(if (control.state.kind == FollowKind.TWITCH) Str.FollowingOnTwitch else Str.FollowButtonFollowing),
                    onClick = { menu = true },
                    style = ExpressiveButtonStyle.Tonal,
                    size = ExpressiveButtonSize.Large,
                    icon = ExpressiveIcons.Check,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            FollowMenu(control, expanded = menu, onDismiss = { menu = false })
        }
        control.message?.let { note ->
            Spacer(Modifier.height(8.dp))
            Text(note, style = MaterialTheme.typography.bodyMedium, color = c.primary)
        }
    }
}

/**
 * The compact follow button for list rows. Hidden until the state is known (a PureTV
 * follow, or Twitch's answer), so a row never offers "Follow" for a channel the
 * viewer already follows on Twitch while the list is loading.
 */
@Composable
fun FollowIconButton(control: FollowControl, modifier: Modifier = Modifier) {
    if (!control.state.known) return
    var menu by remember { mutableStateOf(false) }
    val following = control.state.kind != FollowKind.NONE
    Box(modifier = modifier) {
        ExpressiveIconButton(
            icon = if (following) ExpressiveIcons.Check else ExpressiveIcons.Add,
            contentDescription = when (control.state.kind) {
                FollowKind.NONE -> tr(Str.FollowName, "name" to control.displayName)
                FollowKind.PURETV -> tr(Str.FollowingInPureTvName, "name" to control.displayName)
                FollowKind.TWITCH -> tr(Str.FollowingOnTwitchName, "name" to control.displayName)
            },
            onClick = { if (following) menu = true else control.follow() },
            style = if (following) ExpressiveButtonStyle.Tonal else ExpressiveButtonStyle.Outlined,
            iconSize = 20.dp,
        )
        FollowMenu(control, expanded = menu, onDismiss = { menu = false })
    }
}

/**
 * What a followed channel's button offers. A PureTV follow can be removed here, or
 * made on Twitch too. A Twitch follow can only be removed on Twitch, which the menu
 * says before offering the trip.
 */
@Composable
private fun FollowMenu(control: FollowControl, expanded: Boolean, onDismiss: () -> Unit) {
    val c = PureTvTheme.colors
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, containerColor = c.surfaceHigh) {
        when (control.state.kind) {
            FollowKind.NONE -> Unit
            FollowKind.PURETV -> {
                MenuItem(tr(Str.Unfollow), ExpressiveIcons.Close) {
                    onDismiss()
                    control.unfollow()
                }
                MenuItem(tr(Str.FollowOnTwitchToo), ExpressiveIcons.OpenInNew) {
                    onDismiss()
                    control.openOnTwitch()
                }
            }
            FollowKind.TWITCH -> {
                Text(
                    FollowStatus.twitchExplanation(control.displayName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                    modifier = Modifier.widthIn(max = 280.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                )
                MenuItem(tr(Str.UnfollowOnTwitch), ExpressiveIcons.OpenInNew) {
                    onDismiss()
                    control.openOnTwitch()
                }
            }
        }
    }
}

@Composable
private fun MenuItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val c = PureTvTheme.colors
    DropdownMenuItem(
        text = { Text(label, style = MaterialTheme.typography.bodyLarge, color = c.onSurface) },
        leadingIcon = { Icon(icon, contentDescription = null, tint = c.onSurfaceVariant) },
        onClick = onClick,
    )
}

/** The follow confirmations' snackbar, in the app's colours. */
@Composable
fun FollowSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    SnackbarHost(state, modifier = modifier) { data ->
        Snackbar(
            snackbarData = data,
            shape = PureTvTheme.shapes.cardShape,
            containerColor = c.surfaceHighest,
            contentColor = c.onSurface,
            actionColor = c.primary,
        )
    }
}

private const val CONFIRMATION_MS = 3_500L

private val NO_LOCAL_FOLLOWS = MutableStateFlow(emptyList<LocalFollow>())
