package com.puretv.twitch.desktop.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** The window's [AmbientClock]. Null when not provided: looping decoration then holds still. */
val LocalAmbientClock = staticCompositionLocalOf<AmbientClock?> { null }

/**
 * One clock for the window's looping decoration: the LIVE pulse and the skeleton shimmer.
 *
 * Each LIVE dot used to run its own infinite transition and each skeleton its own frame
 * loop. On Compose Desktop anything waiting for a frame redraws the whole window, so a
 * grid of live cards kept the window rendering at the monitor's refresh rate (60 to 240
 * times a second) with the mouse idle. Now there is one writer per window. It runs only
 * while something is attached and the window can be seen, and it ticks at
 * [SLOW_TICK_MS] when only pulses are attached (a 2.8 s breathing cycle needs no more),
 * every display frame only while a shimmer is sweeping.
 *
 * Readers take [elapsedMs] in the draw or layer phase, so a tick never recomposes.
 */
class AmbientClock {
    private val elapsed = mutableLongStateOf(0L)
    private val slowUsers = mutableIntStateOf(0)
    private val smoothUsers = mutableIntStateOf(0)

    /** False while the window is minimized or hidden: nothing on it is seen, so nothing ticks. */
    var running by mutableStateOf(true)

    /** Milliseconds since the clock started; read it while drawing. */
    val elapsedMs: State<Long> get() = elapsed

    /** [smooth] users (a shimmer sweeping across a card) need every frame; the rest are throttled. */
    fun attach(smooth: Boolean) { if (smooth) smoothUsers.intValue++ else slowUsers.intValue++ }

    fun detach(smooth: Boolean) { if (smooth) smoothUsers.intValue-- else slowUsers.intValue-- }

    suspend fun run() {
        val origin = System.nanoTime()
        snapshotFlow { if (!running) Mode.Off else ambientMode(slowUsers.intValue, smoothUsers.intValue) }
            .collectLatest { mode ->
                fun now() = (System.nanoTime() - origin) / 1_000_000
                when (mode) {
                    Mode.Off -> Unit
                    // A sweep moves every frame, so it follows the frame clock.
                    Mode.Smooth -> while (true) withFrameMillis { elapsed.longValue = now() }
                    // Between pulse ticks nothing waits for a frame, so the window idles. The
                    // tick is written outside a frame callback: the write itself schedules
                    // the one redraw that shows it. Written inside one, it cost two.
                    Mode.Slow -> while (true) {
                        elapsed.longValue = now()
                        delay(SLOW_TICK_MS)
                    }
                }
            }
    }

    internal enum class Mode { Off, Slow, Smooth }

    companion object {
        /** About 30 a second: the pulse eases over 1.4 s, so finer steps are invisible. */
        const val SLOW_TICK_MS = 33L

        internal fun ambientMode(slowUsers: Int, smoothUsers: Int): Mode = when {
            smoothUsers > 0 -> Mode.Smooth
            slowUsers > 0 -> Mode.Slow
            else -> Mode.Off
        }
    }
}

/**
 * The window's [AmbientClock], running while the content is composed. [running] is false
 * while the window is minimized or hidden.
 */
@Composable
fun rememberAmbientClock(running: Boolean): AmbientClock {
    val clock = remember { AmbientClock() }
    SideEffect { clock.running = running }
    LaunchedEffect(clock) { clock.run() }
    return clock
}

/**
 * Keeps [clock] ticking while the caller is composed. Returns the clock's time, or null when
 * the caller should hold still: no clock, a video is playing ([LocalQuietMotion]), or
 * animation effects are off.
 */
@Composable
fun ambientTime(smooth: Boolean): State<Long>? {
    val clock = LocalAmbientClock.current
    if (clock == null || LocalQuietMotion.current || PureTvMotion.reduced) return null
    DisposableEffect(clock, smooth) {
        clock.attach(smooth)
        onDispose { clock.detach(smooth) }
    }
    return clock.elapsedMs
}

/**
 * The LIVE dot's opacity at [elapsedMs]: eases from 1 to 0.35 over [PureTvMotion.LivePulseMs]
 * and back, the same curve the per-dot infinite transition drew.
 */
fun livePulseAlpha(elapsedMs: Long): Float {
    val half = PureTvMotion.LivePulseMs.toLong()
    val t = Math.floorMod(elapsedMs, 2 * half)
    val fraction = (if (t < half) t else 2 * half - t).toFloat() / half
    return lerp(1f, 0.35f, PureTvMotion.Standard.transform(fraction))
}
