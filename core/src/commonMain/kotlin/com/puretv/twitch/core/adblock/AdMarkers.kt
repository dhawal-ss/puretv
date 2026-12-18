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
 *    `#EXTINF`, and ad segments `Amazon`, `Amazon|<id>` or a bare numeric id.
 *    Unlike a DATERANGE, which can scroll out of the window while the pod's
 *    tail is still in it (or is missing altogether), the title travels with
 *    each segment. Titles of any other shape say nothing either way.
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

    /**
     * What a `#EXT-X-DATERANGE` line says when it belongs to an ad: the `stitched` class
     * ([SIGNIFIER]), or any range of Twitch's ad family (`twitch-ad…` classes, the
     * `X-TV-TWITCH-AD-…` attributes it carries). The second is for a pod whose class was
     * renamed but whose ad attributes were not, and for the quartile ranges inside a pod.
     */
    val DATERANGE_SIGNIFIERS: List<String> = listOf(SIGNIFIER, "twitch-ad")

    /** True if [line] is a DATERANGE tag that marks an ad (see [DATERANGE_SIGNIFIERS]). */
    fun isAdDateRange(line: String): Boolean =
        line.startsWith("#EXT-X-DATERANGE") && DATERANGE_SIGNIFIERS.any { line.contains(it, ignoreCase = true) }

    /** What one segment's `#EXTINF` title says about it. */
    enum class Title { CONTENT, AD, UNKNOWN }

    /**
     * Blank titles (VODs, other origins, test fixtures) say nothing, and nor do
     * the entries [TwitchPrefetch.promote] writes: those are our own guesses at
     * the next segment, not Twitch's word on it.
     *
     * Only the title shapes ads are known to carry count as ad; anything else
     * is unknown and left to the markers. If Twitch ever titled content
     * something other than `live`, calling every other title an ad would make
     * every window all ad (stripped, or held until the hold gives up) and
     * reject every backup by the same rule: a black screen with no way out.
     */
    fun titleOf(extinf: String): Title {
        val title = extinf.substringAfter(',', "").trim()
        return when {
            title.isEmpty() || title == TwitchPrefetch.PROMOTED_TITLE -> Title.UNKNOWN
            title.equals(CONTENT_TITLE, ignoreCase = true) -> Title.CONTENT
            isAdTitle(title) -> Title.AD
            else -> Title.UNKNOWN
        }
    }

    /** `Amazon`, `Amazon|<id>` (or any other `<source>|<id>`), or a bare numeric creative id. */
    private fun isAdTitle(title: String): Boolean =
        title.startsWith(AD_TITLE_PREFIX, ignoreCase = true) ||
            '|' in title ||
            title.all { it in '0'..'9' }

    private const val AD_TITLE_PREFIX = "Amazon"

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
        SIGNIFIERS.any { playlist.contains(it, ignoreCase = true) } ||
            playlist.lineSequence().any { isAdDateRange(it.trim()) }

    /** True if [playlist] (a media playlist) currently contains an ad pod, by marker or by segment title. */
    fun containsAds(playlist: String): Boolean =
        hasMarkers(playlist) || segmentTitles(playlist).any { it == Title.AD }
}

/** How much of a media playlist's window is ad. */
enum class AdVerdict { CLEAN, PARTIAL, FULL }
