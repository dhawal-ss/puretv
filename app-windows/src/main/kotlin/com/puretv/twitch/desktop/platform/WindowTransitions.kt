package com.puretv.twitch.desktop.platform

import com.puretv.twitch.core.perf.TimingLog
import java.awt.Rectangle
import java.awt.Window
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Which PureTV windows are in the middle of a fullscreen or mini player change, and which
 * the player has taken over (fullscreen or mini, settled or not).
 *
 * One fullscreen change resizes several native surfaces at once: the window's own
 * swapchain, the video's Direct3D child window (with RTX Video's upscaler in it) and the
 * see-through controls window. Anything that would react to each of those resizes (the
 * video re-measuring itself, the controls window following the video, the window size
 * being saved) waits here for the change to settle and then acts once. UI thread only.
 */
object WindowTransitions {
    private val moving: MutableMap<Window, Long> = Collections.synchronizedMap(WeakHashMap())
    private val held: MutableSet<Window> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))
    private val settledListeners = CopyOnWriteArrayList<(Window) -> Unit>()

    /** True while any window is changing. */
    val anyMoving: Boolean get() = moving.isNotEmpty()

    /** True while [window] is changing. */
    fun isMoving(window: Window): Boolean = moving.containsKey(window)

    /** True while the player holds [window] (fullscreen or mini) or it is changing: its geometry is not its own. */
    fun takenOver(window: Window): Boolean = isMoving(window) || held.contains(window)

    fun setHeld(window: Window, on: Boolean) {
        if (on) held.add(window) else held.remove(window)
    }

    /** [window] starts a change. [what] names it in timing.log (fs.enter, fs.exit, mini.enter...). */
    fun begin(window: Window, what: String) {
        moving[window] = System.nanoTime()
        breadcrumb("$what.begin")
    }

    /** The native part of the change returned (the window has its new bounds, or asked the OS for them). */
    fun nativeDone(window: Window, what: String) {
        val started = moving[window] ?: return
        breadcrumb("fs.native.done", (System.nanoTime() - started) / 1_000_000, what)
    }

    /** [window]'s change settled: everything that waited runs once. */
    fun end(window: Window, what: String) {
        val started = moving.remove(window) ?: return
        breadcrumb("fs.settled", (System.nanoTime() - started) / 1_000_000, what)
        settledListeners.forEach { runCatching { it(window) } }
    }

    /** Called on the UI thread with the window each time a change settles. Returns the remover. */
    fun onSettled(listener: (Window) -> Unit): () -> Unit {
        settledListeners.add(listener)
        return { settledListeners.remove(listener) }
    }

    // The machine that reported the fullscreen crash rebooted without a bug check, so a log
    // line still sitting in the OS cache would be lost with it: each step goes to disk.
    private fun breadcrumb(event: String, ms: Long = 0, detail: String = "") {
        TimingLog.log(event, ms, detail)
        TimingFileSink.flush()
    }
}

/**
 * Decides when a window that was just resized by a fullscreen or mini change has settled:
 * its bounds held still for [stableTicks] looks in a row after at least [minMs], and the OS
 * reports what was asked for ([reached]); or [maxMs] passed, so a change that never
 * reports back cannot hold everything up. No AWT in it, so it can be tested.
 */
class SettleTracker(
    private val minMs: Long = 120,
    private val maxMs: Long = 1_500,
    private val stableTicks: Int = 2,
) {
    private var startedMs = 0L
    private var last: Rectangle? = null
    private var still = 0

    fun start(nowMs: Long, bounds: Rectangle) {
        startedMs = nowMs
        last = bounds
        still = 0
    }

    /** One look at the window; true once it has settled. */
    fun look(nowMs: Long, bounds: Rectangle, reached: Boolean): Boolean {
        if (bounds == last) still++ else {
            still = 0
            last = bounds
        }
        val elapsed = nowMs - startedMs
        if (elapsed >= maxMs) return true
        return elapsed >= minMs && reached && still >= stableTicks
    }
}

/**
 * Watches [window] after a change until [SettleTracker] says it settled, then calls
 * [onSettled] once. [reached] says whether the OS shows what was asked (macOS and Linux
 * fullscreen animate for a while after the request). UI thread only.
 */
class SettleWatch(
    private val window: Window,
    maxMs: Long,
    private val reached: () -> Boolean = { true },
    private val onSettled: () -> Unit,
) {
    private val tracker = SettleTracker(maxMs = maxMs)
    private val timer = javax.swing.Timer(TICK_MS) { look() }.apply { isRepeats = true }

    val running: Boolean get() = timer.isRunning

    fun start() {
        tracker.start(System.currentTimeMillis(), window.bounds)
        timer.restart()
    }

    fun cancel() {
        timer.stop()
    }

    private fun look() {
        val done = !window.isDisplayable ||
            tracker.look(System.currentTimeMillis(), window.bounds, runCatching(reached).getOrDefault(true))
        if (done) {
            timer.stop()
            onSettled()
        }
    }

    private companion object {
        const val TICK_MS = 40
    }
}
