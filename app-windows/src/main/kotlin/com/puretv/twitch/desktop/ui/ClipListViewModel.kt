package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.clips.ClipListController
import com.puretv.twitch.core.repository.ClipRepository

/**
 * A channel's clips for its page. The paging and period rules live in core's
 * [ClipListController], shared with the phone and TV; this only gives it a scope.
 * Nothing loads until the Clips tab is first shown ([start]), so a channel page
 * opened for its live stream costs no clip requests.
 */
class ClipListViewModel(
    userId: String,
    channelLogin: String,
    clips: ClipRepository,
) : DesktopViewModel() {
    val list = ClipListController(scope, { period, after ->
        clips.clipsFor(userId, channelLogin, period, ClipListController.PAGE_SIZE, after)
    })

    val state get() = list.state

    fun start() = list.start()
}
