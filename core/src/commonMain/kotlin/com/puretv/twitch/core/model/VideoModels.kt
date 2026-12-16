package com.puretv.twitch.core.model

/** Past video kinds returned by Helix GET /videos `type`. */
enum class VideoType {
    ARCHIVE, HIGHLIGHT, UPLOAD, UNKNOWN;

    companion object {
        fun fromApi(raw: String): VideoType = when (raw.lowercase()) {
            "archive" -> ARCHIVE
            "highlight" -> HIGHLIGHT
            "upload" -> UPLOAD
            else -> UNKNOWN
        }
    }
}

/** A DMCA-muted audio range inside a VOD (Helix `muted_segments`). */
data class MutedSegment(val durationSeconds: Int, val offsetSeconds: Int)

/** A past video (archive/highlight/upload) on a channel. */
data class VideoInfo(
    val id: String,
    val userId: String,
    val userLogin: String,
    val userName: String,
    val title: String,
    val description: String,
    val type: VideoType,
    val durationSeconds: Long,
    val createdAt: String,
    val publishedAt: String,
    val thumbnailUrl: String,
    val viewCount: Int,
    val mutedSegments: List<MutedSegment>,
    /** The live broadcast an archive was recorded from (Helix `stream_id`); blank for other kinds or when unknown. */
    val streamId: String = "",
)

/**
 * Twitch sends VOD durations as compact strings like "3h8m33s", "8m33s", "33s".
 * Returns total seconds (0 for an unparseable/empty string).
 *
 * Each part is capped at [MAX_DURATION_PART]: these also come from links anyone can
 * write (`?t=99999999999999999h`), and an uncapped part wrapped the total negative.
 */
fun parseTwitchDuration(raw: String): Long {
    // ASCII digits only: \d and toLong also take other scripts' digits on some platforms.
    fun unit(suffix: Char): Long {
        val digits = Regex("([0-9]+)$suffix").find(raw)?.groupValues?.get(1) ?: return 0L
        return (digits.toLongOrNull() ?: MAX_DURATION_PART).coerceAtMost(MAX_DURATION_PART)
    }
    return unit('h') * 3600 + unit('m') * 60 + unit('s')
}

/** Far beyond any real video (over 11,000 years of hours), and small enough that no total overflows. */
internal const val MAX_DURATION_PART = 100_000_000L
