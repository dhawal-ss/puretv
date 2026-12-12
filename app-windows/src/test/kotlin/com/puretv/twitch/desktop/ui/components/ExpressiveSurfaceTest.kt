package com.puretv.twitch.desktop.ui.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A hover runs its corner, fill and lift springs in the layer and draw phases: sweeping the
 * pointer across a grid must not recompose the cards it passes (the old modifier read the
 * springs in composition, so every frame of a hover, about 16 at 60 Hz, recomposed the card).
 */
class ExpressiveSurfaceTest {
    private var compositions = 0

    @Composable
    private fun Card() {
        SideEffect { compositions++ }
        val interaction = remember { MutableInteractionSource() }
        Box(
            Modifier.size(100.dp).expressiveClickable(
                interaction = interaction,
                onClick = {},
                restRadius = 10.dp,
                hoverRadius = 30.dp,
                color = Color.Red,
                hoverColor = Color.Blue,
                lift = 4.dp,
            ),
        )
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test fun hoverAnimatesWithoutRecomposing() {
        val scene = ImageComposeScene(width = 100, height = 100, coroutineContext = Dispatchers.Unconfined) { Card() }
        try {
            var time = 0L
            fun frames(n: Int): Bitmap {
                var last = scene.render(time)
                repeat(n - 1) { time += 16_666_667L; last = scene.render(time) }
                return Bitmap.makeFromImage(last)
            }
            val resting = frames(3).getColor(50, 50)
            assertEquals(Color.Red.toArgb(), resting)
            val settled = compositions

            scene.sendPointerEvent(PointerEventType.Enter, Offset(50f, 50f))
            scene.sendPointerEvent(PointerEventType.Move, Offset(50f, 50f))
            val hovered = frames(40).getColor(50, 50)
            scene.sendPointerEvent(PointerEventType.Exit, Offset(-5f, -5f))
            val left = frames(40).getColor(50, 50)

            // The fill followed the pointer in and out...
            assertEquals(Color.Blue.toArgb(), hovered)
            assertEquals(Color.Red.toArgb(), left)
            // ...and nothing was composed again for it.
            println("card compositions during a hover in and out: ${compositions - settled}")
            assertTrue(compositions - settled == 0, "recomposed ${compositions - settled} times")
        } finally {
            scene.close()
        }
    }
}
