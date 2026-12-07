package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.follows.FollowRow
import com.puretv.twitch.core.follows.FollowedChannelsSource
import com.puretv.twitch.core.follows.FollowedRef
import com.puretv.twitch.core.stream.StreamFailures
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

data class FollowedRailState(
    val isLoggedIn: Boolean = false,
    val isLoading: Boolean = false,
    val live: List<FollowRow> = emptyList(),
    val offline: List<FollowRow> = emptyList(),
    val offlineExpanded: Boolean = false,
    val errored: Boolean = false,
    /** Why the last load failed, in words (see StreamFailures); null when it worked. */
    val errorReason: String? = null,
)

/**
 * Drives the followed rail. Auth + local pins are injected as lambdas (resolved
 * from DesktopSettingsStore/FollowStore in DI) so this ViewModel unit-tests
 * without touching persisted token files. Loading is best-effort: a failed load
 * keeps the last-known list and flips [FollowedRailState.errored].
 */
class FollowedRailViewModel(
    private val source: FollowedChannelsSource,
    private val loggedInUserId: () -> String?,
    private val localPins: () -> List<FollowedRef>,
) : DesktopViewModel() {
    private val _state = MutableStateFlow(FollowedRailState(isLoggedIn = loggedInUserId() != null))
    val state: StateFlow<FollowedRailState> = _state.asStateFlow()

    // Explicit changes supersede in-flight work. The timer leaves slow loads alone.
    private var loadJob: Job? = null

    fun refreshIfIdle() {
        if (loadJob?.isActive != true) refresh()
    }

    fun refresh() {
        loadJob?.cancel()
        loadJob = scope.launch { loadOnce() }
    }

    fun toggleOffline() = _state.update { it.copy(offlineExpanded = !it.offlineExpanded) }

    /** Suspending single load. Also the test entry point. */
    internal suspend fun loadOnce() {
        val userId = loggedInUserId()
        if (userId.isNullOrBlank()) {
            // Signed out (manually or via token-expiry): drop cached profiles so a
            // different account signing in next within this process never reuses them.
            source.clear()
            _state.update { FollowedRailState(offlineExpanded = it.offlineExpanded) }
            return
        }
        _state.update { it.copy(isLoggedIn = true, isLoading = it.live.isEmpty() && it.offline.isEmpty()) }
        val context = coroutineContext
        try {
            val full = source.load(userId, localPins()) { live ->
                context.ensureActive()
                // Fast partial: live channels are in (avatars may still be loading). Drop
                // the loading state now so the list appears without waiting on avatars.
                _state.update { it.copy(isLoading = false, errored = false, errorReason = null, live = live.live, offline = live.offline) }
            }
            context.ensureActive()
            _state.update { it.copy(isLoading = false, errored = false, errorReason = null, live = full.live, offline = full.offline) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            context.ensureActive()
            _state.update { it.copy(isLoading = false, errored = true, errorReason = StreamFailures.classify(e).reason()) }
        }
    }
}
