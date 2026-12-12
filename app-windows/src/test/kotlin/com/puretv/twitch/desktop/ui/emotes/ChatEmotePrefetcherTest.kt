package com.puretv.twitch.desktop.ui.emotes

import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.EmoteLayer
import com.puretv.twitch.core.model.EmoteProvider
import com.puretv.twitch.core.model.MessagePart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals

class ChatEmotePrefetcherTest {
    private fun line(id: String, vararg parts: MessagePart) = ChatMessage(
        id = id, channel = "c", username = "u", displayName = "u", color = "", message = "",
        parsedParts = parts.toList(), badges = emptyList(), timestamp = 0,
        isSubscriber = false, isModerator = false, isBroadcaster = false,
    )

    private fun emote(name: String, animated: Boolean = false, overlays: List<EmoteLayer> = emptyList()) =
        MessagePart.ThirdPartyEmote(
            "https://cdn.7tv.app/emote/$name/3x.webp", name, EmoteProvider.SEVENTV, animated, overlays,
            staticUrl = if (animated) "https://cdn.7tv.app/emote/$name/3x_static.webp" else null,
        )

    /** Records each download and holds it open until [release]. */
    private class GatedDownloader : EmoteDownloader {
        val started = mutableListOf<String>()
        private val gates = mutableListOf<CompletableDeferred<Boolean>>()
        override suspend fun download(url: String): Boolean {
            started += url
            val gate = CompletableDeferred<Boolean>().also { gates += it }
            return gate.await()
        }
        fun release(ok: Boolean = true) = gates.forEach { it.complete(ok) }.also { gates.clear() }
    }

    @Test
    fun newestFirstBoundedAndOncePerUrl() {
        val scope = TestScope(StandardTestDispatcher())
        val downloader = GatedDownloader()
        val prefetcher = ChatEmotePrefetcher(scope, downloader, maxInFlight = 2)

        val messages = listOf(line("1", emote("a")), line("2", emote("b")), line("3", emote("c"), emote("a")))
        prefetcher.offer(messages, animate = true)
        scope.runCurrent()
        assertEquals(listOf("c", "a"), downloader.started.map(::emoteName), "newest line first, two at a time")

        prefetcher.offer(messages, animate = true)
        downloader.release()
        scope.runCurrent()
        assertEquals(listOf("c", "a", "b"), downloader.started.map(::emoteName), "each url only once")
    }

    @Test
    fun aFailedDownloadIsTriedAgainLater() {
        val scope = TestScope(StandardTestDispatcher())
        val downloader = GatedDownloader()
        val prefetcher = ChatEmotePrefetcher(scope, downloader)

        prefetcher.offer(listOf(line("1", emote("a"))), animate = true)
        scope.runCurrent()
        downloader.release(ok = false)
        scope.advanceUntilIdle()
        prefetcher.offer(listOf(line("1", emote("a"))), animate = true)
        scope.runCurrent()

        assertEquals(listOf("a", "a"), downloader.started.map(::emoteName))
    }

    @Test
    fun loadsWhatTheRowWillDraw() {
        val overlay = EmoteLayer("https://cdn.7tv.app/emote/zw/3x.webp", "zw", EmoteProvider.SEVENTV, true, "https://cdn.7tv.app/emote/zw/3x_static.webp")
        val urls = mutableListOf<String>()
        chatEmoteUrls(line("1", emote("cat", animated = true, overlays = listOf(overlay)), MessagePart.Text(" hi")), animate = false, urls)
        assertEquals(
            listOf("https://cdn.7tv.app/emote/cat/3x_static.webp", "https://cdn.7tv.app/emote/zw/3x_static.webp"),
            urls,
            "with animation off, the stills",
        )
        urls.clear()
        chatEmoteUrls(line("1", emote("cat", animated = true)), animate = true, urls)
        assertEquals(listOf("https://cdn.7tv.app/emote/cat/3x.webp"), urls)
    }

    private fun emoteName(url: String) = url.substringAfter("/emote/").substringBefore('/')
}
