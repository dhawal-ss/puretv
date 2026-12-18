package com.puretv.twitch.core.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioBoostTest {
    @Test fun noBoostLeavesTheSliderAlone() {
        for (v in listOf(0, 1, 37, 100)) assertEquals(v, AudioBoost.engineVolume(v, AudioBoost.OFF))
    }

    @Test fun theBoostMultipliesTheSlider() {
        assertEquals(150, AudioBoost.engineVolume(100, 150))
        assertEquals(75, AudioBoost.engineVolume(50, 150))
        assertEquals(200, AudioBoost.engineVolume(100, 200))
        assertEquals(0, AudioBoost.engineVolume(0, 200))
    }

    @Test fun neverPastWhatThePlayersTake() {
        assertEquals(200, AudioBoost.engineVolume(100, 900))
        assertEquals(100, AudioBoost.engineVolume(100, -5))
        assertEquals(100, AudioBoost.engineVolume(400, 100))
    }

    @Test fun enhancerGainIsTheDecibelsOfTheBoost() {
        assertEquals(0, AudioBoost.gainMillibels(100))
        assertEquals(352, AudioBoost.gainMillibels(150))
        assertEquals(602, AudioBoost.gainMillibels(200))
        assertEquals(602, AudioBoost.gainMillibels(1000))
        assertEquals(0, AudioBoost.gainMillibels(0))
    }

    @Test fun onlyABoostWarns() {
        assertFalse(AudioBoost.mayClip(100))
        assertTrue(AudioBoost.mayClip(150))
        assertTrue(AudioBoost.CHOICES.all { it in AudioBoost.OFF..AudioBoost.MAX })
    }
}
