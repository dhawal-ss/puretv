package com.puretv.twitch.desktop.player

import java.awt.Point
import java.awt.Rectangle
import javax.swing.JPanel
import kotlin.test.Test
import kotlin.test.assertEquals

class SurfacePlacementTest {
    @Test fun theOriginAddsUpEveryLightweightPanelUpToTheNativeOne() {
        val native = JPanel(null).apply { setBounds(500, 500, 2000, 1200) }
        val card = JPanel(null).apply { setBounds(1600, 900, 332, 242) }
        val wrapper = JPanel(null).apply { setBounds(6, 6, 320, 180) }
        val slot = JPanel(null).apply { setBounds(0, 0, 320, 180) }
        native.add(card)
        card.add(wrapper)
        wrapper.add(slot)
        // The native window's own place does not count: native children are placed inside it.
        assertEquals(Point(1606, 906), SurfacePlacement.nativeOrigin(slot) { it !== native })
    }

    @Test fun aCardThatGrewUpwardsMovesTheVideoWithIt() {
        // The bug this is for: the card grew taller (its bar easing in) and so moved up while
        // the video stayed where it was first placed, covering the bar.
        val native = JPanel(null)
        val card = JPanel(null).apply { setBounds(1600, 956, 332, 186) }
        val slot = JPanel(null).apply { setBounds(6, 6, 320, 180) }
        native.add(card)
        card.add(slot)
        val placed = SurfacePlacement.nativeOrigin(slot) { it !== native }
        card.setBounds(1600, 900, 332, 242)
        val now = SurfacePlacement.nativeOrigin(slot) { it !== native }
        assertEquals(Point(1606, 906), now)
        val fitting = Rectangle(0, 0, 320, 180)
        assertEquals(SurfacePlacement.Step.NUDGE, SurfacePlacement.step(placed, now, fitting, 320, 180))
        assertEquals(SurfacePlacement.Step.NONE, SurfacePlacement.step(now, now, fitting, 320, 180))
    }

    @Test fun aCanvasOfAnotherSizeIsReshaped() {
        val at = Point(10, 10)
        assertEquals(SurfacePlacement.Step.RESHAPE, SurfacePlacement.step(at, at, Rectangle(0, 0, 1280, 720), 320, 180))
        assertEquals(SurfacePlacement.Step.RESHAPE, SurfacePlacement.step(at, at, Rectangle(0, 40, 320, 180), 320, 180))
        // Never placed since it moved in: put it in place even if it looks right.
        assertEquals(SurfacePlacement.Step.NUDGE, SurfacePlacement.step(null, at, Rectangle(0, 0, 320, 180), 320, 180))
    }
}
