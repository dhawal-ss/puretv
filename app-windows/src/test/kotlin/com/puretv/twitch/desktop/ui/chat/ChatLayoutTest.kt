package com.puretv.twitch.desktop.ui.chat

import com.puretv.twitch.core.model.ChatOverlayBounds
import com.puretv.twitch.desktop.ui.PlayerMode
import com.puretv.twitch.desktop.ui.chat.ChatLayout.Grip
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test fun theDefaultFloatsOnTheRightWithRoomToMove() {
        assertEquals(Rectangle(848, 140, 340, 520), ChatLayout.overlayRect(1200, 800, null, 340f))
    }

    @Test fun moveReachesEveryCornerAndTheMiddle() {
        val start = Rectangle(100, 100, 400, 300)
        for (x in listOf(0, 400, 800)) for (y in listOf(0, 250, 500)) {
            val moved = ChatLayout.dragOverlay(1200, 800, start, Grip.MOVE, x - 100, y - 100)
            assertEquals(Rectangle(x, y, 400, 300), moved)
            val saved = ChatLayout.saveOverlay(1200, 800, moved, null, Grip.MOVE)
            assertEquals(moved, ChatLayout.overlayRect(1200, 800, saved, 250f))
        }
        assertEquals(Rectangle(0, 500, 400, 300), ChatLayout.dragOverlay(1200, 800, start, Grip.MOVE, -900, 900))
    }

    @Test fun everyResizeGripAnchorsItsOppositeAndAllowsMoreThanHalfThePlayer() {
        val start = Rectangle(300, 200, 400, 300)
        for (grip in Grip.entries.filter { it != Grip.MOVE }) {
            val larger = ChatLayout.dragOverlay(1200, 800, start, grip, grip.horizontal * 2000, grip.vertical * 2000)
            assertEquals(if (grip.horizontal < 0) 0 else 300, larger.x, grip.name)
            assertEquals(if (grip.vertical < 0) 0 else 200, larger.y, grip.name)
            assertEquals(if (grip.horizontal > 0) 1200 else 700, larger.x + larger.width, grip.name)
            assertEquals(if (grip.vertical > 0) 800 else 500, larger.y + larger.height, grip.name)
            val smaller = ChatLayout.dragOverlay(1200, 800, start, grip, -grip.horizontal * 2000, -grip.vertical * 2000)
            assertEquals(if (grip.horizontal == 0) 400 else ChatLayout.MIN_OVERLAY_W, smaller.width, grip.name)
            assertEquals(if (grip.vertical == 0) 300 else ChatLayout.MIN_OVERLAY_H, smaller.height, grip.name)
        }
    }

    @Test fun fittingASmallerWindowDoesNotDestroyAFullScreenPreference() {
        val saved = ChatOverlayBounds(1f, 0.5f, 850, 480)
        val fitted = ChatLayout.overlayRect(680, 700, saved, 340f)
        assertEquals(Rectangle(0, 110, 680, 480), fitted)
        val moved = ChatLayout.dragOverlay(680, 700, fitted, Grip.MOVE, 30, 110)
        val kept = ChatLayout.saveOverlay(680, 700, moved, saved, Grip.MOVE)
        assertEquals(Rectangle(1070, 600, 850, 480), ChatLayout.overlayRect(1920, 1080, kept, 340f))
        val tiny = ChatLayout.overlayRect(150, 170, saved, 340f)
        assertEquals(Rectangle(0, 0, 150, 170), tiny)
        for (grip in Grip.entries) assertEquals(tiny, ChatLayout.dragOverlay(150, 170, tiny, grip, 40, -60))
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
