package com.puretv.twitch.core.adblock

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.stream.LiveEdge

/**
 * When an ad break will be over, read from the playlist Twitch sends during it, so a
 * break nothing can fill shows a countdown instead of an unexplained wait.
 *
 * Twitch marks each ad of a break with a `twitch-stitched-ad` date range: its start
 * (`START-DATE`), its length (`DURATION`), where it sits in the break
 * (`X-TV-TWITCH-AD-POD-POSITION` of `X-TV-TWITCH-AD-POD-LENGTH`) and, on the first ad,
 * how long the whole break is (`X-TV-TWITCH-AD-POD-FILLED-DURATION`, in seconds). Seen in
 * live captures on 2026-12-18 (see LiveCaptureFixturesTest).
 *
 * The break's end on the broadcast clock, minus where the playlist's live edge is on
 * that clock, is how long until content comes back; added to [nowMs] it is a wall-clock
 * moment the pill counts down to. Null when the playlist says nothing usable.
 */
object AdPodTiming {
    private data class Ad(val startMs: Long, val durationMs: Long, val position: Int?, val podLength: Int?, val podFilledMs: Long?)

    fun endsAtMs(playlist: String, nowMs: Long): Long? {
        val ads = playlist.lineSequence().map { it.trim() }
            .filter { it.startsWith("#EXT-X-DATERANGE") && it.contains(AdMarkers.SIGNIFIER, ignoreCase = true) }
            .mapNotNull(::parse)
            .toList()
        if (ads.isEmpty()) return null
        val edge = LiveEdge.edgeEpochMs(playlist) ?: return null
        // The latest any listed ad ends, and, for ads of the break not listed yet, as many
        // more of the same length as the break says are still to come.
        val last = ads.maxBy { it.startMs }
        val listedEnd = ads.maxOf { it.startMs + it.durationMs }
        val still = if (last.position != null && last.podLength != null) (last.podLength - last.position - 1).coerceAtLeast(0) else 0
        val estimated = listedEnd + still * last.durationMs
        // The first ad knows the whole break's length.
        val first = ads.firstOrNull { it.position == 0 && it.podFilledMs != null }
        val declared = first?.let { it.startMs + it.podFilledMs!! }
        // Twitch's own total wins when it gives one; the estimate is for when it does not.
        val breakEnd = maxOf(listedEnd, declared ?: estimated)
        val remaining = breakEnd - edge
        if (remaining <= 0 || remaining > MAX_BREAK_MS) return null
        return nowMs + remaining
    }

    /** "AD BREAK, 0:25 LEFT" while [endsAtMs] is ahead of [nowMs]; the plain held label otherwise. */
    fun heldLabel(endsAtMs: Long?, nowMs: Long): String {
        val left = endsAtMs?.let { it - nowMs }?.takeIf { it > 0 } ?: return tr(Str.AdBreakHeld)
        val seconds = (left + 999) / 1000
        return tr(Str.AdBreakHeldCountdown, "time" to "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}")
    }

    private fun parse(line: String): Ad? {
        val start = attr(line, "START-DATE")?.let(LiveEdge::parseIso) ?: return null
        val duration = attr(line, "DURATION")?.toDoubleOrNull() ?: return null
        return Ad(
            startMs = start,
            durationMs = (duration * 1000).toLong(),
            position = attr(line, "X-TV-TWITCH-AD-POD-POSITION")?.toIntOrNull(),
            podLength = attr(line, "X-TV-TWITCH-AD-POD-LENGTH")?.toIntOrNull(),
            podFilledMs = attr(line, "X-TV-TWITCH-AD-POD-FILLED-DURATION")?.toDoubleOrNull()?.let { (it * 1000).toLong() },
        )
    }

    private fun attr(line: String, name: String): String? =
        Regex("""[:,]$name=("([^"]*)"|[^,]*)""").find(line)?.let { m -> m.groupValues[2].ifEmpty { m.groupValues[1] } }

    /** A break longer than this is not believed (a bad stamp, a clock far off). */
    private const val MAX_BREAK_MS = 10 * 60_000L
}
