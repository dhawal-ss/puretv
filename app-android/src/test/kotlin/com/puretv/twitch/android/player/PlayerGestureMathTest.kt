package com.puretv.twitch.android.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerGestureMathTest {

    @Test
    fun swipingUpRaisesAndDownLowers() {
        // Touch y grows downward, so a negative drag is a swipe up.
        assertEquals(0.75f, SwipeLevels.levelAfterDrag(startLevel = 0.5f, dragPx = -100f, spanPx = 400f))
        assertEquals(0.25f, SwipeLevels.levelAfterDrag(startLevel = 0.5f, dragPx = 100f, spanPx = 400f))
    }

    @Test
    fun levelStaysInRange() {
        assertEquals(1f, SwipeLevels.levelAfterDrag(0.9f, -1_000f, 400f))
        assertEquals(0f, SwipeLevels.levelAfterDrag(0.1f, 1_000f, 400f))
        assertEquals(0.4f, SwipeLevels.levelAfterDrag(0.4f, 50f, 0f))
    }

    @Test
    fun volumeLandsOnTheNearestStep() {
        assertEquals(0, SwipeLevels.volumeIndex(0f, 0, 15))
        assertEquals(15, SwipeLevels.volumeIndex(1f, 0, 15))
        assertEquals(8, SwipeLevels.volumeIndex(0.5f, 0, 15))
        // A device whose media stream bottoms out above zero.
        assertEquals(1, SwipeLevels.volumeIndex(0f, 1, 25))
        assertEquals(0.5f, SwipeLevels.volumeLevel(13, 1, 25))
        // A broken range does not divide by zero.
        assertEquals(3, SwipeLevels.volumeIndex(0.7f, 3, 3))
        assertEquals(0f, SwipeLevels.volumeLevel(3, 3, 3))
    }

    @Test
    fun systemBrightnessNeverStartsBlack() {
        assertEquals(1f, SwipeLevels.brightnessFromSystem(255))
        assertEquals(SwipeLevels.MIN_BRIGHTNESS, SwipeLevels.brightnessFromSystem(0))
        assertEquals(1f, SwipeLevels.brightnessFromSystem(4_095))
    }

    @Test
    fun tapsSplitIntoThirds() {
        assertEquals(TapZone.Back, tapZoneOf(10f, 300f))
        assertEquals(TapZone.Middle, tapZoneOf(150f, 300f))
        assertEquals(TapZone.Forward, tapZoneOf(290f, 300f))
    }

    @Test
    fun doubleTapStartsABurstOfTenSeconds() {
        val step = DoubleTapSeek.startBurst(TapZone.Forward, nowMs = 1_000)!!
        assertEquals(10_000L, step.seekByMs)
        assertEquals(10_000L, step.burst!!.totalMs)
        assertEquals(-10_000L, DoubleTapSeek.startBurst(TapZone.Back, 1_000)!!.seekByMs)
        assertNull(DoubleTapSeek.startBurst(TapZone.Middle, 1_000))
    }

    @Test
    fun fourQuickTapsSkipThirtySeconds() {
        // Taps 1+2 are the double tap, then taps 3 and 4 each skip at once.
        var burst = DoubleTapSeek.startBurst(TapZone.Forward, nowMs = 0)!!.burst
        var skipped = 10_000L
        for (t in listOf(300L, 600L)) {
            val step = DoubleTapSeek.continueBurst(burst, TapZone.Forward, t)!!
            burst = step.burst
            skipped += step.seekByMs
        }
        assertEquals(30_000L, skipped)
        assertEquals(30_000L, burst!!.totalMs)
    }

    @Test
    fun aBurstEndsAfterAPause() {
        val burst = DoubleTapSeek.startBurst(TapZone.Back, nowMs = 0)!!.burst
        assertNull(DoubleTapSeek.continueBurst(burst, TapZone.Back, DoubleTapSeek.BURST_WINDOW_MS + 1))
        assertNull(DoubleTapSeek.continueBurst(null, TapZone.Back, 10))
    }

    @Test
    fun tappingTheOtherSideTurnsAround() {
        val burst = DoubleTapSeek.startBurst(TapZone.Forward, nowMs = 0)!!.burst
        val step = DoubleTapSeek.continueBurst(burst, TapZone.Back, 200)!!
        assertEquals(-10_000L, step.seekByMs)
        assertEquals(TapZone.Back, step.burst!!.zone)
        assertEquals(10_000L, step.burst!!.totalMs)
    }

    @Test
    fun theMiddleEndsABurstWithoutSeeking() {
        val burst = DoubleTapSeek.startBurst(TapZone.Forward, nowMs = 0)!!.burst
        val step = DoubleTapSeek.continueBurst(burst, TapZone.Middle, 200)!!
        assertEquals(0L, step.seekByMs)
        assertNull(step.burst)
    }
}
