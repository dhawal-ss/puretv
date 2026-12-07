package com.puretv.twitch.android.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import com.puretv.twitch.android.ui.theme.LocalReducedMotion
import com.puretv.twitch.android.ui.theme.PureTvMotion

/**
 * The frame of both watch screens: the video, with a pane beside it in landscape
 * and fullscreen, or the page under it in portrait.
 *
 * The video is always this layout's first child, whatever the orientation, so
 * turning the phone, going fullscreen or entering picture-in-picture only resizes
 * it. The PlayerView and its surface stay where they are and the picture carries
 * on, where swapping between a Row and a Column used to rebuild the view and
 * blink the video black on every rotation.
 *
 * The side pane opens and closes by animating its share of the width, so the
 * video widens smoothly when chat is hidden instead of jumping. Its content keeps
 * the open width throughout and is revealed from the right edge, so chat lines
 * never re-wrap mid-animation. A rotation or a PiP switch re-lays the whole
 * screen at once, and the pane snaps with it rather than sliding afterwards.
 *
 * @param sideBySide landscape or fullscreen: the pane goes beside the video.
 * @param sideShare the share of the width the pane takes while open.
 * @param sideOpen whether the pane is open (only used [sideBySide]).
 * @param instant skip the animation, for a divider being dragged.
 * @param side the pane, given the whole layout's width in pixels for drag maths.
 * @param below the page under the video in portrait.
 */
@Composable
fun PlayerLayout(
    sideBySide: Boolean,
    isInPip: Boolean,
    sideShare: Float,
    sideOpen: Boolean,
    player: @Composable (Modifier) -> Unit,
    side: @Composable RowScope.(totalWidthPx: Float) -> Unit,
    below: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    instant: Boolean = false,
) {
    val reduced = LocalReducedMotion.current
    val target = if (sideBySide && sideOpen && !isInPip) sideShare else 0f

    val arrangement = sideBySide to isInPip
    val lastArrangement = remember { arrayOfNulls<Any>(1) }
    val relaid = lastArrangement[0] != null && lastArrangement[0] != arrangement
    SideEffect { lastArrangement[0] = arrangement }

    val share by animateFloatAsState(
        targetValue = target,
        animationSpec = when {
            instant || reduced || relaid -> snap()
            target > 0f -> tween(PureTvMotion.Medium, easing = PureTvMotion.Standard)
            else -> tween(PureTvMotion.Exit, easing = PureTvMotion.Standard)
        },
        label = "playerSidePane",
    )

    BoxWithConstraints(modifier = modifier) {
        val width = maxWidth
        val widthPx = with(LocalDensity.current) { width.toPx() }
        player(
            when {
                isInPip -> Modifier.fillMaxSize()
                sideBySide -> Modifier.fillMaxHeight().width(width * (1f - share))
                else -> Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            },
        )
        if (!isInPip) {
            if (sideBySide) {
                if (share > 0f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .fillMaxHeight()
                            .width(width * share)
                            .clipToBounds(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxHeight()
                                .wrapContentWidth(Alignment.Start, unbounded = true)
                                .width(width * sideShare),
                        ) {
                            side(widthPx)
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize().padding(top = width * 9f / 16f), content = below)
            }
        }
    }
}
