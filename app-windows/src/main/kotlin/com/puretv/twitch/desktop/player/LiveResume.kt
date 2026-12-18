package com.puretv.twitch.desktop.player

/**
 * What resuming a paused live stream does. A live HLS window only keeps the last half
 * minute or so, and a player told to carry on from where it paused asks for segments
 * that have scrolled out of it: VLC sat frozen and then went black, mpv the same. So a
 * pause longer than [IN_PLACE_MS] restarts the stream at the live edge, as Twitch's own
 * player does; a short one (a quick tap of the button) carries on where it was. Past
 * broadcasts always carry on in place.
 */
internal object LiveResume {
    /** A pause up to this long resumes in place. */
    const val IN_PLACE_MS = 3_000L

    fun restartAtLiveEdge(isLive: Boolean, pausedAtMs: Long?, nowMs: Long): Boolean =
        isLive && pausedAtMs != null && nowMs - pausedAtMs >= IN_PLACE_MS
}
