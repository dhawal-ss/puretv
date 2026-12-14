package com.puretv.twitch.desktop.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals

/** The chat column's width rules: limits, the video's minimum, drags and the snap to the default. */
class ChatLayoutTest {
    @Test fun aWideWindowKeepsTheRequestedWidth() {
        assertEquals(340f, ChatLayout.clampWidth(340f, availableDp = 1600f))
        assertEquals(500f, ChatLayout.clampWidth(500f, availableDp = 1600f))
    }

    @Test fun widthStaysInsideItsLimits() {
        assertEquals(ChatLayout.MIN_W, ChatLayout.clampWidth(100f, availableDp = 1600f))
        assertEquals(ChatLayout.MAX_W, ChatLayout.clampWidth(900f, availableDp = 2400f))
    }

    @Test fun theVideoKeepsItsMinimumWhileThereIsRoom() {
        // 900dp to share: chat may take at most 900 - 480.
        assertEquals(420f, ChatLayout.clampWidth(600f, availableDp = 900f))
    }

    @Test fun aVeryNarrowWindowStillShowsChatAtItsMinimumButNeverWiderThanTheWindow() {
        assertEquals(ChatLayout.MIN_W, ChatLayout.clampWidth(340f, availableDp = 600f))
        assertEquals(200f, ChatLayout.clampWidth(340f, availableDp = 200f))
    }

    @Test fun dragsWidenAndNarrowWithinTheLimits() {
        assertEquals(360f, ChatLayout.dragTo(340f, 20f, maxDp = 600f))
        assertEquals(ChatLayout.MIN_W, ChatLayout.dragTo(270f, -50f, maxDp = 600f))
        assertEquals(420f, ChatLayout.dragTo(410f, 50f, maxDp = 420f))
        // A window too narrow for the video's minimum still lets chat sit at its own.
        assertEquals(ChatLayout.MIN_W, ChatLayout.dragTo(300f, 50f, maxDp = 100f))
    }

    @Test fun aDragEndingNearTheDefaultLandsOnIt() {
        assertEquals(ChatLayout.DEFAULT_W, ChatLayout.snap(334f))
        assertEquals(ChatLayout.DEFAULT_W, ChatLayout.snap(349f))
        assertEquals(355f, ChatLayout.snap(355f))
    }

    @Test fun oddSavedWidthsLoadSafely() {
        assertEquals(ChatLayout.DEFAULT_W, ChatLayout.sanitize(Float.NaN))
        assertEquals(ChatLayout.DEFAULT_W, ChatLayout.sanitize(Float.POSITIVE_INFINITY))
        assertEquals(ChatLayout.MAX_W, ChatLayout.sanitize(5000f))
        assertEquals(ChatLayout.MIN_W, ChatLayout.sanitize(10f))
    }
}
