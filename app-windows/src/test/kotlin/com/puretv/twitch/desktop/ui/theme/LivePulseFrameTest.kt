package com.puretv.twitch.desktop.ui.theme

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.puretv.twitch.desktop.ui.components.LivePill
import com.puretv.twitch.desktop.ui.components.Skeleton
import com.puretv.twitch.desktop.ui.testing.redrawsPerSecond
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * How many times a second a screen of LIVE badges makes the window redraw. The scene here
 * renders only when it asks to be invalidated, as a desktop window does, and on Compose
 * Desktop each of those redraws the whole window. So this is the cost of browsing a grid
 * with the pointer still.
 */
class LivePulseFrameTest {
    private fun clockedRedraws(content: @Composable () -> Unit): Int = redrawsPerSecond {
        val clock = rememberAmbientClock(running = true)
        CompositionLocalProvider(LocalAmbientClock provides clock) { content() }
    }

    @Test fun aGridOfLiveCardsLetsTheWindowIdle() {
        val before = clockedRedraws { Column { repeat(24) { OldPulsingDot() } } }
        val after = clockedRedraws { Column { repeat(24) { LivePill() } } }
        println("24 live cards, window redraws per second: before=$before after=$after")
        assertTrue(before >= 40, "the old per-badge pulse asked for every frame: $before")
        assertEquals(0, after)
    }

    @Test fun theHeroPulseIsThrottled() {
        val everyFrame = clockedRedraws { Column { repeat(24) { OldPulsingDot() } } }
        val hero = clockedRedraws { Column { LivePill(pulse = true); repeat(24) { LivePill() } } }
        println("hero pulse plus 24 cards, window redraws per second: $hero (every frame: $everyFrame)")
        // About 30 a second against 60; a loaded test machine shifts both.
        assertTrue(hero in 5 until everyFrame, "the shared clock ticks about 30 times a second: $hero of $everyFrame")
    }

    @Test fun skeletonsShareOneSweep() {
        // Still animated every frame while loading, but from one writer, not one loop each.
        val busy = clockedRedraws { Column { repeat(32) { Skeleton(Modifier.size(20.dp)) } } }
        println("32 skeleton blocks, window redraws per second: $busy")
        assertTrue(busy >= 30, "the shimmer sweeps every frame: $busy")
    }

    /** The dot as it was: an infinite transition per badge. */
    @Composable
    private fun OldPulsingDot() {
        val alpha = rememberInfiniteTransition(label = "old").animateFloat(
            1f, 0.35f, infiniteRepeatable(tween(PureTvMotion.LivePulseMs), RepeatMode.Reverse), label = "old",
        )
        Box(Modifier.size(7.dp).graphicsLayer { this.alpha = alpha.value }.background(Color.Red))
    }
}
