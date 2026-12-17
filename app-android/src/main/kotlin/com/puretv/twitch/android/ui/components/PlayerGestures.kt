package com.puretv.twitch.android.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.puretv.twitch.android.data.AppSettingsStore
import com.puretv.twitch.android.player.DoubleTapSeek
import com.puretv.twitch.android.player.SeekBurst
import com.puretv.twitch.android.player.SwipeLevels
import com.puretv.twitch.android.player.TapZone
import com.puretv.twitch.android.player.tapZoneOf
import com.puretv.twitch.android.ui.theme.PureTvMotion
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.compose.koinInject

// ---- Brightness and volume swipes (issue #46) ------------------------------------

enum class SwipeKind { Brightness, Volume }

/** What the swipe overlay shows: which level and where it is, 0 to 1. */
data class SwipeReading(val kind: SwipeKind, val level: Float)

/**
 * Brightness and volume for the player's vertical swipes. Brightness is this
 * Activity's window override only, never the system setting: it lasts while the
 * player is open, steps aside in picture-in-picture, and is dropped when the
 * player screen goes. Volume is the media stream, set silently (no system
 * slider) since the overlay already shows it.
 *
 * Owned by the player screen, not the player area inside it, because the area
 * leaves composition on every rotation and would reset the brightness mid-watch.
 */
@Stable
class PlayerSwipeState internal constructor(
    private val window: Window?,
    private val audio: AudioManager?,
    private val readSystemBrightness: () -> Int?,
) {
    /** The reading on screen; null once the overlay has faded. Read only by [PlayerSwipeIndicator]. */
    var reading by mutableStateOf<SwipeReading?>(null)
        private set

    /** A finger is on the video adjusting something. */
    var dragging by mutableStateOf(false)
        private set

    /** The brightness picked in this player visit; null until the viewer swipes. */
    private var brightness: Float? = null
    private var inPip = false

    fun canSwipe(kind: SwipeKind): Boolean = when (kind) {
        SwipeKind.Brightness -> window != null
        SwipeKind.Volume -> audio != null && !audio.isVolumeFixed
    }

    /** Starts a swipe and returns the level it starts from. */
    internal fun begin(kind: SwipeKind): Float {
        val level = when (kind) {
            SwipeKind.Brightness -> brightness
                ?: window?.attributes?.screenBrightness?.takeIf { it >= 0f }
                ?: readSystemBrightness()?.let(SwipeLevels::brightnessFromSystem)
                ?: 0.5f
            // Read fresh every time, so a change from the hardware keys is respected.
            SwipeKind.Volume -> audio?.let { SwipeLevels.volumeLevel(it.musicVolume(), it.minMusicVolume(), it.maxMusicVolume()) } ?: 0f
        }
        dragging = true
        reading = SwipeReading(kind, level)
        return level
    }

    internal fun drag(kind: SwipeKind, level: Float) {
        when (kind) {
            SwipeKind.Brightness -> {
                val value = level.coerceAtLeast(SwipeLevels.MIN_BRIGHTNESS)
                brightness = value
                if (!inPip) applyBrightness(value)
                reading = SwipeReading(kind, level)
            }
            SwipeKind.Volume -> {
                val am = audio ?: return
                val min = am.minMusicVolume()
                val max = am.maxMusicVolume()
                val index = SwipeLevels.volumeIndex(level, min, max)
                if (index != am.musicVolume()) {
                    // Flags 0: no system volume panel on top of ours.
                    runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0) }
                }
                reading = SwipeReading(kind, SwipeLevels.volumeLevel(index, min, max))
            }
        }
    }

    internal fun end() {
        dragging = false
    }

    /** The overlay finished its linger after the finger lifted. */
    internal fun clearReading() {
        if (!dragging) reading = null
    }

    /** The tiny PiP window should not dim or light the whole display. */
    internal fun setInPip(pip: Boolean) {
        inPip = pip
        applyBrightness(if (pip) null else brightness)
    }

    /** Leaving the player hands brightness back to the system. */
    internal fun release() {
        applyBrightness(null)
    }

    private fun applyBrightness(value: Float?) {
        val w = window ?: return
        val target = value ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val attrs = w.attributes
        if (attrs.screenBrightness != target) {
            attrs.screenBrightness = target
            w.attributes = attrs
        }
    }
}

private fun AudioManager.musicVolume(): Int = getStreamVolume(AudioManager.STREAM_MUSIC)
private fun AudioManager.maxMusicVolume(): Int = getStreamMaxVolume(AudioManager.STREAM_MUSIC)
private fun AudioManager.minMusicVolume(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Call from the player screen itself (see [PlayerSwipeState] for why). */
@Composable
fun rememberPlayerSwipeState(isInPip: Boolean): PlayerSwipeState {
    val context = LocalContext.current
    val state = remember(context) {
        val resolver = context.contentResolver
        PlayerSwipeState(
            window = context.findActivity()?.window,
            audio = context.getSystemService(AudioManager::class.java),
            readSystemBrightness = {
                runCatching { Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrNull()
            },
        )
    }
    LaunchedEffect(state, isInPip) { state.setInPip(isInPip) }
    DisposableEffect(state) { onDispose { state.release() } }
    return state
}

/** Settings > Swipe for brightness and volume. On until the saved value says otherwise. */
@Composable
fun rememberPlayerSwipeGesturesEnabled(): Boolean {
    val store = koinInject<AppSettingsStore>()
    val enabled = remember(store) { store.flow.map { it.playerSwipeGestures }.distinctUntilChanged() }
    return enabled.collectAsState(initial = true).value
}

/** Clear of Android's back gesture, which starts at either side edge. */
private val SIDE_DEAD_ZONE = 32.dp

/** Clear of the notification shade swipe and the player's top buttons. */
private val TOP_DEAD_ZONE = 40.dp

/** On a short portrait player the full range still needs a comfortable throw. */
private val MIN_SWIPE_SPAN = 180.dp

/**
 * Vertical swipes on the video: the left half sets brightness, the right half
 * volume. Put on the player's outermost box so it sees touches before the video
 * view and the tap layer do (the Initial pass), and claims one only once it has
 * clearly become a vertical drag. Taps, horizontal drags, a second finger and
 * anything starting in the edge strips (system back and shade gestures, the
 * seek bar via [bottomDeadZone]) are left alone; a claimed drag cancels the
 * touch underneath, so it never also toggles the controls.
 */
fun Modifier.playerSwipeGestures(
    state: PlayerSwipeState,
    enabled: Boolean,
    bottomDeadZone: Dp = 48.dp,
): Modifier = if (!enabled) this else pointerInput(state, bottomDeadZone) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val width = size.width.toFloat()
        val height = size.height.toFloat()
        val side = SIDE_DEAD_ZONE.toPx()
        val p = down.position
        if (p.x < side || p.x > width - side || p.y < TOP_DEAD_ZONE.toPx() || p.y > height - bottomDeadZone.toPx()) {
            return@awaitEachGesture
        }
        val kind = if (p.x < width / 2f) SwipeKind.Brightness else SwipeKind.Volume
        if (!state.canSwipe(kind)) return@awaitEachGesture

        val slop = viewConfiguration.touchSlop
        val span = max(height * 0.8f, MIN_SWIPE_SPAN.toPx())
        var pan = Offset.Zero
        var claimed = false
        var startLevel = 0f
        var dragY = 0f
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                // A second finger means a gesture this is not.
                if (event.changes.count { it.pressed } > 1) break
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    if (claimed) change.consume()
                    break
                }
                val delta = change.positionChangeIgnoreConsumed()
                if (!claimed) {
                    if (change.isConsumed) break
                    pan += delta
                    if (abs(pan.y) > slop && abs(pan.y) > abs(pan.x) * 1.5f) {
                        claimed = true
                        startLevel = state.begin(kind)
                        change.consume()
                    } else if (abs(pan.x) > slop) {
                        break
                    }
                } else {
                    dragY += delta.y
                    state.drag(kind, SwipeLevels.levelAfterDrag(startLevel, dragY, span))
                    change.consume()
                }
            }
        } finally {
            if (claimed) state.end()
        }
    }
}

/**
 * The small pill that shows the level while swiping: icon, bar and percentage
 * over a scrim, like the other chrome floating on the video. Lingers briefly
 * after the finger lifts, then fades. Reads the swipe state itself so a drag
 * recomposes only this pill, not the player around it.
 */
@Composable
fun PlayerSwipeIndicator(state: PlayerSwipeState, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    val reading = state.reading
    // Held so the pill keeps its content while it fades out.
    val last = remember { arrayOfNulls<SwipeReading>(1) }
    if (reading != null) last[0] = reading
    LaunchedEffect(state.dragging, reading == null) {
        if (!state.dragging && reading != null) {
            delay(SWIPE_LINGER_MS)
            state.clearReading()
        }
    }
    AnimatedVisibility(
        visible = reading != null,
        enter = fadeIn(tween(PureTvMotion.Fast)),
        exit = fadeOut(tween(PureTvMotion.Medium)),
        modifier = modifier,
    ) {
        val shown = reading ?: last[0] ?: return@AnimatedVisibility
        val icon = when (shown.kind) {
            SwipeKind.Brightness -> if (shown.level < 0.5f) ExpressiveIcons.BrightnessLow else ExpressiveIcons.BrightnessHigh
            SwipeKind.Volume -> when {
                shown.level <= 0f -> ExpressiveIcons.VolumeOff
                shown.level < 0.5f -> ExpressiveIcons.VolumeDown
                else -> ExpressiveIcons.VolumeUp
            }
        }
        Row(
            modifier = Modifier
                .height(36.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                icon,
                contentDescription = tr(if (shown.kind == SwipeKind.Brightness) Str.Brightness else Str.KeyVolume),
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
            LinearProgressIndicator(
                progress = { shown.level },
                color = c.primary,
                trackColor = Color.White.copy(alpha = 0.3f),
                drawStopIndicator = {},
                modifier = Modifier.width(96.dp).height(4.dp),
            )
            Text(
                "${(shown.level * 100).roundToInt()}",
                style = PureTvType.dataSmall,
                color = Color.White,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 22.dp),
            )
        }
    }
}

private const val SWIPE_LINGER_MS = 700L

// ---- Double tap to skip (past broadcasts) ----------------------------------------

/**
 * Taps on a past broadcast: one tap calls [onTap] (show or hide the controls)
 * after the double-tap timeout; a double tap on the left or right third skips
 * 10 seconds that way and starts a [SeekBurst], during which every further tap
 * skips again at once. A double tap in the middle third counts as one tap.
 */
internal fun Modifier.doubleTapSeekGestures(
    burst: MutableState<SeekBurst?>,
    onTap: () -> Unit,
    onSeekBy: (Long) -> Unit,
): Modifier = pointerInput(burst) {
    awaitEachGesture {
        awaitFirstDown()
        val up = waitForUpOrCancellation() ?: return@awaitEachGesture
        up.consume()
        val width = size.width.toFloat()

        // Inside a burst every tap counts straight away, no waiting for a second.
        // One in the middle third ends it and is an ordinary tap again.
        val continued = DoubleTapSeek.continueBurst(burst.value, tapZoneOf(up.position.x, width), up.uptimeMillis)
        if (continued != null) {
            burst.value = continued.burst
            if (continued.seekByMs != 0L) onSeekBy(continued.seekByMs) else onTap()
            return@awaitEachGesture
        }

        val secondDown = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() }
        if (secondDown == null) {
            onTap()
            return@awaitEachGesture
        }
        val secondUp = waitForUpOrCancellation()
        if (secondUp == null) {
            // The second touch turned into something else; the first was still a tap.
            onTap()
            return@awaitEachGesture
        }
        secondUp.consume()
        val started = DoubleTapSeek.startBurst(tapZoneOf(secondUp.position.x, width), secondUp.uptimeMillis)
        if (started == null) {
            onTap()
        } else {
            burst.value = started.burst
            onSeekBy(started.seekByMs)
        }
    }
}

/**
 * The skip feedback: a soft arc on the tapped side with the direction and the
 * running total ("30 seconds"). Its glyph pops on every tap; both animations are
 * finite, so nothing keeps drawing once the burst is over. Clears the burst a
 * moment after the last tap.
 */
@Composable
internal fun BoxScope.SeekBurstIndicator(burst: MutableState<SeekBurst?>) {
    val current = burst.value
    LaunchedEffect(current) {
        if (current != null) {
            delay(DoubleTapSeek.BURST_WINDOW_MS + 150L)
            if (burst.value === current) burst.value = null
        }
    }
    val last = remember { arrayOfNulls<SeekBurst>(1) }
    if (current != null) last[0] = current

    for (zone in listOf(TapZone.Back, TapZone.Forward)) {
        AnimatedVisibility(
            visible = current?.zone == zone,
            enter = fadeIn(tween(PureTvMotion.Fast)),
            exit = fadeOut(tween(PureTvMotion.Medium)),
            modifier = Modifier
                .align(if (zone == TapZone.Back) Alignment.CenterStart else Alignment.CenterEnd)
                .fillMaxHeight()
                .fillMaxWidth(0.36f),
        ) {
            val shown = current?.takeIf { it.zone == zone } ?: last[0]?.takeIf { it.zone == zone }
            val pop = remember { Animatable(1f) }
            LaunchedEffect(shown?.totalMs) {
                pop.snapTo(1.25f)
                pop.animateTo(1f, tween(PureTvMotion.Medium, easing = PureTvMotion.Standard))
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(seekArcShape(zone))
                    .background(Color.White.copy(alpha = 0.16f)),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        if (zone == TapZone.Back) ExpressiveIcons.SeekBack else ExpressiveIcons.SeekForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp).scale(pop.value),
                    )
                    Text(
                        trn(Str.DurationSeconds, (shown?.totalMs ?: DoubleTapSeek.SKIP_MS) / 1000),
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** An oval bulging in from the tapped edge, like the ripple players draw there. */
private fun seekArcShape(zone: TapZone) = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    if (zone == TapZone.Back) {
        addOval(Rect(left = -w * 0.9f, top = -h * 0.25f, right = w, bottom = h * 1.25f))
    } else {
        addOval(Rect(left = 0f, top = -h * 0.25f, right = w * 1.9f, bottom = h * 1.25f))
    }
}
