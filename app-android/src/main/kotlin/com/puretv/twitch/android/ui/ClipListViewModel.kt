package com.puretv.twitch.android.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.puretv.twitch.core.clips.ClipListController
import com.puretv.twitch.core.repository.ClipRepository

/**
 * A channel's clips for its Clips tab. The paging and period rules are core's
 * [ClipListController], shared with the TV and desktop; this gives it a scope
 * that survives rotation. Nothing loads until the tab is first shown ([start]).
 */
class ClipListViewModel(
    userId: String,
    channelLogin: String,
    clips: ClipRepository,
) : ViewModel() {
    val list = ClipListController(viewModelScope, { period, after ->
        clips.clipsFor(userId, channelLogin, period, ClipListController.PAGE_SIZE, after)
    })

    val state get() = list.state

    fun start() = list.start()
}
