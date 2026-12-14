package com.puretv.twitch.core.history

import com.puretv.twitch.core.link.OpenTarget
import com.puretv.twitch.core.link.OpenTargetResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HistoryScreenState(
    val filter: HistoryFilter = HistoryFilter.ALL,
    val groups: List<Pair<HistoryGroup, List<WatchHistoryEntry>>> = emptyList(),
    /** Until the history file has been read once. */
    val loading: Boolean = true,
    /** Nothing recorded at all, as opposed to nothing under the chosen chip. */
    val isEmpty: Boolean = true,
    /** The entry being looked up after a tap (is it still live, which VOD). */
    val openingKey: String? = null,
    /** Why the last opened entry couldn't be; cleared by the next one. */
    val message: String? = null,
)

/**
 * Everything a History screen does, for every app: the entries filtered and
 * grouped by day, opening one where it left off through
 * [OpenTargetResolver.forHistory], removing one, clearing all. The app supplies
 * the scope (a view model's) and local midnight, and navigates on [open].
 */
class WatchHistoryBrowser(
    private val history: WatchHistory,
    private val resolver: OpenTargetResolver,
    private val scope: CoroutineScope,
    /** Local midnight today, epoch ms. Only the platform knows the time zone. */
    private val startOfToday: () -> Long,
) {
    private val _state = MutableStateFlow(HistoryScreenState())
    val state: StateFlow<HistoryScreenState> = _state.asStateFlow()

    // One-shot: where an opened entry resolved to, for the screen to navigate.
    private val _open = Channel<OpenTarget>(Channel.BUFFERED)
    val open: Flow<OpenTarget> = _open.receiveAsFlow()
    private var openJob: Job? = null

    init {
        scope.launch {
            history.load()
            history.entries.collect { regroup() }
        }
    }

    fun setFilter(filter: HistoryFilter) {
        _state.update { it.copy(filter = filter) }
        regroup()
    }

    fun openEntry(entry: WatchHistoryEntry) {
        openJob?.cancel()
        _state.update { it.copy(openingKey = entry.key, message = null) }
        openJob = scope.launch {
            val target = resolver.forHistory(entry)
            _state.update { it.copy(openingKey = null, message = (target as? OpenTarget.Unavailable)?.message) }
            if (target !is OpenTarget.Unavailable) _open.send(target)
        }
    }

    fun remove(entry: WatchHistoryEntry) {
        scope.launch { history.remove(entry.key) }
    }

    fun clearAll() {
        scope.launch { history.clear() }
    }

    private fun regroup() {
        val entries = history.entries.value
        _state.update {
            it.copy(
                groups = WatchHistoryView.grouped(entries, it.filter, startOfToday()),
                isEmpty = entries.isEmpty(),
                loading = false,
            )
        }
    }
}
