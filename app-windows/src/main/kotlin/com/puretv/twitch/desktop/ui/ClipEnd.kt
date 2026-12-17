package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.link.OpenTargetResolver

/**
 * When a clip has played to its end, for the clip player's end card. Pure, so it
 * is tested without a player.
 *
 * Neither backend says "ended" in [com.puretv.twitch.desktop.player.PlayerStatus]:
 * libVLC reports its last time and stays "playing", mpv (keep-open) holds the last
 * frame paused. What both do is stop moving within a moment of the end, so the
 * end is a position near the duration that has stopped advancing (or is paused).
 */
internal object ClipEnd {
    /** How often the player is looked at: often enough that the card follows the last frame. */
    const val POLL_MS = 400L

    /**
     * How near the end counts as the end. Smaller than [com.puretv.twitch.desktop.player.VodPlayback.END_SLACK_MS]:
     * two seconds is a long stretch of a 20 second clip to cover with a card.
     */
    const val SLACK_MS = 1_000L

    /** After a (re)start, the player's old position can linger this long; nothing ends in it. */
    const val SETTLE_MS = 1_500L

    fun reached(previousPositionMs: Long, positionMs: Long, durationMs: Long, isPlaying: Boolean): Boolean {
        if (durationMs <= 0 || positionMs < durationMs - SLACK_MS) return false
        return !isPlaying || positionMs == previousPositionMs
    }


    /** The words under a clip that would not start. */
    fun failureMessage(e: Throwable): String =
        if (e is ClipGoneException) OpenTargetResolver.CLIP_GONE else OpenTargetResolver.CLIP_LOOKUP_FAILED
}

/** Twitch has no playable clip behind a slug: deleted, or every encoding withheld. */
internal class ClipGoneException : Exception("clip not found")
