package com.puretv.twitch.core.adblock

import kotlin.jvm.Synchronized
import kotlin.math.max
import kotlin.math.roundToLong

/** The [HlsTimelineNormalizer.normalize] source of the primary stream (backups are named by their session). */
internal const val PRIMARY_SESSION = "primary"

/** Result of making one Twitch media playlist safe to serve at a stable local URL. */
data class HlsTimelineResult(
    val content: String,
    val sequenceNormalized: Boolean,
    val segmentsTrimmed: Int,
    val mediaSequence: Long?,
)

/**
 * Keeps HLS media-sequence identity stable while the ad blocker swaps between
 * Twitch player-type sessions (Windows `LocalStreamProxy`, and the Android and
 * TV playlist interceptors through [MediaPlaylistCleaner]). Twitch can number the same broadcast in two
 * incompatible ways: a session-local MEDIA-SEQUENCE (often 0 or a small number)
 * and a broadcast-wide TWITCH-LIVE-SEQUENCE. Serving those sessions alternately
 * at one URL makes the player (VLC or ExoPlayer) see the live window jump
 * thousands of segments backward.
 *
 * We canonicalize onto Twitch's broadcast-wide sequence. Some ad-only playlists
 * omit TWITCH-LIVE-SEQUENCE, so their stable value is derived from Twitch's
 * stream-relative elapsed seconds (Twitch live segments are clocked at 2s).
 * Finally, a per-upstream-variant floor prevents a backup playlist's wider window
 * from moving the first listed segment backward; already-consumed leading blocks
 * are trimmed while keeping discontinuity numbering valid.
 */
class HlsTimelineNormalizer(private val maxEntries: Int = 32) {
    // Insertion order doubles as recency: every normalize() re-inserts its key,
    // so the first entry is always the least recently used one to evict.
    private val sequenceFloors = LinkedHashMap<String, Long>()

    private val continuities = LinkedHashMap<String, Continuity>()

    /**
     * [source] names the session [playlist] came from (the primary, or one
     * session of a backup player type: a re-minted session of the same type is
     * a different source); a change of source between refreshes of one [key]
     * is marked with a single discontinuity (see [Continuity]).
     */
    @Synchronized
    fun normalize(key: String, playlist: String, source: String = PRIMARY_SESSION): HlsTimelineResult {
        val result = alignSequence(key, playlist)
        val continuity = continuities.remove(key) ?: Continuity()
        continuities[key] = continuity
        while (continuities.size > maxEntries) continuities.remove(continuities.entries.first().key)
        return result.copy(content = continuity.renumber(result.content, source))
    }

    private fun alignSequence(key: String, playlist: String): HlsTimelineResult {
        val mediaSequence = parseLongHeader(playlist, MEDIA_SEQUENCE)
            ?: return HlsTimelineResult(playlist, false, 0, null)
        val canonicalSequence = parseLongHeader(playlist, TWITCH_LIVE_SEQUENCE)
            ?: parseDoubleHeader(playlist, TWITCH_ELAPSED_SECONDS)
                ?.div(TWITCH_SEGMENT_SECONDS)
                ?.roundToLong()

        var content = playlist
        var normalized = false
        if (canonicalSequence != null && canonicalSequence != mediaSequence) {
            content = replaceHeader(content, MEDIA_SEQUENCE, canonicalSequence.toString())
            normalized = true
        }

        var currentSequence = parseLongHeader(content, MEDIA_SEQUENCE) ?: mediaSequence
        val floor = sequenceFloors[key]
        var trimmed = 0
        if (floor != null && currentSequence < floor) {
            val aligned = trimLeadingSegments(content, floor)
            content = aligned.first
            trimmed = aligned.second
            currentSequence = parseLongHeader(content, MEDIA_SEQUENCE) ?: floor
        }

        sequenceFloors.remove(key)
        sequenceFloors[key] = max(floor ?: currentSequence, currentSequence)
        while (sequenceFloors.size > maxEntries) {
            sequenceFloors.remove(sequenceFloors.entries.first().key)
        }
        return HlsTimelineResult(content, normalized, trimmed, currentSequence)
    }

    private fun trimLeadingSegments(playlist: String, sequenceFloor: Long): Pair<String, Int> {
        val lines = playlist.lines()
        val current = parseLongHeader(playlist, MEDIA_SEQUENCE) ?: return playlist to 0
        val uriLines = lines.indices.filter { index ->
            val line = lines[index].trim()
            line.isNotEmpty() && !line.startsWith("#")
        }
        val requestedDrop = (sequenceFloor - current).coerceAtLeast(0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val dropCount = minOf(requestedDrop, uriLines.size)
        if (dropCount == 0) return playlist to 0

        val cutAfter = uriLines[dropCount - 1] + 1
        val removedLines = lines.take(cutAfter)
        val removedDuration = removedLines
            .filter { it.startsWith("#EXTINF:") }
            .sumOf { it.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0 }
        val removedDiscontinuities = removedLines.count { it.trim() == "#EXT-X-DISCONTINUITY" }

        val firstUriLine = uriLines.firstOrNull() ?: lines.size
        val headers = lines.take(firstUriLine).filter(::isPersistentHeader).toMutableList()
        replaceHeader(headers, MEDIA_SEQUENCE, sequenceFloor.toString())
        if (headers.any { it.startsWith(TWITCH_LIVE_SEQUENCE) }) {
            replaceHeader(headers, TWITCH_LIVE_SEQUENCE, sequenceFloor.toString())
        }
        if (removedDuration > 0 && headers.any { it.startsWith(TWITCH_ELAPSED_SECONDS) }) {
            val elapsed = parseDoubleHeader(playlist, TWITCH_ELAPSED_SECONDS) ?: 0.0
            replaceHeader(headers, TWITCH_ELAPSED_SECONDS, (elapsed + removedDuration).toString())
        }
        if (removedDiscontinuities > 0 || headers.any { it.startsWith(DISCONTINUITY_SEQUENCE) }) {
            val prior = parseLongHeader(playlist, DISCONTINUITY_SEQUENCE) ?: 0L
            replaceHeader(headers, DISCONTINUITY_SEQUENCE, (prior + removedDiscontinuities).toString())
        }

        val suffix = lines.drop(cutAfter).filterNot(::isPersistentHeader)
        // fMP4 streams declare their init segment (#EXT-X-MAP) once, above the segments it
        // applies to. When the trimmed part held the one the first kept segment depends on,
        // carry it over: without it the player has no way to decode what follows.
        val keptFirstUri = suffix.indexOfFirst { it.isNotBlank() && !it.trim().startsWith("#") }
        val suffixHasOwnMap = suffix.take(if (keptFirstUri < 0) suffix.size else keptFirstUri).any { it.trim().startsWith(MAP) }
        val carriedMap = if (suffixHasOwnMap) null else lines.take(cutAfter).lastOrNull { it.trim().startsWith(MAP) }
        return (headers + listOfNotNull(carriedMap) + suffix).joinToString("\n") to dropCount
    }


    /**
     * Discontinuity numbering for one served URL. Each segment keeps the number
     * it was first served with, and a new segment starts a new one when the
     * session serving it changed, or when its own session marked a
     * discontinuity before it. Without this a switch between player-type
     * sessions reached the player with no discontinuity at all (two sessions'
     * timestamps run in one timeline), and each session's own
     * DISCONTINUITY-SEQUENCE could move the count backward.
     */
    private class Continuity {
        class Served(val number: Long, val source: String, val upstream: Long)

        val served = LinkedHashMap<Long, Served>()
        var highest = -1L

        fun renumber(content: String, source: String): String {
            val first = parseLongHeader(content, MEDIA_SEQUENCE) ?: return content
            val lines = content.lines()
            // Each segment's sequence and its session's own discontinuity number.
            var upstream = parseLongHeader(content, DISCONTINUITY_SEQUENCE) ?: 0L
            val uriLines = ArrayList<Int>()
            val upstreams = ArrayList<Long>()
            var pendingTag = false
            for ((index, raw) in lines.withIndex()) {
                val line = raw.trim()
                when {
                    line == DISCONTINUITY -> pendingTag = true
                    line.isEmpty() || line.startsWith("#") -> Unit
                    else -> {
                        if (pendingTag && uriLines.isNotEmpty()) upstream++
                        pendingTag = false
                        uriLines += index
                        upstreams += upstream
                    }
                }
            }
            if (uriLines.isEmpty()) {
                if (highest < 0) return content
                return rebuild(lines, emptyList(), emptyList(), header = highest)
            }

            val numbers = LongArray(uriLines.size)
            for (i in uriLines.indices) {
                val seq = first + i
                val known = served[seq]
                val number = when {
                    known != null -> known.number
                    i > 0 -> {
                        // In this window the previous segment came just before it.
                        val prior = served.getValue(seq - 1)
                        val boundary = prior.source != source || upstreams[i] != upstreams[i - 1]
                        prior.number + if (boundary) 1 else 0
                    }
                    else -> {
                        val prior = served[seq - 1]
                        when {
                            prior == null -> if (highest < 0) upstreams[0] else highest + 1
                            prior.source != source || prior.upstream != upstreams[0] -> prior.number + 1
                            else -> prior.number
                        }
                    }
                }.coerceAtLeast(if (i > 0) numbers[i - 1] else 0)
                numbers[i] = number
                if (known == null) served[seq] = Served(number, source, upstreams[i])
                if (number > highest) highest = number
            }
            served.keys.filter { it < first - KEEP_BEHIND }.forEach { served.remove(it) }
            return rebuild(lines, uriLines, numbers.toList(), header = numbers[0])
        }

        private fun rebuild(lines: List<String>, uriLines: List<Int>, numbers: List<Long>, header: Long): String {
            val tagBefore = HashSet<Int>()
            for (i in 1 until uriLines.size) if (numbers[i] > numbers[i - 1]) tagBefore += uriLines[i - 1] + 1
            val out = ArrayList<String>(lines.size + 2)
            var headerWritten = false
            for ((index, line) in lines.withIndex()) {
                if (index in tagBefore) out += DISCONTINUITY
                val trimmed = line.trim()
                when {
                    trimmed == DISCONTINUITY || trimmed.startsWith(DISCONTINUITY_SEQUENCE) -> Unit
                    trimmed.startsWith(MEDIA_SEQUENCE) -> {
                        out += line
                        if (header > 0) out += "$DISCONTINUITY_SEQUENCE$header"
                        headerWritten = true
                    }
                    else -> out += line
                }
            }
            if (!headerWritten && header > 0) out.add(1.coerceAtMost(out.size), "$DISCONTINUITY_SEQUENCE$header")
            return out.joinToString("\n")
        }
    }

    private companion object {
        const val MEDIA_SEQUENCE = "#EXT-X-MEDIA-SEQUENCE:"
        const val MAP = "#EXT-X-MAP"
        const val DISCONTINUITY = "#EXT-X-DISCONTINUITY"

        /** Served segments remembered behind the window, for a window that slides back a little. */
        const val KEEP_BEHIND = 16L
        const val DISCONTINUITY_SEQUENCE = "#EXT-X-DISCONTINUITY-SEQUENCE:"
        const val TWITCH_LIVE_SEQUENCE = "#EXT-X-TWITCH-LIVE-SEQUENCE:"
        const val TWITCH_ELAPSED_SECONDS = "#EXT-X-TWITCH-ELAPSED-SECS:"
        const val TWITCH_SEGMENT_SECONDS = 2.0

        fun parseLongHeader(playlist: String, prefix: String): Long? =
            playlist.lineSequence().firstOrNull { it.startsWith(prefix) }
                ?.substringAfter(':')?.trim()?.toLongOrNull()

        fun parseDoubleHeader(playlist: String, prefix: String): Double? =
            playlist.lineSequence().firstOrNull { it.startsWith(prefix) }
                ?.substringAfter(':')?.trim()?.toDoubleOrNull()

        fun replaceHeader(playlist: String, prefix: String, value: String): String =
            playlist.lines().toMutableList().also { replaceHeader(it, prefix, value) }.joinToString("\n")

        fun replaceHeader(lines: MutableList<String>, prefix: String, value: String) {
            val index = lines.indexOfFirst { it.startsWith(prefix) }
            if (index >= 0) {
                lines[index] = "$prefix$value"
            } else {
                val mediaIndex = lines.indexOfFirst { it.startsWith(MEDIA_SEQUENCE) }
                lines.add(if (mediaIndex >= 0) mediaIndex + 1 else lines.size, "$prefix$value")
            }
        }

        fun isPersistentHeader(line: String): Boolean =
            line.startsWith("#EXTM3U") ||
                line.startsWith("#EXT-X-VERSION") ||
                line.startsWith("#EXT-X-TARGETDURATION") ||
                line.startsWith(MEDIA_SEQUENCE) ||
                line.startsWith(DISCONTINUITY_SEQUENCE) ||
                line.startsWith("#EXT-X-PLAYLIST-TYPE") ||
                line.startsWith("#EXT-X-INDEPENDENT-SEGMENTS") ||
                line.startsWith("#EXT-X-ALLOW-CACHE") ||
                line.startsWith("#EXT-X-START") ||
                line.startsWith("#EXT-X-TWITCH-LIVE-SEQUENCE") ||
                line.startsWith("#EXT-X-TWITCH-ELAPSED-SECS") ||
                line.startsWith("#EXT-X-TWITCH-TOTAL-SECS") ||
                line.startsWith("#EXT-X-DATERANGE")
    }
}
