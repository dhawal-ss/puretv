package com.puretv.twitch.desktop.ui.chat

import com.puretv.twitch.core.chat.ChatRoomModes
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoomModeChipsPolicyTest {
    private val slow = ChatRoomModes(slowSeconds = 30)
    private val subs = ChatRoomModes(subsOnly = true)

    @Test fun onByDefaultWhenTheRoomHasAMode() {
        assertTrue(roomModeChipsVisible(slow, hasModes = true, showSetting = true, refusals = 0, dismissed = null))
    }

    @Test fun nothingToShowInAnOpenRoom() {
        assertFalse(roomModeChipsVisible(ChatRoomModes(), hasModes = false, showSetting = true, refusals = 3, dismissed = null))
    }

    @Test fun switchedOffMeansHidden() {
        assertFalse(roomModeChipsVisible(slow, hasModes = true, showSetting = false, refusals = 0, dismissed = null))
    }

    @Test fun aRefusalBringsThemBackWhenSwitchedOff() {
        assertTrue(roomModeChipsVisible(slow, hasModes = true, showSetting = false, refusals = 1, dismissed = null))
    }

    @Test fun dismissedStaysDismissedForTheSameModes() {
        assertFalse(roomModeChipsVisible(slow, true, true, 0, ChipsDismissal(slow, 0)))
    }

    @Test fun aChangedRoomRuleIsNewsAgain() {
        assertTrue(roomModeChipsVisible(subs, true, true, 0, ChipsDismissal(slow, 0)))
    }

    @Test fun aNewRefusalIsNewsAgain() {
        assertTrue(roomModeChipsVisible(slow, true, true, 2, ChipsDismissal(slow, 1)))
    }
}
