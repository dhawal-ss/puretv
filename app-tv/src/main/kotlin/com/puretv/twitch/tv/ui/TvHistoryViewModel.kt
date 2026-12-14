package com.puretv.twitch.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.puretv.twitch.core.history.WatchHistory
import com.puretv.twitch.core.history.WatchHistoryBrowser
import com.puretv.twitch.core.link.OpenTargetResolver
import com.puretv.twitch.core.repository.StreamRepository
import com.puretv.twitch.core.repository.VodRepository
import java.util.Calendar

/**
 * The TV History screen. The rules (grouping, opening an entry where it left
 * off) are core's [WatchHistoryBrowser], the same as the phone's; this only
 * gives it a scope and the local day. Everything stays on the TV.
 */
class TvHistoryViewModel(
    history: WatchHistory,
    streamRepository: StreamRepository,
    vodRepository: VodRepository,
) : ViewModel() {
    val browser = WatchHistoryBrowser(
        history = history,
        resolver = OpenTargetResolver.from(streamRepository, vodRepository),
        scope = viewModelScope,
        startOfToday = {
            Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        },
    )
}
