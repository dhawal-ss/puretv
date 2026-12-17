package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.model.EmoteProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmoteHealthTest {
    private val all = setOf(EmoteProvider.BTTV, EmoteProvider.FFZ, EmoteProvider.SEVENTV)

    @Test
    fun aProviderTheViewerSwitchedOffIsNotReportedAsDown() {
        val shown = visibleDownProviders(setOf(EmoteProvider.SEVENTV, EmoteProvider.FFZ), all - EmoteProvider.SEVENTV)
        assertEquals(setOf(EmoteProvider.FFZ), shown)
    }

    @Test
    fun nothingDownMeansNoNotice() {
        assertNull(emoteHealthNotice(emptySet()))
    }

    @Test
    fun theNoticeNamesEachProviderOnceInAFixedOrder() {
        val notice = emoteHealthNotice(setOf(EmoteProvider.SEVENTV, EmoteProvider.BTTV))!!
        assertTrue("BetterTTV, 7TV" in notice, notice)
        assertTrue("{provider}" !in notice)
    }

    @Test
    fun twitchItselfIsNeverListed() {
        assertEquals(emptySet(), visibleDownProviders(setOf(EmoteProvider.TWITCH), all + EmoteProvider.TWITCH))
    }
}
