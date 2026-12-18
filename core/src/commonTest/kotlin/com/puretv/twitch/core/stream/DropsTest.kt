package com.puretv.twitch.core.stream

import com.puretv.twitch.core.model.StreamInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DropsTest {
    private fun stream(vararg tags: String) =
        StreamInfo(id = "1", userId = "2", userLogin = "chan", userName = "Chan", tags = tags.toList())

    @Test fun theDropsTagMarksAStream() {
        assertTrue(stream("English", "DropsEnabled").dropsEnabled)
    }

    @Test fun caseAndSpacingDoNotMatter() {
        assertTrue(stream("dropsenabled").dropsEnabled)
        assertTrue(stream("Drops Enabled").dropsEnabled)
    }

    @Test fun otherTagsDoNot() {
        assertFalse(stream("English", "Drops", "DropsEnabledSoon").dropsEnabled)
        assertFalse(stream().dropsEnabled)
    }

    @Test fun thePageIsTwitchsOwn() {
        assertEquals("https://www.twitch.tv/drops/campaigns", DROPS_PAGE_URL)
    }
}
