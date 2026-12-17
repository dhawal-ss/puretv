package com.puretv.twitch.core.model

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.notify.GoLiveDetector

/**
 * How long a stream has been live, for the badge on live thumbnails. Pure: the
 * caller passes the clock, so the phone and TV can share one minute-granular
 * tick instead of every card reading the time on its own.
 */
object StreamUptime {
    /** Helix / GQL `started_at` to epoch milliseconds, or null when blank or malformed. */
    fun startedAtMs(startedAtIso: String): Long? =
        if (startedAtIso.isBlank()) null else GoLiveDetector.parseStartedAtMs(startedAtIso)

    /**
     * "2h 14m" from an hour on, "42m" under one, the same wording as the desktop
     * channel stats. Null without a start time. A device clock a few minutes
     * behind Twitch's would put a fresh stream's start in the future; that reads
     * as "0m" rather than hiding the badge, but a start far in the future is
     * nonsense and shows nothing.
     */
    fun label(startedAtMs: Long?, nowMs: Long): String? {
        if (startedAtMs == null) return null
        val elapsedMs = nowMs - startedAtMs
        if (elapsedMs < -CLOCK_SKEW_MS) return null
        val minutes = elapsedMs.coerceAtLeast(0L) / 60_000
        val hours = minutes / 60
        return if (hours > 0) {
            tr(Str.UptimeHoursMinutes, "h" to hours.toString(), "m" to (minutes % 60).toString())
        } else {
            tr(Str.UptimeMinutes, "m" to minutes.toString())
        }

    }

    private const val CLOCK_SKEW_MS = 5 * 60_000L
}
