package com.puretv.twitch.desktop.ui.emotes

import com.puretv.twitch.core.emotes.PickableEmote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore

/**
 * Fills the disk cache with the emote picker's images while the stream plays, so the
 * picker opens full instead of loading tile by tile.
 *
 * Only the stills: an animated 7TV emote's own file runs from a few hundred KB to about
 * 2 MB, and a channel can have hundreds, so loading them all would cost hundreds of MB.
 * Its still is a few KB. The picker shows the still at once and plays the animation
 * when the tile's own download of it lands (see [AnimatedEmote]'s stillUrl).
 *
 * In picker order (channel emotes first), each url once per screen, at most
 * [maxInFlight] at a time so the stream and chat keep the bandwidth. Lives in [scope],
 * so leaving the stream stops it.
 */
class PickerEmoteWarmer(
    private val scope: CoroutineScope,
    private val downloader: EmoteDownloader,
    maxInFlight: Int = MAX_IN_FLIGHT,
) {
    private val lock = Any()
    private val permits = Semaphore(maxInFlight)
    private val started = HashSet<String>()
    private val pending = ArrayDeque<String>()

    /** Queues the still of every emote in [emotes] not queued yet, in their order. */
    fun offer(emotes: List<PickableEmote>) {
        synchronized(lock) {
            for (emote in emotes) {
                if (started.size >= MAX_URLS) break
                val url = pickerStillUrl(emote)
                if (started.add(url)) pending.addLast(url)
            }
        }
        pump()
    }

    private fun pump() {
        while (true) {
            if (!permits.tryAcquire()) return
            val url = synchronized(lock) { pending.removeFirstOrNull() }
            if (url == null) {
                permits.release()
                if (synchronized(lock) { pending.isEmpty() }) return else continue
            }
            scope.launch {
                try {
                    downloader.download(url)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The tile loads it itself when the picker opens.
                } finally {
                    permits.release()
                }
                pump()
            }
        }
    }

    private companion object {
        const val MAX_IN_FLIGHT = 3
        /** More than any channel's picker; a bound in case a set is huge. */
        const val MAX_URLS = 3000
    }
}

/** The image a picker tile shows first: the still of an animated emote, else the emote itself. */
internal fun pickerStillUrl(emote: PickableEmote): String =
    if (emote.animated && emote.staticUrl != null) emote.staticUrl!! else emote.imageUrl
