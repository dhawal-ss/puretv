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
fun redrawsPerSecond(
    /**
     * Divide by the wall time that really passed. For content that changes with real time
     * (an emote's frames follow System.nanoTime): on a slow machine the 60 sleeps below take
     * longer than a second, more frame changes land in them, and an unscaled count read high
     * (it failed CI on a macOS runner). Content driven by the scene's frame clock is counted
     * per pass, as before.
     */
    perWallSecond: Boolean = false,
    content: @Composable () -> Unit,
): Int {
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
        var countedFrom = 0L
        // The first ten frames let composition, layout and loads settle; then a second is counted.
        repeat(70) { i ->
            if (i == 10) {
                frames = 0
                countedFrom = System.nanoTime()
            }
            if (dirty.getAndSet(false)) {
                frames++
                scene.render(canvas, time)
            }
            time += 16_666_667L
            Thread.sleep(16)
        }
        if (!perWallSecond) return frames
        val elapsedMs = (System.nanoTime() - countedFrom) / 1_000_000
        return (frames * 1000L / elapsedMs.coerceAtLeast(1)).toInt()
    } finally {
        scene.close()
    }
}
