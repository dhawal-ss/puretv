package com.puretv.twitch.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import com.puretv.twitch.core.model.StreamUptime
import com.puretv.twitch.tv.ui.theme.PureTvTvType
import kotlinx.coroutines.delay

/**
 * The wall clock in whole minutes for every uptime badge, one ticker for the
 * whole app (the phone's LiveUptime, duplicated like the rest of the TV UI). It
 * wakes on the minute and only while the app is in front; only badge texts read it.
 */
val LocalTvMinuteClock = staticCompositionLocalOf<State<Long>> { mutableLongStateOf(System.currentTimeMillis()) }

@Composable
fun ProvideTvMinuteClock(content: @Composable () -> Unit) {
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
    CompositionLocalProvider(LocalTvMinuteClock provides now, content = content)
}

/**
 * How long the stream has been live ("2h 14m"), for the bottom-start corner of
 * a live thumbnail in the same mono white as the viewer count opposite.
 * Nothing when the start time is unknown (a cached card).
 */
@Composable
fun TvLiveUptimeText(startedAt: String, modifier: Modifier = Modifier) {
    val startedMs = remember(startedAt) { StreamUptime.startedAtMs(startedAt) } ?: return
    val label = StreamUptime.label(startedMs, LocalTvMinuteClock.current.value) ?: return
    Text(text = label, style = PureTvTvType.dataSmall, color = Color.White, maxLines = 1, modifier = modifier)
}

private const val MINUTE_MS = 60_000L
