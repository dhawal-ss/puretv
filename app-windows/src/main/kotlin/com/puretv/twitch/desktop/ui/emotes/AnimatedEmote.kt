package com.puretv.twitch.desktop.ui.emotes

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/** Whether animated emotes should play. Provided from AppSettings.animateEmotes at the app root. */
val LocalEmoteAnimation = staticCompositionLocalOf { false }

/** The shared decoded-frame cache. Null when not provided (then we render statically). */
val LocalEmoteFrameCache = staticCompositionLocalOf<EmoteFrameCache?> { null }

/** The window's one emote clock (see [EmoteClock]). Null when not provided: emotes then hold still. */
val LocalEmoteClock = staticCompositionLocalOf<EmoteClock?> { null }

/**
 * One clock for every animated emote in a window. It moves only when an emote on screen is
 * due to show its next frame, and only while one is attached and the window can be seen.
 *
 * Each emote used to wait for every display frame itself, which redrew the window at the
 * monitor's refresh rate. Then a shared 50 Hz timer did, off vsync, whether or not any
 * emote had a new frame to show, and on through a minimized window. Now the clock works out
 * when the next frame change of any attached emote falls ([nextFrameChange]), sleeps until
 * then with nothing waiting for a frame (so the window can idle), and writes the time. The
 * write schedules the one redraw that shows it, on the window's next vsync; writing inside
 * a `withFrameMillis` callback instead measured two redraws per tick on Compose Desktop 1.7
 * (see EmoteRedrawTest). Emotes read the time only while drawing (no recomposition), each
 * in its own layer, and every copy of the same emote shows the same frame.
 */
class EmoteClock {
    private val elapsed = mutableLongStateOf(0L)
    private val users = mutableIntStateOf(0)
    // Attached timelines and how many on-screen copies use each. Touched from composition and
    // from the clock's loop, which a test can resume on another thread.
    private val timelines = HashMap<FrameTimeline, Int>()
    private val attached = Channel<Unit>(Channel.CONFLATED)

    /** False while the window is minimized or hidden: the clock stops (audit D20). */
    var running by mutableStateOf(true)

    /** Milliseconds since the clock first ran; read it in the draw phase. */
    val elapsedMs: State<Long> get() = elapsed

    fun attach(timeline: FrameTimeline) {
        synchronized(timelines) { timelines[timeline] = (timelines[timeline] ?: 0) + 1 }
        users.intValue++
        // A newly shown emote may change frame sooner than the one the clock is sleeping for.
        attached.trySend(Unit)
    }

    fun detach(timeline: FrameTimeline) {
        synchronized(timelines) {
            val n = timelines[timeline] ?: return@synchronized
            if (n <= 1) timelines.remove(timeline) else timelines[timeline] = n - 1
        }
        users.intValue--
    }

    /** Ticks while anything is attached and [running]; pauses (no redraws at all) otherwise. */
    suspend fun run() {
        val origin = System.nanoTime()
        fun now() = (System.nanoTime() - origin) / 1_000_000
        snapshotFlow { running && users.intValue > 0 }.collectLatest { active ->
            if (!active) return@collectLatest
            // Time moved on while paused or idle: show where every emote is now.
            elapsed.longValue = now()
            while (true) {
                val shown = elapsed.longValue
                val next = synchronized(timelines) { nextFrameChange(shown, timelines.keys) }
                if (next == Long.MAX_VALUE) {
                    // Only stills attached: nothing to do until another emote arrives.
                    attached.receive()
                    continue
                }
                val wait = maxOf(next, shown + MIN_TICK_MS) - now()
                if (wait > 0 && withTimeoutOrNull(wait) { attached.receive() } != null) continue
                elapsed.longValue = now()
            }
        }
    }

    companion object {
        /**
         * The clock never moves more often than this. Up to every frame on a 60 Hz display,
         * and about the old 50 a second on faster ones: emote frames hold 20 to 100 ms.
         */
        const val MIN_TICK_MS = 15L
    }
}

/**
 * The window's [EmoteClock], running for as long as the window's content is composed.
 * [running] is false while the window is minimized or hidden.
 */
@Composable
fun rememberEmoteClock(running: Boolean = true): EmoteClock {
    val clock = remember { EmoteClock() }
    SideEffect { clock.running = running }
    LaunchedEffect(clock) { clock.run() }
    return clock
}

/**
 * Plays an animated emote from [url]. While frames load (or if decode fails / no cache) it
 * renders the static frame via [staticFallback] so the emote is never blank. The frame is
 * chosen from the window's [EmoteClock] while drawing.
 *
 * Frames are only fetched once [staticFallback] reports (through its last argument) that
 * Coil has loaded the image: the file is then in Coil's disk cache and is read from there,
 * where loading both at once downloaded every new animated emote twice.
 *
 * With [probe] set, [url] may well be a still image (a Twitch emote: IRC does not say which
 * ones move). It is then never downloaded for frames, only read back from the disk cache
 * and checked, and once known to be static it costs one lookup.
 */
@Composable
fun AnimatedEmote(
    url: String,
    name: String,
    modifier: Modifier,
    probe: Boolean = false,
    /** Shown until the frames are ready; see the comment where it is used. */
    stillUrl: String? = null,
    staticFallback: @Composable (url: String, name: String, modifier: Modifier, onLoaded: () -> Unit) -> Unit,
) {
    val cache = LocalEmoteFrameCache.current
    // Remembered, so a row does not switch branches (and reload its image) when the verdict lands.
    val knownStatic = remember(cache, url) { cache?.isStatic(url) ?: true }
    if (cache == null || knownStatic) { staticFallback(url, name, modifier) {}; return }

    // Hold a reference for this url while composed so the cache never frees its native frames
    // mid-render (an LRU eviction can target an on-screen entry); release on dispose/url change.
    // Taken while composing, before the peek below, so an eviction cannot land in between.
    remember(cache, url) { EmoteRetainer(cache, url) }

    // Frames decoded earlier (the emote scrolled back in, or another row has it) show at once.
    var frames by remember(url) { mutableStateOf(cache.peek(url)) }
    var loaded by remember(url) { mutableStateOf(false) }
    // A still to show while the animated file downloads (the emote picker): with one, the
    // tile is never blank while hundreds of KB arrive, and the animated file is fetched
    // into the disk cache right away instead of after a first load of it through Coil.
    if (stillUrl != null && !probe) {
        LaunchedEffect(url) {
            if (frames == null) {
                try {
                    CoilEmoteDownloader.download(url)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // frames() below downloads it itself.
                }
                frames = cache.frames(url, download = true)
            }
        }
        val shown = frames
        if (shown == null || shown.frames.isEmpty()) {
            staticFallback(stillUrl, name, modifier) {}
            return
        }
    }
    LaunchedEffect(url, loaded) {
        if (loaded && frames == null) frames = cache.frames(url, download = !probe)
    }

    val current = frames
    val clock = LocalEmoteClock.current
    if (current == null || current.frames.isEmpty()) {
        staticFallback(url, name, modifier) { loaded = true }
        return
    }
    if (clock == null) {
        Image(bitmap = current.frames[0], contentDescription = name, modifier = modifier)
        return
    }
    DisposableEffect(clock, current) {
        clock.attach(current.timeline)
        onDispose { clock.detach(current.timeline) }
    }
    val painter = remember(current, clock) { EmoteFramePainter(current, clock.elapsedMs) }
    // Its own layer: a clock tick then re-records this emote's drawing alone, where it used
    // to re-record the whole chat panel the emote sits in.
    Image(painter = painter, contentDescription = name, modifier = modifier.graphicsLayer())
}

/** Holds [cache]'s reference on [url] from composition until it leaves, or is abandoned. */
private class EmoteRetainer(private val cache: EmoteFrameCache, private val url: String) : RememberObserver {
    init { cache.retain(url) }

    override fun onRemembered() {}

    override fun onForgotten() { cache.release(url) }

    override fun onAbandoned() { cache.release(url) }
}

/**
 * Draws the frame [frames] shows at the clock's time. The clock is read in [onDraw], so a
 * tick only redraws the emote. Mipmapped sampling: frames can still be drawn well under
 * their decoded size (on a 100% display), which plain bilinear made jagged.
 */
private class EmoteFramePainter(
    private val frames: AnimatedEmoteFrames,
    private val clockMs: State<Long>,
) : Painter() {
    private val timeline = frames.timeline

    // The emote's own size, not the scaled-down frames': layout matches the static image.
    override val intrinsicSize: Size = Size(frames.width.toFloat(), frames.height.toFloat())

    override fun DrawScope.onDraw() {
        val index = timeline.indexAt(clockMs.value).coerceIn(0, frames.frames.lastIndex)
        drawImage(
            image = frames.frames[index],
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
    }
}
