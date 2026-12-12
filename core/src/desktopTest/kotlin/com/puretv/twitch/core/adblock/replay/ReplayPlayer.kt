package com.puretv.twitch.core.adblock.replay

/**
 * A small model of an HLS live client, scoring what a viewer would see from
 * the playlists the ad blocker serves. It follows the media sequence the way
 * VLC and ExoPlayer do: the first load starts three segments from the end (or
 * at the top when `#EXT-X-START` says so), every later load appends segments
 * whose sequence is past the last one taken, and the picture stalls whenever
 * the buffer runs dry.
 *
 * Segments are recognised by the URIs [SyntheticPodGenerator] writes, so the
 * player knows which ones were ads, which content slot they carried and which
 * session served them.
 */
class ReplayPlayer(private val openedAtMs: Long) {
    class Metrics {
        var refreshes = 0
        var adSegmentsLeaked = 0
        var contentSegmentsDropped = 0
        var contentRepeats = 0
        var emptyPlaylists = 0
        var malformedPlaylists = 0
        var backwardSequenceMoves = 0
        var discontinuities = 0
        var unmarkedSourceSwitches = 0
        var sourceSwitches = 0
        var longestStallMs = 0L
        var stalledMs = 0L
        var timeToFirstContentMs: Long? = null
        var refreshNanos = 0L
        val malformedReasons = LinkedHashMap<String, Int>()

        fun malformed(reason: String) {
            malformedPlaylists++
            malformedReasons[reason] = (malformedReasons[reason] ?: 0) + 1
        }
    }

    val metrics = Metrics()

    private var lastSequence: Long? = null
    private var lastMediaSequence: Long? = null
    private var lastDiscontinuitySequence: Long? = null
    private var lastContentSlot: Long? = null
    private var lastSession: String? = null
    private var bufferSeconds = 0.0
    private var started = false
    private var clockMs = openedAtMs
    private var stallStartedMs: Long? = null

    /** Plays out the buffer up to [nowMs]. */
    fun advanceTo(nowMs: Long) {
        if (nowMs <= clockMs) return
        if (started && stallStartedMs == null) {
            val playable = (bufferSeconds * 1000).toLong()
            if (playable >= nowMs - clockMs) {
                bufferSeconds -= (nowMs - clockMs) / 1000.0
            } else {
                bufferSeconds = 0.0
                stallStartedMs = clockMs + playable
            }
        }
        clockMs = nowMs
    }

    /** The player loads [playlist] at [nowMs]. */
    fun load(playlist: String, nowMs: Long) {
        advanceTo(nowMs)
        metrics.refreshes++
        val parsed = parse(playlist) ?: return
        if (parsed.segments.isEmpty()) metrics.emptyPlaylists++

        val media = parsed.mediaSequence
        lastMediaSequence?.let { if (media < it) metrics.backwardSequenceMoves++ }
        lastMediaSequence = media
        val disc = parsed.discontinuitySequence
        if (disc != null) {
            lastDiscontinuitySequence?.let { if (disc < it) metrics.malformed("discontinuity sequence went backward") }
            lastDiscontinuitySequence = disc
        }
        if (parsed.segments.isEmpty()) return

        val take = when (val last = lastSequence) {
            null -> {
                val from = if (parsed.startAtTop) 0 else maxOf(0, parsed.segments.size - 3)
                parsed.segments.drop(from)
            }
            else -> parsed.segments.filter { it.sequence > last }
        }
        for (segment in take) consume(segment, nowMs)
    }

    /** Ends the run: a stall still open counts up to [nowMs]. */
    fun finish(nowMs: Long) {
        advanceTo(nowMs)
        closeStall(nowMs)
    }

    private fun consume(segment: Segment, nowMs: Long) {
        lastSequence = segment.sequence
        if (segment.discontinuityBefore) metrics.discontinuities++
        val identity = SyntheticPodGenerator.parseSegmentUri(segment.uri)
        if (identity != null) {
            val (session, isAd, slot) = identity
            if (lastSession != null && session != lastSession) {
                metrics.sourceSwitches++
                if (!segment.discontinuityBefore) metrics.unmarkedSourceSwitches++
            }
            lastSession = session
            if (isAd) {
                metrics.adSegmentsLeaked++
            } else {
                val previous = lastContentSlot
                when {
                    previous == null -> Unit
                    slot <= previous -> metrics.contentRepeats++
                    slot > previous + 1 -> metrics.contentSegmentsDropped += (slot - previous - 1).toInt()
                }
                if (previous == null || slot > previous) lastContentSlot = slot
                if (metrics.timeToFirstContentMs == null) metrics.timeToFirstContentMs = nowMs - openedAtMs
            }
        }
        closeStall(nowMs)
        bufferSeconds += segment.seconds
        started = true
    }

    private fun closeStall(nowMs: Long) {
        val since = stallStartedMs ?: return
        val stall = nowMs - since
        metrics.stalledMs += stall
        if (stall > metrics.longestStallMs) metrics.longestStallMs = stall
        stallStartedMs = null
    }

    data class Segment(val sequence: Long, val uri: String, val seconds: Double, val discontinuityBefore: Boolean)

    private class Parsed(
        val mediaSequence: Long,
        val discontinuitySequence: Long?,
        val startAtTop: Boolean,
        val segments: List<Segment>,
    )

    /** Parses and validates a media playlist; a malformed one is counted and dropped (as a player would). */
    private fun parse(playlist: String): Parsed? {
        val lines = playlist.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.firstOrNull() != "#EXTM3U") return null.also { metrics.malformed("missing #EXTM3U") }
        val sequences = lines.filter { it.startsWith("#EXT-X-MEDIA-SEQUENCE:") }
        if (sequences.size != 1) return null.also { metrics.malformed("${sequences.size} media sequence headers") }
        val mediaSequence = sequences.single().substringAfter(':').toLongOrNull()
            ?: return null.also { metrics.malformed("bad media sequence") }
        val target = lines.firstOrNull { it.startsWith("#EXT-X-TARGETDURATION:") }?.substringAfter(':')?.toLongOrNull()
            ?: return null.also { metrics.malformed("no target duration") }
        val discontinuitySequence = lines.firstOrNull { it.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE:") }
            ?.substringAfter(':')?.toLongOrNull()
        val startAtTop = lines.any { it.startsWith("#EXT-X-START:") && "TIME-OFFSET=0" in it }

        val segments = ArrayList<Segment>()
        var pendingSeconds: Double? = null
        var discontinuity = false
        for (line in lines) {
            when {
                line.startsWith("#EXTINF:") -> {
                    if (pendingSeconds != null) return null.also { metrics.malformed("#EXTINF without a URI") }
                    pendingSeconds = line.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull()
                        ?: return null.also { metrics.malformed("bad #EXTINF") }
                    if (kotlin.math.round(pendingSeconds) > target) return null.also { metrics.malformed("segment longer than target") }
                }
                line == "#EXT-X-DISCONTINUITY" -> discontinuity = true
                line.startsWith("#") -> Unit
                else -> {
                    val seconds = pendingSeconds ?: return null.also { metrics.malformed("URI without #EXTINF") }
                    segments += Segment(mediaSequence + segments.size, line, seconds, discontinuity)
                    pendingSeconds = null
                    discontinuity = false
                }
            }
        }
        if (pendingSeconds != null) return null.also { metrics.malformed("trailing #EXTINF") }
        return Parsed(mediaSequence, discontinuitySequence, startAtTop, segments)
    }
}
