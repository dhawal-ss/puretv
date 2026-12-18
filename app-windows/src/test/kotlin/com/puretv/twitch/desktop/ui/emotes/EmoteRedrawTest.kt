package com.puretv.twitch.desktop.ui.emotes

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.Canvas
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.puretv.twitch.desktop.ui.testing.redrawsPerSecond
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import kotlin.test.Test
import kotlin.test.assertTrue

/** How often a chat full of animated emotes makes the window redraw. */
class EmoteRedrawTest {
    private fun solid(color: Color): ImageBitmap {
        val bitmap = Bitmap()
        bitmap.allocPixels(ImageInfo.makeN32Premul(8, 8))
        bitmap.erase(color.toArgb())
        return bitmap.asComposeImageBitmap()
    }

    @Test fun theWindowRedrawsOnlyWhenAnEmoteChangesFrame() {
        val cache = EmoteFrameCache(HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) }))
        // Twelve copies of one emote at 100 ms a frame: ten frame changes a second.
        cache.putForTest("e", AnimatedEmoteFrames(listOf(solid(Color.Red), solid(Color.Blue)), listOf(100, 100)))
        // The old clock redrew on every pass the window offered, however slow the machine: per pass.
        val before = redrawsPerSecond { Column { repeat(12) { OldClockEmote() } } }
        // The new one redraws when a frame changes, which follows real time: per real second.
        val after = redrawsPerSecond(perWallSecond = true) {
            val clock = rememberEmoteClock()
            CompositionLocalProvider(LocalEmoteFrameCache provides cache, LocalEmoteClock provides clock) {
                Column { repeat(12) { AnimatedEmote("e", "e", Modifier.size(8.dp)) { _, _, _, _ -> } } }
            }
        }
        println("12 animated emotes at 10 frames a second, window redraws per second: before=$before after=$after")
        // Ten frame changes a second; a loaded test machine adds a few stray frames.
        assertTrue(after <= 24, "about one redraw per frame change: $after")
        assertTrue(after * 2 <= before, "before=$before after=$after")
    }

    /** The clock as it was: a write every 20 ms while any emote is on screen. */
    @androidx.compose.runtime.Composable
    private fun OldClockEmote() {
        val elapsed = remember { mutableLongStateOf(0L) }
        LaunchedEffect(Unit) {
            val origin = System.nanoTime()
            while (true) {
                elapsed.longValue = (System.nanoTime() - origin) / 1_000_000
                delay(20)
            }
        }
        val value by elapsed
        Canvas(Modifier.size(8.dp)) { drawRect(if ((value / 100) % 2 == 0L) Color.Red else Color.Blue) }
    }
}
