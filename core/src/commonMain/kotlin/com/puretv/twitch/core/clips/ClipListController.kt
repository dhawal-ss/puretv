package com.puretv.twitch.core.clips

import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.model.ClipPage
import com.puretv.twitch.core.model.ClipPeriod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** What a channel's clip list shows. */
data class ClipListState(
    val period: ClipPeriod = ClipPeriod.LAST_7_DAYS,
    val clips: List<ClipInfo> = emptyList(),
    val loading: Boolean = false,
    /** The next page's cursor; null when there is no more (always, signed out). */
    val cursor: String? = null,
    /** Set when the last load failed; the clips already shown stay. */
    val failed: Boolean = false,
) {
    /** Loaded, nothing failed, and Twitch has no clips in this window. */
    val isEmpty: Boolean get() = clips.isEmpty() && !loading && !failed
}

/**
 * The clip list behind the channel page on all three apps: the period picker,
 * paging, and retry. Shared so the phone, TV and desktop agree on one subtle
 * rule: a page that arrives for a period the viewer has already left is
 * dropped. Switching from "7 days" to "All time" while the week is still loading
 * used to be able to put the week's clips under the "All time" chip.
 *
 * [scope] is the owning view model's; [load] fetches one page.
 */
class ClipListController(
    private val scope: CoroutineScope,
    private val load: suspend (period: ClipPeriod, after: String?) -> ClipPage,
    initial: ClipPeriod = ClipPeriod.LAST_7_DAYS,
) {
    private val _state = MutableStateFlow(ClipListState(period = initial))
    val state: StateFlow<ClipListState> = _state.asStateFlow()

    // Bumped on every period change, so a reply for an older period is ignored.
    private var generation = 0
    private var job: Job? = null

    /** Loads the first page; call once the channel's id is known. */
    fun start() {
        if (_state.value.clips.isEmpty() && !_state.value.loading) fetch(reset = true)
    }

    fun setPeriod(period: ClipPeriod) {
        if (period == _state.value.period) return
        _state.value = ClipListState(period = period)
        fetch(reset = true)
    }

    /** The next page, when there is one and nothing is loading. */
    fun loadMore() {
        val s = _state.value
        if (s.loading || s.cursor == null) return
        fetch(reset = false)
    }

    /** After a failure: the first page again if nothing is shown, else the page that failed. */
    fun retry() {
        val s = _state.value
        if (s.loading) return
        fetch(reset = s.clips.isEmpty())
    }

    private fun fetch(reset: Boolean) {
        if (reset) {
            generation++
            job?.cancel()
        }
        val mine = generation
        val period = _state.value.period
        val after = if (reset) null else _state.value.cursor
        _state.value = _state.value.copy(loading = true, failed = false)
        job = scope.launch {
            val page = try {
                load(period, after)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (mine == generation) _state.value = _state.value.copy(loading = false, failed = true)
                return@launch
            }
            if (mine != generation) return@launch
            val known = HashSet<String>()
            if (!reset) _state.value.clips.mapTo(known) { it.slug }
            _state.value = _state.value.copy(
                // Helix pages can overlap when views shift between requests; a clip shows once.
                clips = (if (reset) emptyList() else _state.value.clips) + page.clips.filter { known.add(it.slug) },
                cursor = page.cursor,
                loading = false,
            )
        }
    }

    companion object {
        /** A page fills a few grid rows on any of the three screens. */
        const val PAGE_SIZE = 24
    }
}
