package com.puretv.twitch.desktop.ui.chat

import com.puretv.twitch.desktop.ui.PlayerMode
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        assertEquals(ChatLayout.MIN_W, ChatLayout.dragTo(270f, -100f, maxDp = 600f))
        assertEquals(420f, ChatLayout.dragTo(410f, 50f, maxDp = 420f))
        // A window too narrow for the video's minimum still lets chat sit at its own.
        assertEquals(ChatLayout.MIN_W, ChatLayout.dragTo(300f, 50f, maxDp = 100f))
    }

    @Test fun aDragEndingNearTheDefaultLandsOnIt() {
        assertEquals(ChatLayout.DEFAULT_W, ChatLayout.snap(334f))
        assertEquals(ChatLayout.DEFAULT_W, ChatLayout.snap(349f))
        assertEquals(355f, ChatLayout.snap(355f))
    }

    @Test fun placementsAreSavedByKeyAndUnknownOnesSitBeside() {
        for (p in ChatPlacement.entries) assertEquals(p, ChatPlacement.parse(p.key))
        assertEquals(ChatPlacement.SIDE, ChatPlacement.parse(null))
        assertEquals(ChatPlacement.SIDE, ChatPlacement.parse("floating"))
    }

    @Test fun chatIsOverTheVideoOnlyWhereItCanBeAndWhenItIsAskedFor() {
        assertFalse(ChatLayout.overVideo(ChatPlacement.SIDE, PlayerMode.FULLSCREEN, overlaySupported = true))
        assertTrue(ChatLayout.overVideo(ChatPlacement.OVER_VIDEO, PlayerMode.DEFAULT, overlaySupported = true))
        assertTrue(ChatLayout.overVideo(ChatPlacement.OVER_VIDEO, PlayerMode.THEATER, overlaySupported = true))
        // Beside the video in the normal window, over it in theater and fullscreen.
        assertFalse(ChatLayout.overVideo(ChatPlacement.OVER_VIDEO_IMMERSIVE, PlayerMode.DEFAULT, overlaySupported = true))
        assertTrue(ChatLayout.overVideo(ChatPlacement.OVER_VIDEO_IMMERSIVE, PlayerMode.THEATER, overlaySupported = true))
        assertTrue(ChatLayout.overVideo(ChatPlacement.OVER_VIDEO_IMMERSIVE, PlayerMode.FULLSCREEN, overlaySupported = true))
        // No see-through windows (bare X11, or turned off): always beside.
        assertFalse(ChatLayout.overVideo(ChatPlacement.OVER_VIDEO, PlayerMode.FULLSCREEN, overlaySupported = false))
        // The mini player has no chat.
        assertFalse(ChatLayout.overVideo(ChatPlacement.OVER_VIDEO, PlayerMode.MINI, overlaySupported = true))
    }

    @Test fun oSwitchesBetweenOverAndBeside() {
        assertEquals(ChatPlacement.SIDE, ChatLayout.toggled(overVideoNow = true))
        assertEquals(ChatPlacement.OVER_VIDEO, ChatLayout.toggled(overVideoNow = false))
    }

    @Test fun chatOverTheVideoHugsItsRightEdge() {
        val video = Rectangle(100, 50, 1600, 900)
        assertEquals(Rectangle(100 + 1600 - 340 - 12, 62, 340, 900 - 24), ChatLayout.overlayRect(video, 340f, margin = 12))
    }

    @Test fun chatOverTheVideoTakesAtMostHalfOfIt() {
        val video = Rectangle(0, 0, 1000, 600)
        assertEquals(488, ChatLayout.overlayRect(video, 600f, margin = 12)!!.width)
        assertEquals(ChatLayout.MIN_W.toInt(), ChatLayout.overlayRect(video, 100f, margin = 12)!!.width)
    }

    @Test fun aVideoTooSmallForChatOverItHasNone() {
        assertNull(ChatLayout.overlayRect(Rectangle(0, 0, 200, 600), 340f, margin = 12))
        assertNull(ChatLayout.overlayRect(Rectangle(0, 0, 1200, 120), 340f, margin = 12))
    }

    @Test fun theControlsStepAsideForChatSoTheWindowsNeverOverlap() {
        val video = Rectangle(100, 50, 1600, 900)
        val chat = ChatLayout.overlayRect(video, 340f, margin = 12)!!
        val controls = ChatLayout.controlsRect(video, chat, gap = 12)
        assertEquals(Rectangle(100, 50, chat.x - 12 - 100, 900), controls)
        assertFalse(controls.intersects(chat))
        assertEquals(video, ChatLayout.controlsRect(video, null, gap = 12))
    }

    @Test fun oddSavedWidthsLoadSafely() {
        assertEquals(ChatLayout.DEFAULT_W, ChatLayout.sanitize(Float.NaN))
        assertEquals(ChatLayout.DEFAULT_W, ChatLayout.sanitize(Float.POSITIVE_INFINITY))
        assertEquals(ChatLayout.MAX_W, ChatLayout.sanitize(5000f))
        assertEquals(ChatLayout.MIN_W, ChatLayout.sanitize(10f))
    }
}

class ChatLayoutSliderTest {
    @Test fun theNarrowestChatIsAboutTwoHundredDp() {
        assertEquals(200f, ChatLayout.MIN_W)
    }

    @Test fun theSliderEndsAreTheMinimumAndMaximum() {
        assertEquals(ChatLayout.MIN_W, ChatLayout.widthForSlider(0f))
        assertEquals(ChatLayout.MAX_W, ChatLayout.widthForSlider(1f))
        assertEquals(0f, ChatLayout.sliderFraction(ChatLayout.MIN_W))
        assertEquals(1f, ChatLayout.sliderFraction(ChatLayout.MAX_W))
    }

    @Test fun nearTheDefaultTheSliderLandsOnIt() {
        assertEquals(ChatLayout.DEFAULT_W, ChatLayout.widthForSlider(ChatLayout.sliderFraction(ChatLayout.DEFAULT_W + 6f)))
    }

    @Test fun aSavedWidthRoundTripsThroughTheSlider() {
        assertEquals(450f, ChatLayout.widthForSlider(ChatLayout.sliderFraction(450f)))
    }

    @Test fun outOfRangeFractionsAreHeld() {
        assertEquals(ChatLayout.MIN_W, ChatLayout.widthForSlider(-3f))
        assertEquals(ChatLayout.MAX_W, ChatLayout.widthForSlider(9f))
    }
}
