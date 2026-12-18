package com.puretv.twitch.desktop.ui.emotes

import com.puretv.twitch.core.emotes.EmoteSource
import com.puretv.twitch.core.emotes.PickableEmote
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals

class PickerEmoteWarmerTest {
    private fun seventv(id: String, animated: Boolean) = PickableEmote(
        code = id,
        imageUrl = "https://cdn.7tv.app/emote/$id/3x.webp",
        animated = animated,
        source = EmoteSource.SEVENTV,
        staticUrl = if (animated) "https://cdn.7tv.app/emote/$id/3x_static.webp" else null,
    )

    private class GatedDownloader : EmoteDownloader {
        val started = mutableListOf<String>()
        private val gates = mutableListOf<CompletableDeferred<Boolean>>()
        override suspend fun download(url: String): Boolean {
            started += url
            return CompletableDeferred<Boolean>().also { gates += it }.await()
        }
        fun release() = gates.toList().forEach { it.complete(true) }.also { gates.clear() }
    }

    @Test fun loadsStillsNotAnimatedFiles() {
        val scope = TestScope(StandardTestDispatcher())
        val downloader = GatedDownloader()
        PickerEmoteWarmer(scope, downloader).offer(listOf(seventv("a", animated = true), seventv("b", animated = false)))
        scope.runCurrent()
        assertEquals(
            listOf("https://cdn.7tv.app/emote/a/3x_static.webp", "https://cdn.7tv.app/emote/b/3x.webp"),
            downloader.started,
        )
    }

    @Test fun keepsPickerOrderAndAFewAtATime() {
        val scope = TestScope(StandardTestDispatcher())
        val downloader = GatedDownloader()
        val emotes = (1..10).map { seventv("e$it", animated = false) }
        PickerEmoteWarmer(scope, downloader, maxInFlight = 3).offer(emotes)
        scope.runCurrent()
        assertEquals(emotes.take(3).map { it.imageUrl }, downloader.started)
        repeat(4) { downloader.release(); scope.runCurrent() }
        assertEquals(emotes.map { it.imageUrl }, downloader.started)
    }

    @Test fun eachUrlOnceWhenTheListIsOfferedAgain() {
        val scope = TestScope(StandardTestDispatcher())
        val downloader = GatedDownloader()
        val warmer = PickerEmoteWarmer(scope, downloader)
        val emotes = listOf(seventv("a", animated = false), seventv("b", animated = true))
        warmer.offer(emotes)
        scope.runCurrent(); downloader.release(); scope.advanceUntilIdle()
        // A 7TV update republishes the list with one emote added.
        warmer.offer(emotes + seventv("c", animated = false))
        scope.runCurrent(); downloader.release(); scope.advanceUntilIdle()
        assertEquals(3, downloader.started.size)
        assertEquals("https://cdn.7tv.app/emote/c/3x.webp", downloader.started.last())
    }
}
