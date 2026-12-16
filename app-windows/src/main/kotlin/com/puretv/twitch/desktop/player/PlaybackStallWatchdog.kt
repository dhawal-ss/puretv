package com.puretv.twitch.desktop.player

/**
 * Detects a live player that still reports PLAYING but whose clock has stopped,
 * or one that never got going at all. A recovery request reloads the local
 * /stream URL, minting a fresh Twitch playlist without requiring the user to
 * leave and re-enter the channel.
 */
internal class PlaybackStallWatchdog(
    private val stallThresholdMs: Long = 15_000,
    /**
     * How long a stream may buffer from the start without ever playing. Longer
     * than the proxy can take over the first media playlist, all-ad hold
     * included, so a pre-roll that is being waited out is never restarted:
     * a restart mints a new session, which can open on a pre-roll of its own.
     */
    private val startupThresholdMs: Long = DEFAULT_STARTUP_THRESHOLD_MS,
) {
    companion object {
        /** Room for the master playlist and the player's own first segment loads. */
        private const val STARTUP_MARGIN_MS = 10_000L

        const val DEFAULT_STARTUP_THRESHOLD_MS = LocalStreamProxy.MAX_FIRST_PLAYLIST_MS + STARTUP_MARGIN_MS
    }

    private var lastPositionMs: Long? = null
    private var lastProgressAtMs: Long? = null
    private var hasObservedProgress = false
    private var bufferingSinceMs: Long? = null

    fun sample(status: PlayerStatus, nowMs: Long): Boolean {
        // Buffering counts as trying to play: a stream that stalls before its
        // first frame may never report PLAYING at all.
        if (!status.isPlaying && !status.isBuffering) {
            reset()
            return false
        }
        if (!hasObservedProgress && startedStalled(status, nowMs)) {
            // Give the restarted player a full startup window of its own.
            bufferingSinceMs = nowMs
            return true
        }
        if (!status.isPlaying) return false

        val previousPosition = lastPositionMs
        if (previousPosition == null || status.positionMs != previousPosition) {
            if (previousPosition != null) {
                hasObservedProgress = true
                bufferingSinceMs = null
            }
            lastPositionMs = status.positionMs
            lastProgressAtMs = nowMs
            return false
        }

        // Some live backends may never expose a useful clock. Do not restart a
        // healthy stream merely because its reported position stays at zero;
        // this check is armed only after this playback actually advanced once.
        if (!hasObservedProgress) return false

        val progressAt = lastProgressAtMs ?: nowMs.also { lastProgressAtMs = it }
        if (nowMs - progressAt < stallThresholdMs) return false

        // Give the restarted player a full threshold window to make progress
        // before requesting another recovery.
        lastProgressAtMs = nowMs
        return true
    }

    /**
     * True once the player has buffered without a break since it started and
     * nothing has played. A clock-less backend that is playing reports no
     * buffering, so it never trips this.
     */
    private fun startedStalled(status: PlayerStatus, nowMs: Long): Boolean {
        if (!status.isBuffering) {
            bufferingSinceMs = null
            return false
        }
        val since = bufferingSinceMs ?: nowMs.also { bufferingSinceMs = it }
        return nowMs - since >= startupThresholdMs
    }

    fun reset() {
        lastPositionMs = null
        lastProgressAtMs = null
        hasObservedProgress = false
        bufferingSinceMs = null
    }
}
