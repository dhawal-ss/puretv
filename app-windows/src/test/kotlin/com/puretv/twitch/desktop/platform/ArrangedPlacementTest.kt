package com.puretv.twitch.desktop.platform

import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Telling a snapped window (whose restore rectangle is its pre-snap size) from a plain one. */
class ArrangedPlacementTest {
    private val normal = 1
    private val maximized = 3

    @Test
    fun aPlainWindowGoesBackByItsPlacement() {
        val r = Rectangle(200, 100, 1280, 800)
        assertNull(WindowsNative.arrangedBounds(normal, r, Rectangle(r), 0, 0))
    }

    @Test
    fun aWindowSnappedToHalfTheScreenKeepsItsSnappedRectangle() {
        val snapped = Rectangle(0, 0, 960, 1040)
        val beforeSnap = Rectangle(200, 100, 1280, 800)
        assertEquals(snapped, WindowsNative.arrangedBounds(normal, snapped, beforeSnap, 0, 0))
    }

    @Test
    fun theRestoreRectangleIsReadInWorkspaceCoordinates() {
        // Taskbar on the left, 48 px wide: workspace x 0 is screen x 48.
        val onScreen = Rectangle(248, 100, 1280, 800)
        assertNull(WindowsNative.arrangedBounds(normal, onScreen, Rectangle(200, 100, 1280, 800), 48, 0))
    }

    @Test
    fun aMaximizedWindowIsLeftToItsPlacement() {
        assertNull(WindowsNative.arrangedBounds(maximized, Rectangle(0, 0, 1920, 1040), Rectangle(200, 100, 1280, 800), 0, 0))
    }
}
