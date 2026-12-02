package com.puretv.twitch.desktop.ui.emotes

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import coil3.disk.DiskCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import org.jetbrains.skia.Bitmap
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Issue #45: Twitch emotes arrive as bare ids, and the CDN serves a GIF for the animated ones.
 * Chat probes them: once Coil has the file, it is read back from Coil's disk cache (never
 * downloaded) and played if it moves.
 */
class TwitchEmoteProbeTest {
    private val dir = Files.createTempDirectory("emote-probe").toFile()
    private val disk = DiskCache.Builder().directory(dir.toOkioPath()).maxSizeBytes(1024 * 1024).build()
    private var downloads = 0
    private val http = HttpClient(MockEngine { downloads++; respondError(HttpStatusCode.NotFound) })

    @AfterTest fun cleanup() {
        http.close()
        dir.deleteRecursively()
    }

    /** Stores [bytes] for [url] the way Coil's network fetcher does. */
    private fun cacheOnDisk(url: String, bytes: ByteArray) {
        val editor = disk.openEditor(url)!!
        disk.fileSystem.write(editor.data) { write(bytes) }
        editor.commit()
    }

    @Test fun anAnimatedTwitchEmotePlaysFromTheDiskCache() {
        val url = "https://static-cdn.jtvnw.net/emoticons/v2/emotesv2_x/default/dark/2.0"
        cacheOnDisk(url, testGif(frames = 2, size = 16, delayCs = 10))
        val cache = EmoteFrameCache(http, disk)
        val scene = ImageComposeScene(width = 8, height = 8, coroutineContext = Dispatchers.Unconfined) {
            CompositionLocalProvider(LocalEmoteFrameCache provides cache, LocalEmoteClock provides rememberEmoteClock()) {
                AnimatedEmote(url, "x", Modifier.size(8.dp), probe = true) { _, _, _, onLoaded ->
                    // Stands in for Coil reporting that the still image has loaded.
                    LaunchedEffect(Unit) { onLoaded() }
                }
            }
        }
        try {
            val seen = HashSet<Int>()
            val deadline = System.nanoTime() + 5_000_000_000L
            var time = 0L
            val red = Color.Red.toArgb()
            val blue = Color.Blue.toArgb()
            while (System.nanoTime() < deadline && !(red in seen && blue in seen)) {
                seen += Bitmap.makeFromImage(scene.render(time)).getColor(4, 4)
                time += 16_000_000L
                Thread.sleep(16)
            }
            assertTrue(red in seen && blue in seen, "frames drawn: $seen")
            assertEquals(0, downloads, "a probe never downloads")
        } finally {
            scene.close()
        }
    }

    @Test fun aStillTwitchEmoteIsRememberedAsStatic() = runBlocking {
        val url = "https://static-cdn.jtvnw.net/emoticons/v2/25/default/dark/2.0"
        // A 1x1 PNG, as Twitch serves for emotes that do not move.
        cacheOnDisk(url, Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAC0lEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
        ))
        val cache = EmoteFrameCache(http, disk)
        assertNull(cache.frames(url, download = false))
        assertTrue(cache.isStatic(url))
        assertEquals(0, downloads)
    }

    @Test fun aProbeMissIsNotRememberedOrDownloaded() = runBlocking {
        val cache = EmoteFrameCache(http, disk)
        val url = "https://static-cdn.jtvnw.net/emoticons/v2/emotesv2_y/default/dark/2.0"
        assertNull(cache.frames(url, download = false))
        assertEquals(false, cache.isStatic(url), "not on disk yet: a later probe must try again")
        assertEquals(0, downloads)
    }
}
