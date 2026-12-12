package com.puretv.twitch.android.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PowerSaveTest {
    @Test
    fun batterySaverCapsAutoAt720p() {
        assertEquals(1280 to 720, autoQualityCap(powerSave = true))
        assertNull(autoQualityCap(powerSave = false))
    }
}
