package com.puretv.twitch.desktop.ui

/**
 * Paces the changes that move or resize a whole window (fullscreen in and out, the mini
 * player). No AWT in it, so it can be tested.
 *
 * - Asking for what the window already shows does nothing.
 * - Only one change runs at a time. Anything asked for meanwhile waits, and only the last
 *   request is kept: a burst of toggles ends on what the viewer asked for last, without
 *   replaying each step.
 * - A change starts at least [minIntervalMs] after the one before it started.
 *
 * Changes that leave the window alone (theater) go straight through.
 */
class TransitionGate<T : Any>(
    private val minIntervalMs: Long = 300,
    private val movesWindow: (from: T, to: T) -> Boolean,
) {
    sealed interface Decision {
        /** Apply it now (and, when it moves the window, call [settled] once that is done). */
        data object Apply : Decision

        /** Kept for later: after the change in progress settles. */
        data object Queued : Decision

        /** Kept for later: ask again after [delayMs] through [takeDue]. */
        data class Deferred(val delayMs: Long) : Decision

        /** Nothing to do. */
        data object Ignored : Decision
    }

    /** True while a change that moves the window is running. */
    var inFlight: Boolean = false
        private set

    /** The request waiting its turn, if any. */
    var pending: T? = null
        private set

    private var lastStartMs: Long? = null

    /** The viewer asks for [target] while the window shows [current] (or is on its way to it). */
    fun request(target: T, current: T, nowMs: Long): Decision {
        if (inFlight) {
            pending = target.takeIf { it != current }
            return Decision.Queued
        }
        pending = null
        if (target == current) return Decision.Ignored
        if (movesWindow(current, target)) {
            val wait = lastStartMs?.let { it + minIntervalMs - nowMs } ?: 0
            if (wait > 0) {
                pending = target
                return Decision.Deferred(wait)
            }
            inFlight = true
            lastStartMs = nowMs
        }
        return Decision.Apply
    }

    /** The running change settled with the window showing [current]: what to apply next, if anything. */
    fun settled(current: T): T? {
        inFlight = false
        val next = pending
        pending = null
        return next?.takeIf { it != current }
    }

    /** A deferred request's time came: hand it back to be asked again. */
    fun takeDue(): T? {
        if (inFlight) return null
        val next = pending
        pending = null
        return next
    }

    /** Forget everything in progress (the window was hidden or closed mid-change). */
    fun reset() {
        inFlight = false
        pending = null
    }
}
