package com.puretv.twitch.core.adblock

import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.jvm.Synchronized

/**
 * Lets a promoted prefetch hint reach the player only once Twitch has said
 * what it is.
 *
 * [TwitchPrefetch.promote] hands the player the next one or two segments
 * before Twitch lists them, and nothing in that window says whether the next
 * segment is content or the first segment of an ad pod: the pod's DATERANGE,
 * its discontinuity and its ad titles all arrive with the listing, one
 * refresh later. Promoted as they were, those hints were the two ad segments
 * at the start of every mid-roll on the desktop.
 *
 * So a promoted hint points at the local proxy ([wrap]) instead of at Twitch.
 * When the player asks for it, the proxy downloads it as usual (it is still
 * being written, so that takes about a segment's length anyway) and waits for
 * a playlist that lists the same URI ([MediaPlaylistCleaner.awaitPromoted]).
 * Twitch lists a segment as soon as it is complete, so the wait overlaps the
 * download: content arrives about when it would have, and an ad segment never
 * reaches the player.
 *
 * What the gate knows comes from [observe]: every playlist the ad blocker
 * reads, with the same per-segment ad decision it strips by. A window that
 * ends in an ad also decides its own hints: they are the rest of the pod (or,
 * at its very end, the first content after it, which is worth losing rather
 * than waiting a refresh to tell). Once a URI has been seen as an ad it stays
 * one.
 */
class PrefetchGate(
    /** The local route promoted hints go through, e.g. `http://127.0.0.1:7979/prefetch`. */
    private val routeUrl: String,
    private val maxEntries: Int = 512,
) {
    // URI -> is ad. Insertion order is recency (re-observed URIs move to the end).
    private val listed = LinkedHashMap<String, Boolean>()

    // Hint URI -> the variant whose playlist gave it.
    private val hintSources = LinkedHashMap<String, String>()

    // Every hint any observed playlist gave, a backup's included (see [knownHint]).
    private val hinted = LinkedHashMap<String, Unit>()

    // Variant URL -> when a playlist of it was last observed.
    private val observedAt = LinkedHashMap<String, Long>()

    // Variants that answered with an error since they were last observed.
    private val gone = LinkedHashSet<String>()

    private val version = MutableStateFlow(0L)

    /** Changes after every [observe] and [markGone], for a waiter to look again. */
    val changes: StateFlow<Long> get() = version

    /** The URL the player is given for [hint], a prefetch hint of [variantUrl]. */
    fun wrap(hint: String, variantUrl: String): String =
        "$routeUrl?url=${hint.encodeURLParameter()}&variant=${variantUrl.encodeURLParameter()}"

    /**
     * Records what [playlist] (a media playlist of [variantUrl], or of a backup
     * session when null) lists: each segment URI with its entry of [adFlags].
     */
    @Synchronized
    fun observe(variantUrl: String?, playlist: String, adFlags: List<Boolean>, nowMs: Long) {
        var index = 0
        var lastIsAd = false
        for (raw in playlist.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            lastIsAd = adFlags.getOrElse(index++) { false }
            record(line, lastIsAd)
        }
        val hints = TwitchPrefetch.hints(playlist)
        if (lastIsAd) for (hint in hints) record(hint, ad = true)
        trim(listed)
        for (hint in hints) touch(hinted, hint, Unit)
        trim(hinted)
        if (variantUrl != null) {
            for (hint in hints) touch(hintSources, hint, variantUrl)
            trim(hintSources)
            touch(observedAt, variantUrl, nowMs)
            gone.remove(variantUrl)
            while (observedAt.size > MAX_VARIANTS) observedAt.remove(observedAt.keys.first())
        }
        version.value += 1
    }

    /**
     * [variantUrl] answered with an error (its session expired or ended), so it
     * will never list the hints it gave. Those came from a clean window, and a
     * session ending is not a pod starting: [sourceGone] lets them through
     * rather than skipping content the player has already queued.
     */
    @Synchronized
    fun markGone(variantUrl: String) {
        gone += variantUrl
        while (gone.size > MAX_VARIANTS) gone.remove(gone.first())
        version.value += 1
    }

    /** The variant whose playlist gave [hint], or null for a backup's hint (or one not seen). */
    @Synchronized
    fun sourceOf(hint: String): String? = hintSources[hint]

    /** True when [hint] came from a variant that has since gone (see [markGone]). */
    @Synchronized
    fun sourceGone(hint: String): Boolean = hintSources[hint]?.let { it in gone } == true

    private fun record(uri: String, ad: Boolean) {
        val wasAd = listed.remove(uri) == true
        listed[uri] = ad || wasAd
    }

    private fun <V> touch(map: LinkedHashMap<String, V>, key: String, value: V) {
        map.remove(key)
        map[key] = value
    }

    private fun trim(map: LinkedHashMap<String, *>) {
        while (map.size > maxEntries) map.remove(map.keys.first())
    }

    /**
     * True when [uri] is a hint or segment some observed playlist named. Only such a URI was
     * ever wrapped for a player, so the proxy refuses anything else before downloading it:
     * otherwise any local process could make it fetch arbitrary CDN URLs and hold them.
     */
    @Synchronized
    fun knownHint(uri: String): Boolean = uri in hinted || uri in listed

    /** True once [uri] has been listed as content, false once as an ad, null until it is decided. */
    @Synchronized
    fun verdict(uri: String): Boolean? = listed[uri]?.not()

    /** When a playlist of [variantUrl] was last observed, or null. */
    @Synchronized
    fun lastObserved(variantUrl: String): Long? = observedAt[variantUrl]

    private companion object {
        const val MAX_VARIANTS = 32
    }
}
