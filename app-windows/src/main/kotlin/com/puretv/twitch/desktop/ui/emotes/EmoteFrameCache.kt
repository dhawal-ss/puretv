package com.puretv.twitch.desktop.ui.emotes

import coil3.disk.DiskCache
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/**
 * URL-keyed cache of decoded animated emote frames. Decodes each emote ONCE and shares the
 * immutable result across every on-screen instance. Returns null for static/failed images so
 * the caller falls back to the static (Coil) path. LRU-bounded by entry count and by the
 * frames' pixel bytes (audit 2.5), so a few long or wide emotes cannot pile up native memory.
 *
 * Urls found to be still images are remembered in a separate, larger set. Chat probes every
 * Twitch emote (IRC does not say which ones are animated) and almost all of them are static;
 * they must not take slots from animated frames and push those out to be decoded again.
 *
 * NATIVE-MEMORY SAFETY (audit P0-5). Each cached entry holds off-heap skia Images. Simply
 * dropping the Java reference on LRU eviction leaks that native memory until a heap GC runs
 * (GC is heap-, not native-, pressure driven). But an on-screen [AnimatedEmote] only fetches
 * via [frames] ONCE (in a LaunchedEffect), so a still-rendered entry can become the LRU eldest
 * and be evicted WHILE in use — closing it then would be a use-after-free. So callers
 * [retain]/[release] around their render lifetime, and an evicted entry's native memory is
 * freed only once its live-render count reaches zero.
 */
class EmoteFrameCache(
    private val httpClient: HttpClient,
    /**
     * Coil's disk cache, shared with the app's image loader. The static fallback
     * shown while frames decode is loaded through Coil, which stores the file
     * there; reading it back means an emote already on disk (from this session
     * or an earlier one) is never downloaded a second time.
     */
    private val diskCache: DiskCache? = null,
    private val maxEntries: Int = 256,
    private val maxBytes: Long = 64L * 1024 * 1024,
) {
    private val lock = Any()

    // How many composables are currently rendering each url (retain/release). Guards an
    // evicted entry from being closed while still on screen.
    private val refs = HashMap<String, Int>()

    // Entries evicted from [cache] while still referenced; closed when refs hit zero.
    private val pendingClose = HashMap<String, AnimatedEmoteFrames>()

    // Decoded frames, least recently used first, and the pixel bytes they hold.
    private val cache = LinkedHashMap<String, AnimatedEmoteFrames>(16, 0.75f, true)
    private var cachedBytes = 0L

    // Urls whose image turned out to be static, least recently used first.
    private val static = object : LinkedHashMap<String, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>) = size > MAX_STATIC
    }

    /** Adds [frames] for [url], then evicts least-recently-used entries until within budget. Holds [lock]. */
    private fun put(url: String, frames: AnimatedEmoteFrames) {
        cache.put(url, frames)?.let { replaced -> cachedBytes -= replaced.byteSize; free(url, replaced) }
        cachedBytes += frames.byteSize
        val entries = cache.entries.iterator()
        // The entry just added always stays, even when it alone is over the byte budget.
        while ((cache.size > maxEntries || cachedBytes > maxBytes) && cache.size > 1 && entries.hasNext()) {
            val (key, victim) = entries.next()
            if (key == url) continue
            entries.remove()
            cachedBytes -= victim.byteSize
            free(key, victim)
        }
    }

    /**
     * Frees an entry that left the cache. Safe now only if nobody is rendering it; otherwise
     * the close waits for the last release() so pixels are never freed mid-draw. Holds [lock].
     */
    private fun free(url: String, frames: AnimatedEmoteFrames) {
        if ((refs[url] ?: 0) <= 0) frames.close() else pendingClose[url] = frames
    }

    /** Mark that a composable will render [url]'s frames. Pairs with [release]. */
    fun retain(url: String) = synchronized(lock) { refs[url] = (refs[url] ?: 0) + 1 }

    /** A composable stopped rendering [url]. Frees an already-evicted entry when the last one leaves. */
    fun release(url: String) = synchronized(lock) {
        val n = (refs[url] ?: 0) - 1
        if (n <= 0) {
            refs.remove(url)
            pendingClose.remove(url)?.close()
        } else {
            refs[url] = n
        }
    }

    /** Frames already decoded for [url], without loading anything. */
    fun peek(url: String): AnimatedEmoteFrames? = synchronized(lock) { cache[url] }

    /** Whether [url] is already known to be a still image. */
    fun isStatic(url: String): Boolean = synchronized(lock) { static.containsKey(url) }

    // Loads in progress, by url. An emote spammed in chat appears in many rows at once, and
    // each row asked for it: every one downloaded and decoded it again. Now they share one
    // load, which runs on the cache's own scope so a row leaving the screen cannot cancel
    // it for the others.
    private val inFlight = HashMap<String, Deferred<AnimatedEmoteFrames?>>()
    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Decoded frames for [url], or null if static / undecodable. Caches success + static.
     * With [download] false the image is only read from Coil's disk cache, for probing an
     * image Coil has just loaded; a miss is then not remembered, so a later call retries.
     */
    suspend fun frames(url: String, download: Boolean = true): AnimatedEmoteFrames? {
        var started: Deferred<AnimatedEmoteFrames?>? = null
        val load = synchronized(lock) {
            cache[url]?.let { return it }
            if (static.containsKey(url)) return null
            inFlight.getOrPut(url) { loadScope.async { load(url, download) }.also { started = it } }
        }
        // Registered once the load is in the map, so a load that is already finished still
        // takes itself out (the handler then runs right here).
        started?.let { mine -> mine.invokeOnCompletion { synchronized(lock) { if (inFlight[url] === mine) inFlight.remove(url) } } }
        return load.await()
    }

    private suspend fun load(url: String, download: Boolean): AnimatedEmoteFrames? {
        // Decode off the lock (and off the EDT). A put for the same url can still race
        // this one (putForTest); the loser closes its duplicate below rather than leaking it.
        //
        // Audit F12: a TRANSIENT fetch failure (timeout/503) must NOT be cached as a permanent
        // null — only cache a successful fetch, so the next request retries after connectivity
        // returns. (A genuine static image decodes to null and IS cached so we don't re-decode.)
        val bytes = withContext(Dispatchers.IO) {
            readDiskCache(url) ?: if (download) runCatching { httpClient.get(url).body<ByteArray>() }.getOrNull() else null
        } ?: return null
        // The Skia decode is CPU-bound and MUST run off the EDT. frames() is called from
        // AnimatedEmote's LaunchedEffect, whose dispatcher on Compose Desktop is the main
        // (EDT) dispatcher, so decoding inline here ran on the UI thread. Combined with the
        // 2-arg readPixels (which recursively re-decodes each frame's required-frame chain,
        // O(n^2)), a large multi-frame emote burned tens of seconds of EDT CPU and froze the
        // whole window. Default = the CPU thread pool.
        val decoded = withContext(Dispatchers.Default) { decodeAnimatedFrames(bytes) }
        synchronized(lock) {
            cache[url]?.let {
                // Another coroutine won the race and cached an equivalent result; drop ours.
                decoded?.close()
                return it
            }
            if (decoded == null) static[url] = Unit else put(url, decoded)
            return decoded
        }
    }

    /** The file Coil already holds for [url] (its disk-cache key is the URL), or null. */
    private fun readDiskCache(url: String): ByteArray? {
        val cache = diskCache ?: return null
        return runCatching {
            val snapshot = cache.openSnapshot(url) ?: return null
            try {
                cache.fileSystem.read(snapshot.data) { readByteArray() }
            } finally {
                snapshot.close()
            }
        }.getOrNull()
    }

    /** Visible for tests: seed an entry without network IO (null marks the url static). */
    internal fun putForTest(url: String, value: AnimatedEmoteFrames?) = synchronized(lock) {
        if (value == null) static[url] = Unit else put(url, value)
    }

    private companion object {
        /** Static verdicts kept. Each is only a url, so this costs well under a megabyte. */
        const val MAX_STATIC = 4096
    }
}
