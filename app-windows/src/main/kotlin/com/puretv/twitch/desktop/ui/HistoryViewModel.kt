package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.history.WatchHistory
import com.puretv.twitch.core.history.WatchHistoryBrowser
import com.puretv.twitch.core.link.OpenTargetResolver
import com.puretv.twitch.core.repository.StreamRepository
import com.puretv.twitch.core.repository.VodRepository
import java.time.LocalDate
import java.time.ZoneId

/**
 * The History screen. The rules (grouping, opening an entry where it left off) are
 * core's [WatchHistoryBrowser], shared with the phone and TV; this only gives it a
 * scope and the local day. Everything stays on this computer.
 */
class HistoryViewModel(
    history: WatchHistory,
    streamRepository: StreamRepository,
    vodRepository: VodRepository,
) : DesktopViewModel() {
    val browser = WatchHistoryBrowser(
        history = history,
        resolver = OpenTargetResolver.from(streamRepository, vodRepository),
        scope = scope,
        startOfToday = { localMidnight() },
    )
}

/** Local midnight today, epoch ms. */
internal fun localMidnight(zone: ZoneId = ZoneId.systemDefault()): Long =
    LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
