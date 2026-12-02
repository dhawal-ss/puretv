package com.puretv.twitch.android.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.puretv.twitch.android.data.AppSettingsStore
import com.puretv.twitch.android.data.SessionManager
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.session.SessionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * One channel's follow button state. [following] is null while unknown (still asking,
 * or Twitch could not be reached). [open] sends the viewer to the channel on twitch.tv
 * (or the Twitch app), because Twitch only lets its own apps follow and unfollow.
 */
class FollowControl(
    val following: Boolean?,
    /** True until the viewer has tapped a follow button once; drives the one-time hint. */
    val showHint: Boolean,
    /** A short confirmation after a change was noticed on return, for a few seconds. */
    val message: String?,
    val open: () -> Unit,
)

/**
 * The follow button's state for one channel, or null when there should be no button:
 * signed out (nothing to read a follow list with) or the viewer's own channel.
 *
 * A tap opens https://www.twitch.tv/<login>, which the Twitch app takes when it is
 * installed. When PureTV comes back to the foreground after that trip, this channel
 * alone is asked about again ([FollowStatus.recheckAfterVisit]); a change it notices
 * refreshes Following and Home through [FollowStatus.changes]. Other resumes ask
 * nothing, so the button costs no requests beyond its first check.
 *
 * [checkOnShow] asks Twitch about this channel when the button first shows (the
 * channel page). Lists pass false and fill in their rows with [FollowListCheck].
 * [hintAsToast] shows the one-time explanation as a toast on the first tap, for
 * compact buttons with no room for [FollowButton]'s caption.
 */
@Composable
fun rememberFollowControl(
    broadcasterId: String,
    login: String,
    displayName: String,
    checkOnShow: Boolean,
    hintAsToast: Boolean = false,
): FollowControl? {
    val session by koinInject<SessionManager>().state.collectAsState()
    val status = koinInject<FollowStatus>()
    val store = koinInject<AppSettingsStore>()
    val snapshot by status.state.collectAsState()
    // Starts as "seen" so the hint never flashes up before the stored flag is read.
    val hintSeen by store.followHintSeen.collectAsState(initial = true)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val userId = (session as? SessionState.LoggedIn)?.userId.orEmpty()
    // Saveable: the activity can be recreated while the viewer is on twitch.tv.
    var awaitingReturn by rememberSaveable(broadcasterId) { mutableStateOf(false) }
    var message by remember(broadcasterId) { mutableStateOf<String?>(null) }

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
            val result = status.recheckAfterVisit(userId, broadcasterId)
            if (result.changed) {
                message = if (result.after == true) "You follow $displayName now" else "You unfollowed $displayName"
            }
        }
    }

    if (userId.isBlank() || broadcasterId.isBlank() || broadcasterId == userId) return null
    return FollowControl(
        following = snapshot.takeIf { it.userId == userId }?.following(broadcasterId),
        showHint = !hintSeen,
        message = message,
        open = {
            if (!hintSeen) {
                if (hintAsToast) Toast.makeText(context, FollowStatus.HINT, Toast.LENGTH_LONG).show()
                scope.launch { store.markFollowHintSeen() }
            }
            // Armed before leaving, so the resume on the way back always sees it.
            awaitingReturn = true
            if (!openOnTwitch(context, login)) {
                awaitingReturn = false
                message = "Couldn't open twitch.tv"
            }
        },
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
 * Fills in the follow state of a list of channels (search results) from the cached
 * follow list: one shared request for the page instead of one per row.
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
 * The channel page's full-width follow button, with the one-time hint or a change
 * confirmation underneath. "Follow" carries the open-in-new icon because a tap
 * leaves the app.
 */
@Composable
fun FollowButton(control: FollowControl, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    Column(modifier = modifier) {
        when (control.following) {
            true -> ExpressiveButton(
                text = "Following",
                onClick = control.open,
                style = ExpressiveButtonStyle.Tonal,
                size = ExpressiveButtonSize.Large,
                icon = ExpressiveIcons.Check,
                modifier = Modifier.fillMaxWidth(),
            )
            false -> ExpressiveButton(
                text = "Follow on Twitch",
                onClick = control.open,
                style = ExpressiveButtonStyle.Outlined,
                size = ExpressiveButtonSize.Large,
                icon = ExpressiveIcons.OpenInNew,
                modifier = Modifier.fillMaxWidth(),
            )
            null -> ExpressiveButton(
                text = "Open on Twitch",
                onClick = control.open,
                style = ExpressiveButtonStyle.Outlined,
                size = ExpressiveButtonSize.Large,
                icon = ExpressiveIcons.OpenInNew,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val note = control.message ?: FollowStatus.HINT.takeIf { control.showHint }
        if (note != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                note,
                style = MaterialTheme.typography.bodyMedium,
                color = if (control.message != null) c.primary else c.onSurfaceVariant,
            )
        }
    }
}

/**
 * The compact follow button for list rows. Shown only once the answer is known, so
 * a row never claims "not followed" while the list is still loading.
 */
@Composable
fun FollowIconButton(control: FollowControl, displayName: String, modifier: Modifier = Modifier) {
    val following = control.following ?: return
    ExpressiveIconButton(
        icon = if (following) ExpressiveIcons.Check else ExpressiveIcons.Add,
        contentDescription = if (following) {
            "Following $displayName. Opens Twitch to change it"
        } else {
            "Follow $displayName on Twitch"
        },
        onClick = control.open,
        style = if (following) ExpressiveButtonStyle.Tonal else ExpressiveButtonStyle.Outlined,
        iconSize = 20.dp,
        modifier = modifier,
    )
}

private const val CONFIRMATION_MS = 3_500L
