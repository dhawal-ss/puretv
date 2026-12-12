package com.puretv.twitch.android.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerLayoutTest {
    @Test
    fun aDragRightShrinksThePaneWithinItsLimits() {
        assertEquals(0.4f, splitAfterDrag(0.5f, 100f, 1000f, 0.2f, 0.7f), 0.0001f)
        assertEquals(0.7f, splitAfterDrag(0.5f, -500f, 1000f, 0.2f, 0.7f), 0.0001f)
        assertEquals(0.2f, splitAfterDrag(0.5f, 900f, 1000f, 0.2f, 0.7f), 0.0001f)
    }

    @Test
    fun noWidthYetKeepsTheShare() {
        assertEquals(0.5f, splitAfterDrag(0.5f, 10f, 0f, 0.2f, 0.7f), 0.0001f)
    }
}
