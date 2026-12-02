package com.puretv.twitch.desktop.ui.emotes

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/** Whether animated emotes should play. Provided from AppSettings.animateEmotes at the app root. */
val LocalEmoteAnimation = staticCompositionLocalOf { false }

/** The shared decoded-frame cache. Null when not provided (then we render statically). */
val LocalEmoteFrameCache = staticCompositionLocalOf<EmoteFrameCache?> { null }

/** The window's one emote clock (see [EmoteClock]). Null when not provided: emotes then hold still. */
val LocalEmoteClock = staticCompositionLocalOf<EmoteClock?> { null }

/**
 * One clock for every animated emote in a window, ticking [EmoteClock.TICK_MS] apart and
 * only while an animated emote is on screen.
 *
 * Each emote used to wait for every display frame itself. On Compose Desktop anything
 * waiting for a frame makes the whole window draw again, so one animated emote in chat
 * redrew the window at the monitor's refresh rate (60 to 240 times a second) and
 * recomposed itself on every frame change. Now the window redraws at most 50 times a
 * second, emotes read the clock only while drawing (no recomposition), and every copy of
 * the same emote shows the same frame.
 */
class EmoteClock {
    private val elapsed = mutableLongStateOf(0L)
    private val users = mutableIntStateOf(0)

    /** Milliseconds since the clock first ran; read it in the draw phase. */
    val elapsedMs: State<Long> get() = elapsed

    fun attach() { users.intValue++ }

    fun detach() { users.intValue-- }

    /** Ticks while anything is attached; pauses (no redraws at all) when nothing is. */
    suspend fun run() {
        val origin = System.nanoTime()
        snapshotFlow { users.intValue > 0 }.collectLatest { active ->
            while (active) {
                elapsed.longValue = (System.nanoTime() - origin) / 1_000_000
                delay(TICK_MS)
            }
        }
    }

    companion object {
        /** 50 a second: emote frames hold 20 to 100 ms, so finer steps show nothing new. */
        const val TICK_MS = 20L
    }
}

/** The window's [EmoteClock], running for as long as the window's content is composed. */
@Composable
fun rememberEmoteClock(): EmoteClock {
    val clock = remember { EmoteClock() }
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
    DisposableEffect(clock) {
        clock.attach()
        onDispose { clock.detach() }
    }
    val painter = remember(current, clock) { EmoteFramePainter(current, clock.elapsedMs) }
    Image(painter = painter, contentDescription = name, modifier = modifier)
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
    private val timeline = FrameTimeline(frames.durationsMs)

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
