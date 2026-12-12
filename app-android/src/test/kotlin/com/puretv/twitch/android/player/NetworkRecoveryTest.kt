package com.puretv.twitch.android.player

import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkRecoveryTest {
    @Test
    fun aHealthyPlayerIsLeftAlone() {
        val action = networkBackAction(firstReport = false, hasMedia = true, failed = false, isVod = false)
        assertEquals(PlayerOnNetworkBack.NOTHING, action.player)
        assertEquals(true, action.redialChat)
    }

    @Test
    fun aFailedLiveStreamAsksForAFreshSession() {
        val action = networkBackAction(firstReport = false, hasMedia = true, failed = true, isVod = false)
        assertEquals(PlayerOnNetworkBack.NEW_SESSION, action.player)
    }

    @Test
    fun aFailedVodIsPreparedAgain() {
        val action = networkBackAction(firstReport = false, hasMedia = true, failed = true, isVod = true)
        assertEquals(PlayerOnNetworkBack.PREPARE, action.player)
    }

    @Test
    fun nothingLoadedMeansNothingToRestart() {
        val action = networkBackAction(firstReport = false, hasMedia = false, failed = true, isVod = false)
        assertEquals(PlayerOnNetworkBack.NOTHING, action.player)
    }

    @Test
    fun theFirstReportIsNotAReturn() {
        assertEquals(false, networkBackAction(firstReport = true, hasMedia = true, failed = false, isVod = false).redialChat)
        // A player already failed when the watch starts still gets going again.
        assertEquals(
            PlayerOnNetworkBack.NEW_SESSION,
            networkBackAction(firstReport = true, hasMedia = true, failed = true, isVod = false).player,
        )
    }
}
