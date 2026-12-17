package com.puretv.twitch.android.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.StreamUptime
import kotlinx.coroutines.delay

/**
 * The wall clock, in whole minutes, for every uptime badge on screen. One ticker
 * for the whole app rather than one per card: it wakes on the minute, only while
 * the app is in front, and only the badge texts that read it recompose. Outside
 * [ProvideMinuteClock] it is the time the first read happened, which never moves.
 */
val LocalMinuteClock = staticCompositionLocalOf<State<Long>> { mutableLongStateOf(System.currentTimeMillis()) }

@Composable
fun ProvideMinuteClock(content: @Composable () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val t = System.currentTimeMillis()
                now.longValue = t
                delay(MINUTE_MS - t % MINUTE_MS)
            }
        }
    }
    CompositionLocalProvider(LocalMinuteClock provides now, content = content)
}

/** "2h 14m" since [startedAt] (Helix `started_at`), on the shared minute clock. Null without a start time. */
@Composable
fun rememberLiveUptime(startedAt: String): String? {
    val startedMs = remember(startedAt) { StreamUptime.startedAtMs(startedAt) } ?: return null
    return StreamUptime.label(startedMs, LocalMinuteClock.current.value)
}

/**
 * How long the stream has been live, for the bottom-start corner of a live
 * thumbnail: the same mono white as the viewer count in the opposite corner.
 * Draws nothing when the stream's start time is unknown (a cached card).
 */
@Composable
fun LiveUptimeText(
    startedAt: String,
    modifier: Modifier = Modifier,
    style: TextStyle = PureTvType.dataSmall,
    color: Color = Color.White,
) {
    val label = rememberLiveUptime(startedAt) ?: return
    Text(
        label,
        style = style,
        color = color,
        maxLines = 1,
        modifier = modifier.semantics { contentDescription = tr(Str.LiveForDesc, "time" to label) },
    )
}

private const val MINUTE_MS = 60_000L
