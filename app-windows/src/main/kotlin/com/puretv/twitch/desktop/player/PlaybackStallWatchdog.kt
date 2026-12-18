package com.puretv.twitch.desktop.player

/**
 * Detects a live player that still reports PLAYING but whose clock has stopped,
 * or one that never got going at all. A recovery request reloads the local
 * /stream URL, minting a fresh Twitch playlist without requiring the user to
 * leave and re-enter the channel.
 *
 * Both checks give way to the local proxy's all-ad hold (see
 * [LocalStreamProxy.adHoldActivityMs]): while the proxy is waiting out a pre-roll
 * or an ad break, the player is meant to sit and wait, and a restart would mint a
 * new session that can open on an ad of its own. Without a hold, a stream that
 * does not start is restarted after [startupThresholdMs] rather than after the
 * longest hold there could have been.
 */
internal class PlaybackStallWatchdog(
    private val stallThresholdMs: Long = 15_000,
    /** How long a stream may buffer from the start without ever playing, when nothing is held. */
    private val startupThresholdMs: Long = DEFAULT_STARTUP_THRESHOLD_MS,
    /**
     * The most either check waits while the proxy holds the stream: longer than the
     * proxy can take over the first media playlist, all-ad hold included.
     */
    private val heldThresholdMs: Long = HELD_STARTUP_THRESHOLD_MS,
    /** After a hold ends, how long the player gets to load and play what it was given. */
    private val holdGraceMs: Long = HOLD_GRACE_MS,
) {
    companion object {
        /** Room for the master playlist and the player's own first segment loads. */
        private const val STARTUP_MARGIN_MS = 10_000L

        /**
         * A stream that is not being held: the variant fetch tries and the cleaner's
         * backup waits take about 12 s at worst, and the player normally starts in
         * one or two.
         */
        const val DEFAULT_STARTUP_THRESHOLD_MS = 20_000L

        /** The worst case while a pre-roll is held: the proxy's longest first playlist, plus loading it. */
        const val HELD_STARTUP_THRESHOLD_MS = LocalStreamProxy.MAX_FIRST_PLAYLIST_MS + STARTUP_MARGIN_MS

        const val HOLD_GRACE_MS = STARTUP_MARGIN_MS

        /**
         * Whether a wait that began at [waitingSinceMs] has gone on too long.
         * Past [thresholdMs] it has, unless the proxy has held this stream since the
         * wait began and either still is or let go less than [holdGraceMs] ago
         * ([holdActivityMs], see [LocalStreamProxy.adHoldActivityMs]). Even then,
         * past [heldThresholdMs] it has: no hold lasts that long.
         */
        internal fun overdue(
            waitingSinceMs: Long,
            nowMs: Long,
            thresholdMs: Long,
            holdActivityMs: Long?,
            heldThresholdMs: Long,
            holdGraceMs: Long,
        ): Boolean {
            val waited = nowMs - waitingSinceMs
            if (waited < thresholdMs) return false
            if (waited >= heldThresholdMs) return true
            val held = holdActivityMs ?: return true
            // A hold that ended before this wait began was for an earlier session.
            if (held < waitingSinceMs) return true
            return nowMs - held >= holdGraceMs
        }
    }

    private var lastPositionMs: Long? = null
    private var lastProgressAtMs: Long? = null
    private var hasObservedProgress = false
    private var bufferingSinceMs: Long? = null

    // Restarts asked for since the picture last moved. Survives [reset]: the viewer model
    // resets the watchdog on every start, and that must not forget a restart that did not help.
    private var restartsWithoutProgress = 0

    /**
     * Whether the restart just asked for by [sample] should mint a new Twitch session.
     * The first one reuses the cached session: a fresh one can open on a pre-roll of its
     * own, which is exactly what a viewer who just sat through an ad break does not need.
     * Only a restart that follows one that did not help (no movement in between) gives
     * the session up, since by then it may be dead.
     */
    val mintsFreshSession: Boolean get() = restartsWithoutProgress >= 2

    /**
     * True when the stream should be restarted. [holdActivityMs] is the proxy's
     * [LocalStreamProxy.adHoldActivityMs] for this stream's channel.
     */
    fun sample(status: PlayerStatus, nowMs: Long, holdActivityMs: Long? = null): Boolean =
        evaluate(status, nowMs, holdActivityMs).also { if (it) restartsWithoutProgress++ }

    private fun evaluate(status: PlayerStatus, nowMs: Long, holdActivityMs: Long?): Boolean {
        // Buffering counts as trying to play: a stream that stalls before its
        // first frame may never report PLAYING at all.
        if (!status.isPlaying && !status.isBuffering) {
            reset()
            return false
        }
        // Any movement of the clock means the stream got going, even while the player
        // still says it is buffering: a low-latency stream can sit just under its
        // buffer target for minutes and play fine. The startup check is only for a
        // stream whose clock never moved.
        val previousPosition = lastPositionMs
        val moved = previousPosition != null && status.positionMs != previousPosition
        if (moved) {
            hasObservedProgress = true
            restartsWithoutProgress = 0
            bufferingSinceMs = null
        }
        if (!hasObservedProgress && startedStalled(status, nowMs, holdActivityMs)) {
            // Give the restarted player a full startup window of its own.
            bufferingSinceMs = nowMs
            return true
        }
        if (!status.isPlaying) {
            lastPositionMs = status.positionMs
            if (moved) lastProgressAtMs = nowMs
            return false
        }

        if (previousPosition == null || moved) {
            lastPositionMs = status.positionMs
            lastProgressAtMs = nowMs
            return false
        }

        // Some live backends may never expose a useful clock. Do not restart a
        // healthy stream merely because its reported position stays at zero;
        // this check is armed only after this playback actually advanced once.
        if (!hasObservedProgress) return false

        val progressAt = lastProgressAtMs ?: nowMs.also { lastProgressAtMs = it }
        // A held ad break mid-stream drains the player's buffer and stops its clock;
        // the picture comes back on its own when the break ends.
        if (!overdue(progressAt, nowMs, stallThresholdMs, holdActivityMs, heldThresholdMs, holdGraceMs)) return false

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
    private fun startedStalled(status: PlayerStatus, nowMs: Long, holdActivityMs: Long?): Boolean {
        if (!status.isBuffering) {
            bufferingSinceMs = null
            return false
        }
        val since = bufferingSinceMs ?: nowMs.also { bufferingSinceMs = it }
        return overdue(since, nowMs, startupThresholdMs, holdActivityMs, heldThresholdMs, holdGraceMs)
    }

    fun reset() {
        lastPositionMs = null
        lastProgressAtMs = null
        hasObservedProgress = false
        bufferingSinceMs = null
    }
}
