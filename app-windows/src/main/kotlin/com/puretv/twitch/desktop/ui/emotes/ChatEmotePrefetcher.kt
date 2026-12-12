package com.puretv.twitch.desktop.ui.emotes

import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore

/** Downloads one emote image into the shared disk cache; false when it failed. */
fun interface EmoteDownloader {
    suspend fun download(url: String): Boolean
}

/**
 * Through the app's Coil loader, so the file lands in the same disk cache, under the
 * same key, that chat rows and the animated-emote decoder read from. Kept out of the
 * memory cache: a busy chat would push out images on screen for ones not drawn yet.
 */
object CoilEmoteDownloader : EmoteDownloader {
    override suspend fun download(url: String): Boolean {
        val loader = SingletonImageLoader.get(PlatformContext.INSTANCE)
        // Already on disk (this session or an earlier one): nothing to fetch or decode.
        loader.diskCache?.openSnapshot(url)?.use { return true }
        val request = ImageRequest.Builder(PlatformContext.INSTANCE)
            .data(url)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()
        return loader.execute(request) is SuccessResult
    }
}

/**
 * Starts each new chat emote's download once, outside any chat row (issue #50).
 *
 * A row's image request is cancelled when the row leaves composition, and desktop
 * chat keeps only its last 200 rows, so in a busy channel rows scroll away within
 * seconds. Animated 7TV emotes run from a few hundred KB to almost 2 MB, all from one
 * host, so a row's download was often cancelled part way and restarted by the next
 * row, and the emote never appeared. These downloads belong to the screen instead:
 * they finish into the disk cache, and rows then load from disk.
 *
 * Newest first, at most [maxInFlight] at once (the rows' own requests share the
 * host), each url once per screen. Lives in [scope], so leaving the stream stops it.
 */
class ChatEmotePrefetcher(
    private val scope: CoroutineScope,
    private val downloader: EmoteDownloader,
    maxInFlight: Int = MAX_IN_FLIGHT,
) {
    private val lock = Any()
    private val permits = Semaphore(maxInFlight)
    // Urls taken this session; a failed one is dropped again so a later line retries it.
    private val started = HashSet<String>()
    // Waiting urls, newest last (taken from the end).
    private val pending = ArrayDeque<String>()

    /**
     * Queues the emotes of the newest [messages] (the screen's rows, oldest first)
     * that have not been started yet. [animate] picks the url the rows will draw:
     * with animation off an animated 7TV emote shows its still.
     */
    fun offer(messages: List<ChatMessage>, animate: Boolean) {
        // In the order they should start: newest line first, left to right within a line.
        val urls = ArrayList<String>()
        for (i in messages.lastIndex downTo maxOf(0, messages.size - WINDOW)) chatEmoteUrls(messages[i], animate, urls)
        if (urls.isEmpty()) return
        synchronized(lock) {
            if (started.size > MAX_REMEMBERED) started.clear()
            val fresh = urls.filter { started.add(it) }
            // Pushed so the first to start ends up last, where pump() takes from.
            for (i in fresh.indices.reversed()) pending.addLast(fresh[i])
            // A flood (a big emote wall) keeps only the newest; the rest load from their rows.
            while (pending.size > MAX_PENDING) started.remove(pending.removeFirst())
        }
        pump()
    }

    /** Starts downloads while there are permits and waiting urls. */
    private fun pump() {
        while (true) {
            if (!permits.tryAcquire()) return
            val url = synchronized(lock) { pending.removeLastOrNull() }
            if (url == null) {
                permits.release()
                // A url queued between the check and the release would otherwise wait
                // for the next offer.
                if (synchronized(lock) { pending.isEmpty() }) return else continue
            }
            scope.launch {
                var ok = false
                try {
                    ok = downloader.download(url)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Counted as a failure below; the row's own request still runs.
                } finally {
                    if (!ok) synchronized(lock) { started.remove(url) }
                    permits.release()
                }
                pump()
            }
        }
    }

    private companion object {
        /** About a fifth of the 16 connections the image client allows per host. */
        const val MAX_IN_FLIGHT = 6
        /** Lines looked at per offer: only the newest few are ever new. */
        const val WINDOW = 40
        const val MAX_PENDING = 200
        const val MAX_REMEMBERED = 4000
    }
}

/**
 * The third-party emote urls a chat line draws, base emotes and overlays, the way
 * the chat row picks them. Twitch's own emotes are left out: they come from another
 * host, are small, and never had this problem.
 */
internal fun chatEmoteUrls(message: ChatMessage, animate: Boolean, out: MutableList<String>) {
    if (message.deleted) return
    for (part in message.parsedParts) {
        when (part) {
            is MessagePart.ThirdPartyEmote -> {
                out += emoteDisplayUrl(part.url, part.staticUrl, part.animated, animate)
                part.overlays.forEach { out += emoteDisplayUrl(it.url, it.staticUrl, it.animated, animate) }
            }
            is MessagePart.TwitchEmote ->
                part.overlays.forEach { out += emoteDisplayUrl(it.url, it.staticUrl, it.animated, animate) }
            is MessagePart.Text -> {}
        }
    }
}

/** The url an emote is drawn from: its still when animation is off and it has one. */
internal fun emoteDisplayUrl(url: String, staticUrl: String?, animated: Boolean, animate: Boolean): String =
    if (animated && !animate && staticUrl != null) staticUrl else url
