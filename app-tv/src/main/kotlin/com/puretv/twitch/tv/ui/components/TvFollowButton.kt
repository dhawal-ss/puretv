package com.puretv.twitch.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.puretv.twitch.core.follows.ChannelFollow
import com.puretv.twitch.core.follows.FollowKind
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.follows.LocalFollow
import com.puretv.twitch.core.follows.channel
import com.puretv.twitch.core.follows.holds
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.AppSettings
import com.puretv.twitch.tv.data.AppSettingsStore
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * One channel's follow state on TV, a select handler, and a short note to show
 * beside the button.
 *
 * - Not followed: select saves a PureTV follow on this TV at once.
 * - Followed in PureTV: select removes that PureTV follow.
 * - Followed on Twitch: select only explains where unfollowing happens. Only
 *   Twitch's own apps can change a Twitch follow, and a TV has no sensible way to
 *   open twitch.tv, so nothing is ever sent to Twitch from here.
 */
class TvFollowControl(val state: ChannelFollow, val message: String?, val press: () -> Unit)

/**
 * The follow state of one channel, or null when there should be no button: signed
 * out (as on the phone), no broadcaster id yet, or the viewer's own channel. PureTV
 * follows belong to the TV, not the account, so they are still there after signing
 * back in. Twitch's answer comes from one read-only check when the page opens.
 */
@Composable
fun rememberTvFollow(broadcasterId: String, login: String, displayName: String, avatarUrl: String): TvFollowControl? {
    val settings by koinInject<AppSettingsStore>().flow.collectAsState(initial = AppSettings())
    val status = koinInject<FollowStatus>()
    val snapshot by status.state.collectAsState()
    val local by (status.local?.follows ?: NO_LOCAL_FOLLOWS).collectAsState()
    val scope = rememberCoroutineScope()
    val userId = settings.userId.takeIf { settings.accessToken.isNotBlank() }.orEmpty()
    var message by remember(broadcasterId) { mutableStateOf<Note?>(null) }

    LaunchedEffect(message) {
        val note = message ?: return@LaunchedEffect
        delay(note.showMs)
        message = null
    }
    LaunchedEffect(userId, broadcasterId) {
        if (userId.isNotBlank() && broadcasterId.isNotBlank()) status.check(userId, broadcasterId)
    }

    if (userId.isBlank() || broadcasterId.isBlank() || broadcasterId == userId) return null

    val state = snapshot.takeIf { it.userId == userId }?.channel(broadcasterId, login, local)
        ?: ChannelFollow(twitch = null, local = local.holds(broadcasterId, login))

    fun attempt(failure: String, block: suspend () -> Unit, done: String) {
        scope.launch {
            message = try {
                block()
                Note(done, CONFIRMATION_MS)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                Note(failure, CONFIRMATION_MS)
            }
        }
    }

    return TvFollowControl(state, message?.text) {
        when (state.kind) {
            FollowKind.NONE -> attempt(
                failure = tr(Str.FollowSaveFailed),
                block = {
                    status.followLocally(
                        LocalFollow(broadcasterId, login.lowercase(), displayName, avatarUrl, System.currentTimeMillis()),
                    )
                },
                done = tr(Str.FollowSavedTv, "name" to displayName),
            )
            FollowKind.PURETV -> attempt(
                failure = tr(Str.FollowRemoveFailed),
                block = { status.unfollowLocally(broadcasterId, login) },
                done = tr(Str.UnfollowedInPureTv, "name" to displayName),
            )
            FollowKind.TWITCH -> message = Note(twitchNote(displayName), TWITCH_NOTE_MS)
        }
    }
}

/**
 * The channel page's follow button, in the bell button's grammar: outlined "Follow"
 * when not followed, tonal with a check once followed.
 */
@Composable
fun TvFollowButton(control: TvFollowControl, modifier: Modifier = Modifier) {
    val kind = control.state.kind
    TvExpressiveButton(
        text = when (kind) {
            FollowKind.NONE -> tr(Str.Follow)
            FollowKind.PURETV -> FollowStatus.FOLLOWED_IN_PURETV
            FollowKind.TWITCH -> tr(Str.FollowingOnTwitch)
        },
        onClick = control.press,
        style = if (kind == FollowKind.NONE) TvButtonStyle.Outlined else TvButtonStyle.Tonal,
        size = TvButtonSize.Large,
        icon = if (kind == FollowKind.NONE) ExpressiveIcons.Add else ExpressiveIcons.Check,
        modifier = modifier,
    )
}

/** Why a Twitch follow can't be undone on the TV, and where it can be. */
private fun twitchNote(displayName: String): String =
    tr(Str.TvTwitchFollowNote, "name" to displayName)

private class Note(val text: String, val showMs: Long)

private const val CONFIRMATION_MS = 3_500L
private const val TWITCH_NOTE_MS = 6_000L

private val NO_LOCAL_FOLLOWS = MutableStateFlow(emptyList<LocalFollow>())
