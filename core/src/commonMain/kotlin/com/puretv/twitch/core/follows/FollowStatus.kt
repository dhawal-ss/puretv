package com.puretv.twitch.core.follows

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What PureTV knows about whether the signed-in viewer follows each channel on screen.
 * [following] is null while unknown (not asked yet, or the check failed).
 */
data class FollowSnapshot(val userId: String = "", private val entries: Map<String, Entry> = emptyMap()) {
    /** One channel's answer. [confirmed] means a single-channel check, not the cached list. */
    data class Entry(val following: Boolean, val confirmed: Boolean)

    fun following(broadcasterId: String): Boolean? = entries[broadcasterId]?.following

    internal fun entry(broadcasterId: String): Entry? = entries[broadcasterId]

    internal fun with(broadcasterId: String, entry: Entry) = copy(entries = entries + (broadcasterId to entry))
}

/** A re-check's before and after, so the UI can confirm a change it just noticed. */
data class FollowRecheck(val before: Boolean?, val after: Boolean?) {
    val changed: Boolean get() = before != null && after != null && before != after
}

/**
 * Follow state for the follow buttons, and the one place a follow change is noticed.
 *
 * PureTV cannot follow or unfollow by itself. Twitch removed Helix's Create and Delete
 * User Follows on 2021-07-27, and the GQL follow mutation twitch.tv uses only accepts
 * sign-ins issued to Twitch's own apps. So a follow button sends the viewer to
 * twitch.tv, and when they come back [recheckAfterVisit] asks Twitch again. An answer
 * that differs from what was shown calls [onFollowsChanged] (each app drops its cached
 * follow list and the shared live feed there) and bumps [changes], so Following and
 * Home reload without a restart.
 *
 * Two sources fill [state]:
 *  - [check]: one `GET /channels/followed?broadcaster_id=` call. Fresh, so its answer
 *    wins and is the only one trusted to detect a change.
 *  - [checkAll]: the cached full follow list ([followedIds]), so a page of search
 *    results costs one shared request, not one per row. It never overwrites a
 *    single-channel answer, because the list may be up to its cache age old.
 *
 * Failures leave the previous answer in place: a network error is not "unfollowed".
 */
class FollowStatus(
    private val checkOne: suspend (userId: String, broadcasterId: String) -> Boolean,
    private val followedIds: suspend (userId: String) -> Set<String>,
    private val onFollowsChanged: suspend () -> Unit,
    private val recheckDelay: Duration = RECHECK_DELAY,
) {
    private val _state = MutableStateFlow(FollowSnapshot())
    val state: StateFlow<FollowSnapshot> = _state.asStateFlow()

    private val _changes = MutableStateFlow(0)

    /** Bumped each time a follow or unfollow is noticed. Collectors reload on a new value. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /** Asks Twitch about one channel. Returns the answer, or null if the check failed. */
    suspend fun check(userId: String, broadcasterId: String): Boolean? {
        if (userId.isBlank() || broadcasterId.isBlank()) return null
        val following = attempt { checkOne(userId, broadcasterId) } ?: return null
        var before: Boolean? = null
        _state.update { snap ->
            val current = snap.forUser(userId)
            before = current.entry(broadcasterId)?.following
            current.with(broadcasterId, FollowSnapshot.Entry(following, confirmed = true))
        }
        if (before != null && before != following) {
            attempt { onFollowsChanged() }
            _changes.update { it + 1 }
        }
        return following
    }

    /** Fills in [broadcasterIds] from the cached follow list, leaving single-channel answers alone. */
    suspend fun checkAll(userId: String, broadcasterIds: Collection<String>) {
        if (userId.isBlank() || broadcasterIds.isEmpty()) return
        val followed = attempt { followedIds(userId) } ?: return
        _state.update { snap ->
            broadcasterIds.filter { it.isNotBlank() }.fold(snap.forUser(userId)) { acc, id ->
                if (acc.entry(id)?.confirmed == true) acc
                else acc.with(id, FollowSnapshot.Entry(id in followed, confirmed = false))
            }
        }
    }

    /**
     * The viewer is back from twitch.tv after tapping a follow button. Asks again, and
     * if the answer has not moved yet asks once more after [recheckDelay], since Helix
     * can take a moment to reflect a follow made on the website.
     */
    suspend fun recheckAfterVisit(userId: String, broadcasterId: String): FollowRecheck {
        val before = _state.value.takeIf { it.userId == userId }?.following(broadcasterId)
        val first = check(userId, broadcasterId)
        if (before == null || first == null || first != before) return FollowRecheck(before, first)
        delay(recheckDelay)
        return FollowRecheck(before, check(userId, broadcasterId) ?: first)
    }

    /** Forget everything (sign-out), so another account never sees these answers. */
    fun clear() {
        _state.value = FollowSnapshot()
    }

    private fun FollowSnapshot.forUser(userId: String) = if (this.userId == userId) this else FollowSnapshot(userId)

    private suspend fun <T> attempt(block: suspend () -> T): T? =
        try {
            block()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }

    companion object {
        val RECHECK_DELAY: Duration = 3.seconds

        /** Shown once, before the first trip to twitch.tv. */
        const val HINT = "Twitch only lets its own apps change follows. Follow on twitch.tv, then come back."

        /** Where a channel's follow button sends the viewer. Logins are [a-z0-9_]; anything else is dropped. */
        fun channelUrl(login: String): String =
            "https://www.twitch.tv/" + login.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }
    }
}
