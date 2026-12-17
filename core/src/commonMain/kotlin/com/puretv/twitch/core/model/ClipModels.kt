package com.puretv.twitch.core.model

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr

/**
 * A clip on a channel. Helix and anonymous GQL describe clips slightly
 * differently; both are mapped into this so the screens never care which one
 * answered.
 */
data class ClipInfo(
    /** The clip's slug, which is also its Helix `id` and what every clip link carries. */
    val slug: String,
    val title: String,
    val broadcasterId: String,
    val broadcasterLogin: String,
    val broadcasterName: String,
    /** Who made the clip (Helix `creator_name`, GQL `curator`). Blank when unknown. */
    val creatorName: String,
    /** The category it was clipped in. Blank when unknown. */
    val gameName: String,
    val viewCount: Int,
    /** Clips can be fractional seconds long (Helix sends 29.9). */
    val durationSeconds: Double,
    val createdAt: String,
    val thumbnailUrl: String,
    /** The past broadcast it came from, while that still exists. Blank otherwise. */
    val vodId: String = "",
    /** Where in [vodId] the clip starts, in seconds; null when Twitch doesn't know. */
    val vodOffsetSeconds: Long? = null,
) {
    /** The id other code keys on (lists, routes). Helix calls a clip's slug its id. */
    val id: String get() = slug

    /** True when "Watch full video at this moment" has somewhere to go. */
    val hasVodMoment: Boolean get() = vodId.isNotBlank() && vodOffsetSeconds != null
}

/** One page of clips; [cursor] fetches the next and is null on the last (or only) page. */
data class ClipPage(val clips: List<ClipInfo>, val cursor: String?)

/**
 * The windows the channel page offers. Twitch ranks clips by views inside
 * whichever window is asked for, so "top clips this week" and "top clips ever"
 * are different lists rather than one list filtered.
 */
enum class ClipPeriod(private val labelKey: Str, val days: Int?) {
    LAST_7_DAYS(Str.ClipPeriod7Days, 7),
    LAST_30_DAYS(Str.ClipPeriod30Days, 30),
    ALL_TIME(Str.ClipPeriodAllTime, null);

    val label: String get() = tr(labelKey)


    /** When the window opens, as epoch milliseconds, or null for all time. */
    fun startMs(nowMs: Long): Long? = days?.let { nowMs - it * DAY_MS }

    companion object {
        private const val DAY_MS = 24 * 60 * 60_000L

        /** A period saved by name (a route argument), or the week when it can't be read. */
        fun fromName(value: String?): ClipPeriod =
            entries.firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) } ?: LAST_7_DAYS
    }
}

/** One encoding of a clip: [height] is the vertical size Twitch names it by ("1080", "720", ...). */
data class ClipQualityOption(
    val height: Int,
    val frameRate: Double,
    /** The mp4 with the playback signature already on it: ready for the player. */
    val url: String,
) {
    /** "1080p60" / "720p" style, the way the stream quality menus read. */
    val label: String get() = if (frameRate >= 50) "${height}p60" else "${height}p"
}

/** A clip ready to play: what it is, and every quality Twitch offers for it, best first. */
data class PlayableClip(
    val info: ClipInfo,
    val qualities: List<ClipQualityOption>,
) {
    /** The url for [preferred], picked by [ClipQualityPicker]. Null only when Twitch offered none. */
    fun urlFor(preferred: StreamQuality): String? = ClipQualityPicker.pick(qualities, preferred)?.url
}

/**
 * Chooses which clip mp4 to play. Pure so the rule is tested once for all
 * three apps.
 *
 * The viewer's live quality preference is reused: Source and Auto take the
 * best encoding, a fixed quality takes the encoding of that height. When the
 * clip has no such encoding it takes the best one not above it (a 720p60
 * preference on a 1080/480/360 clip plays 480, keeping the data saving the
 * viewer asked for), and failing that the best there is. Audio only has no
 * clip equivalent, so it plays the smallest picture.
 */
object ClipQualityPicker {
    fun pick(options: List<ClipQualityOption>, preferred: StreamQuality): ClipQualityOption? {
        if (options.isEmpty()) return null
        val sorted = options.sortedWith(compareByDescending<ClipQualityOption> { it.height }.thenByDescending { it.frameRate })
        val target = when (preferred) {
            StreamQuality.SOURCE, StreamQuality.AUTO -> return sorted.first()
            StreamQuality.AUDIO_ONLY -> return sorted.last()
            StreamQuality.P1080P60 -> 1080
            StreamQuality.P720P60 -> 720
            StreamQuality.P480P -> 480
            StreamQuality.P360P -> 360
        }
        return sorted.firstOrNull { it.height == target }
            ?: sorted.firstOrNull { it.height < target }
            ?: sorted.first()
    }
}

/**
 * Epoch milliseconds to the RFC 3339 UTC form Helix expects (`2026-12-09T19:18:10Z`).
 * Hand-rolled because core has no date library, and the inverse of
 * [com.puretv.twitch.core.notify.GoLiveDetector.parseStartedAtMs].
 */
fun formatRfc3339Utc(epochMs: Long): String {
    val totalSeconds = epochMs.floorDiv(1000L)
    val days = totalSeconds.floorDiv(86_400L)
    val secOfDay = totalSeconds.mod(86_400L)
    // Howard Hinnant's civil_from_days.
    val z = days + 719_468
    val era = (if (z >= 0) z else z - 146_096) / 146_097
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = yoe + era * 400 + if (month <= 2) 1 else 0
    fun two(v: Long) = v.toString().padStart(2, '0')
    return "${year.toString().padStart(4, '0')}-${two(month)}-${two(day)}T" +
        "${two(secOfDay / 3600)}:${two(secOfDay % 3600 / 60)}:${two(secOfDay % 60)}Z"
}

/** "0:32", "1:05" — clips are short, so no hour field. */
fun formatClipDuration(seconds: Double): String {
    val total = kotlin.math.round(seconds.coerceAtLeast(0.0)).toLong()
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}
