package com.puretv.twitch.core.adblock

/**
 * Twitch ad-detection signifiers, kept in one place so the manifest rewriter,
 * the backup-swap resolver, and the diagnostics all agree on what "this
 * playlist contains an ad" means.
 *
 * Two kinds of signal:
 *  - markers: the substring `stitched` (from
 *    `#EXT-X-DATERANGE:...CLASS="twitch-stitched-ad"...`), broader and more
 *    change-resistant than the full `CLASS="twitch-stitched-ad"` literal,
 *    which Twitch has reformatted before, and SCTE-35 `#EXT-X-CUE-OUT`;
 *  - segment titles: Twitch titles every content segment `live` in its
 *    `#EXTINF`, and ad segments something else (`Amazon|<id>`, a bare id, or
 *    an unrelated numeric id). Unlike a DATERANGE, which can scroll out of the
 *    window while the pod's tail is still in it (or is missing altogether),
 *    the title travels with each segment.
 */
object AdMarkers {
    const val SIGNIFIER = "stitched"

    /** The `#EXTINF` title Twitch gives every content segment. */
    const val CONTENT_TITLE = "live"

    /**
     * All substrings whose presence flags an ad pod. `stitched` covers the
     * DATERANGE `CLASS="twitch-stitched-ad"` format; `#EXT-X-CUE-OUT` covers the
     * SCTE-35 bracket format that some edge nodes emit WITHOUT a `stitched`
     * DATERANGE (audit AD-3: detection must agree with what [ManifestRewriter]
     * actually strips, or a pure-SCTE pod is detected as clean and served raw).
     */
    val SIGNIFIERS: List<String> = listOf(SIGNIFIER, "#EXT-X-CUE-OUT")

    /** What one segment's `#EXTINF` title says about it. */
    enum class Title { CONTENT, AD, UNKNOWN }

    /**
     * Blank titles (VODs, other origins, test fixtures) say nothing, and nor do
     * the entries [TwitchPrefetch.promote] writes: those are our own guesses at
     * the next segment, not Twitch's word on it.
     */
    fun titleOf(extinf: String): Title {
        val title = extinf.substringAfter(',', "").trim()
        return when {
            title.isEmpty() || title == TwitchPrefetch.PROMOTED_TITLE -> Title.UNKNOWN
            title.equals(CONTENT_TITLE, ignoreCase = true) -> Title.CONTENT
            else -> Title.AD
        }
    }

    /** The title class of each segment of a media playlist, in order. */
    fun segmentTitles(playlist: String): List<Title> {
        val titles = ArrayList<Title>()
        var pending = Title.UNKNOWN
        for (raw in playlist.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF:") -> pending = titleOf(line)
                line.startsWith("#") -> Unit
                else -> {
                    titles += pending
                    pending = Title.UNKNOWN
                }
            }
        }
        return titles
    }

    /** True if [playlist] carries an ad marker (a stitched DATERANGE or a CUE-OUT). */
    fun hasMarkers(playlist: String): Boolean =
        SIGNIFIERS.any { playlist.contains(it, ignoreCase = true) }

    /** True if [playlist] (a media playlist) currently contains an ad pod, by marker or by segment title. */
    fun containsAds(playlist: String): Boolean =
        hasMarkers(playlist) || segmentTitles(playlist).any { it == Title.AD }
}

/** How much of a media playlist's window is ad. */
enum class AdVerdict { CLEAN, PARTIAL, FULL }
