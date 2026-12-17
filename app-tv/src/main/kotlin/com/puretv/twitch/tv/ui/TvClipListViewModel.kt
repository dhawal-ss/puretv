package com.puretv.twitch.tv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.puretv.twitch.core.clips.ClipListController
import com.puretv.twitch.core.repository.ClipRepository

/**
 * A channel's clips for its Clips row. The paging and period rules are core's
 * [ClipListController], shared with the phone and desktop.
 */
class TvClipListViewModel(
    userId: String,
    channelLogin: String,
    clips: ClipRepository,
) : ViewModel() {
    val list = ClipListController(viewModelScope, { period, after ->
        clips.clipsFor(userId, channelLogin, period, ClipListController.PAGE_SIZE, after)
    })

    val state get() = list.state

    init {
        // The row is part of the page, so it loads with it.
        list.start()
    }
}
