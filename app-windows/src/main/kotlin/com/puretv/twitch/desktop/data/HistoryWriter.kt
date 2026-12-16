package com.puretv.twitch.desktop.data

import com.puretv.twitch.core.history.WatchHistory
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.vod.WatchProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Records into the [WatchHistory] without making the caller wait, on a scope that
 * outlives any screen: the last point of a stream is written as its screen goes away,
 * when the screen's own scope is already being cancelled. One thread, so the records
 * of one session land in the order they were made. Local only, like the history.
 */
class HistoryWriter(val history: WatchHistory) {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    fun live(stream: StreamInfo, behindLiveMs: Long) {
        scope.launch { runCatching { history.recordLive(stream, behindLiveMs) } }
    }

    fun video(progress: WatchProgress, video: VideoInfo? = null) {
        scope.launch { runCatching { history.recordVideo(progress, video) } }
    }
}
