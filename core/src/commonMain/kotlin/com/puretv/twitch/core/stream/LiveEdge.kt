package com.puretv.twitch.core.stream

/**
 * How far behind the clock the end of a live media playlist is: the one part of
 * the delay no player setting can remove. Twitch stamps each segment with
 * `#EXT-X-PROGRAM-DATE-TIME`, so the end of the playlist (the last stamp plus the
 * lengths listed after it) is a wall-clock moment; the difference to now is the
 * edge's age. A player plays behind that by its own start offset and buffer, which
 * is why the stats overlay shows the two next to each other. Accurate to the
 * viewer's clock: a clock that is off by a second makes the number off by one.
 */
object LiveEdge {
    private const val PDT = "#EXT-X-PROGRAM-DATE-TIME:"
    private const val INF = "#EXTINF:"

    /** The wall-clock moment (epoch ms) the playlist's last segment ends, or null without date-time stamps. */
    fun edgeEpochMs(playlist: String): Long? {
        var edge: Long? = null
        var pending: Long? = null
        for (raw in playlist.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith(PDT) -> pending = parseIso(line.removePrefix(PDT).trim())
                line.startsWith(INF) -> {
                    val seconds = line.removePrefix(INF).substringBefore(',').trim().toDoubleOrNull() ?: continue
                    val start = pending ?: edge ?: continue
                    edge = start + (seconds * 1000).toLong()
                    pending = null
                }
            }
        }
        return edge
    }

    /** How old the end of [playlist] is at [nowMs]; null when it carries no usable stamp. Never negative. */
    fun ageMs(playlist: String, nowMs: Long): Long? = edgeEpochMs(playlist)?.let { (nowMs - it).coerceAtLeast(0) }

    /** "2.1 s" for an age in milliseconds. */
    fun seconds(ms: Long): String = "${ms / 1000}.${(ms % 1000) / 100} s"

    /** An ISO-8601 UTC time such as `2026-10-19T21:37:10.618Z` (an offset like `+00:00` also works) as epoch ms. */
    internal fun parseIso(text: String): Long? {
        val m = ISO.matchEntire(text) ?: return null
        val (y, mo, d, h, mi, s) = m.destructured
        val frac = m.groupValues[7]
        val offset = m.groupValues[8]
        val millis = if (frac.isEmpty()) 0L else (frac + "000").take(3).toLong()
        var ms = daysFromCivil(y.toInt(), mo.toInt(), d.toInt()) * 86_400_000L +
            h.toLong() * 3_600_000L + mi.toLong() * 60_000L + s.toLong() * 1000L + millis
        if (offset.isNotEmpty() && offset != "Z") {
            val sign = if (offset[0] == '-') -1 else 1
            val digits = offset.drop(1).replace(":", "")
            if (digits.length < 4) return null
            ms -= sign * (digits.take(2).toLong() * 3_600_000L + digits.substring(2, 4).toLong() * 60_000L)
        }
        return ms
    }

    private val ISO = Regex("""(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d+))?(Z|[+-]\d{2}:?\d{2})?""")

    /** Days since 1970-01-01 of a proleptic Gregorian date (Howard Hinnant's algorithm). */
    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }
}
