package com.puretv.twitch.desktop.ui.testing

import androidx.compose.runtime.Composable
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.scene.CanvasLayersComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.Surface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Counts how many times a second [content] makes its window redraw. The scene renders only
 * when it asks to be invalidated, the way a desktop window does, at most once per 60 Hz
 * frame; on Compose Desktop each of those redraws the whole window.
 */
@OptIn(InternalComposeUiApi::class)
fun redrawsPerSecond(content: @Composable () -> Unit): Int {
    val dirty = AtomicBoolean(true)
    val scene = CanvasLayersComposeScene(
        density = Density(1f),
        size = IntSize(200, 200),
        coroutineContext = Dispatchers.Unconfined,
        invalidate = { dirty.set(true) },
    )
    val canvas = Surface.makeRasterN32Premul(200, 200).canvas.asComposeCanvas()
    scene.setContent(content)
    try {
        var time = 0L
        var frames = 0
        // The first ten frames let composition, layout and loads settle; then a second is counted.
        repeat(70) { i ->
            if (i == 10) frames = 0
            if (dirty.getAndSet(false)) {
                frames++
                scene.render(canvas, time)
            }
            time += 16_666_667L
            Thread.sleep(16)
        }
        return frames
    } finally {
        scene.close()
    }
}
