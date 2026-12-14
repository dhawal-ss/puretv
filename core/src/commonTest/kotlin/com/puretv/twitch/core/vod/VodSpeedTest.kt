package com.puretv.twitch.core.vod

import com.puretv.twitch.core.model.AppSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class VodSpeedTest {
    @Test fun snapsToTheNearestOffer() {
        assertEquals(1f, VodSpeed.coerce(1.1f))
        assertEquals(2f, VodSpeed.coerce(16f))
        assertEquals(0.5f, VodSpeed.coerce(0f))
        assertEquals(1.25f, VodSpeed.coerce(1.25f))
        assertEquals(1f, VodSpeed.coerce(Float.NaN))
    }

    @Test fun labels() {
        assertEquals("Normal", VodSpeed.label(1f))
        assertEquals("0.5x", VodSpeed.label(0.5f))
        assertEquals("0.75x", VodSpeed.label(0.75f))
        assertEquals("1.25x", VodSpeed.label(1.25f))
        assertEquals("2x", VodSpeed.label(2f))
    }

    @Test fun oldSettingsLoadAtNormalSpeed() {
        assertEquals(1f, AppSettings().vodPlaybackSpeed)
    }
}
