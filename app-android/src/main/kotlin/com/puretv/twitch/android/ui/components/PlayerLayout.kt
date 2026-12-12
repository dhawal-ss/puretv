package com.puretv.twitch.android.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.puretv.twitch.android.ui.theme.LocalReducedMotion
import com.puretv.twitch.android.ui.theme.PureTvMotion
import com.puretv.twitch.android.ui.theme.PureTvTheme
import kotlin.math.roundToInt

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
 * The side pane slides in and out over the video, and the video changes width
 * once per open or close, never per frame: resizing a SurfaceView reallocates its
 * buffers, and doing that every frame of the animation stuttered and could flicker.
 * Opening, the pane slides over the full-width video and the video narrows when it
 * lands; closing, the video widens at once under the pane as it slides away. The
 * pane's content keeps the open width throughout, so chat lines never re-wrap
 * mid-animation. A rotation or a PiP switch re-lays the whole screen at once, and
 * the pane snaps with it rather than sliding afterwards.
 *
 * With [onShareChange], the edge between the video and the pane is a drag handle
 * wider than the divider drawn there. A drag moves a guide line only and the new
 * share is applied once, on release, for the same reason.
 *
 * @param sideBySide landscape or fullscreen: the pane goes beside the video.
 * @param sideShare the share of the width the pane takes while open.
 * @param sideOpen whether the pane is open (only used [sideBySide]).
 * @param onShareChange a finished divider drag, with the new share; null for no handle.
 * @param side the pane.
 * @param below the page under the video in portrait.
 */
@Composable
fun PlayerLayout(
    sideBySide: Boolean,
    isInPip: Boolean,
    sideShare: Float,
    sideOpen: Boolean,
    player: @Composable (Modifier) -> Unit,
    side: @Composable RowScope.() -> Unit,
    below: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    onShareChange: ((Float) -> Unit)? = null,
    minShare: Float = 0.2f,
    maxShare: Float = 0.7f,
) {
    val reduced = LocalReducedMotion.current
    val target = if (sideBySide && sideOpen && !isInPip) sideShare else 0f

    // A new split while the pane is open (a divider drag) applies at once: sliding
    // between two open widths would leave a gap or an overlap until it landed.
    val lastTarget = remember { floatArrayOf(target) }
    val resplit = lastTarget[0] > 0f && target > 0f && lastTarget[0] != target
    SideEffect { lastTarget[0] = target }

    val arrangement = sideBySide to isInPip
    val lastArrangement = remember { arrayOfNulls<Any>(1) }
    val relaid = lastArrangement[0] != null && lastArrangement[0] != arrangement
    SideEffect { lastArrangement[0] = arrangement }

    // How much of the pane shows. Read only in the layer and derived states below,
    // so the animation runs without recomposing this layout or the video.
    val shown = animateFloatAsState(
        targetValue = target,
        animationSpec = when {
            reduced || relaid || resplit -> snap()
            target > 0f -> tween(PureTvMotion.Medium, easing = PureTvMotion.Standard)
            else -> tween(PureTvMotion.Exit, easing = PureTvMotion.Standard)
        },
        label = "playerSidePane",
    )
    val currentTarget by rememberUpdatedState(target)
    val paneComposed by remember { derivedStateOf { shown.value > 0f } }
    val landed by remember { derivedStateOf { shown.value == currentTarget } }
    // The video's share: the new one once an opening lands, and at once on a close.
    val videoShare = remember { floatArrayOf(0f) }
    if (target == 0f || landed) videoShare[0] = target

    BoxWithConstraints(modifier = modifier) {
        val width = maxWidth
        val widthPx = with(LocalDensity.current) { width.toPx() }
        player(
            when {
                isInPip -> Modifier.fillMaxSize()
                sideBySide -> Modifier.fillMaxHeight().width(width * (1f - videoShare[0]))
                else -> Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            },
        )
        if (!isInPip) {
            if (sideBySide) {
                if (paneComposed) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .fillMaxHeight()
                            .width(width * sideShare)
                            .clipToBounds(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val open = if (sideShare > 0f) (shown.value / sideShare).coerceIn(0f, 1f) else 0f
                                    translationX = size.width * (1f - open)
                                },
                            content = side,
                        )
                    }
                }
                if (onShareChange != null && target > 0f && landed) {
                    DividerHandle(
                        share = sideShare,
                        widthPx = widthPx,
                        minShare = minShare,
                        maxShare = maxShare,
                        onShareChange = onShareChange,
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxSize().padding(top = width * 9f / 16f), content = below)
            }
        }
    }
}

/**
 * A touch target well over the 6 dp divider, centred on it. While dragging, a
 * guide line follows the finger (moved in the layout phase, no recomposition) and
 * the split itself changes once, on release.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.DividerHandle(
    share: Float,
    widthPx: Float,
    minShare: Float,
    maxShare: Float,
    onShareChange: (Float) -> Unit,
) {
    val c = PureTvTheme.colors
    val density = LocalDensity.current
    val handleHalfPx = with(density) { (HandleWidth / 2).roundToPx() }
    var dragging by remember { mutableStateOf(false) }
    val dragShare = remember { mutableFloatStateOf(share) }
    val latestShare by rememberUpdatedState(share)

    // The guide line, drawn only while a drag is under way.
    if (dragging) {
        Box(
            modifier = Modifier
                .offset { IntOffset((widthPx * (1f - dragShare.floatValue)).roundToInt() - with(density) { 2.dp.roundToPx() }, 0) }
                .fillMaxHeight()
                .width(4.dp)
                .background(c.primary),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .requiredSize(width = 12.dp, height = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.primary),
            )
        }
    }
    Box(
        modifier = Modifier
            .offset { IntOffset((widthPx * (1f - share)).roundToInt() - handleHalfPx, 0) }
            .fillMaxHeight()
            .width(HandleWidth)
            .pointerInput(widthPx) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragShare.floatValue = latestShare
                        dragging = true
                    },
                    onDragEnd = {
                        dragging = false
                        val next = dragShare.floatValue
                        if (next != latestShare) onShareChange(next)
                    },
                    onDragCancel = { dragging = false },
                ) { change, dragAmount ->
                    change.consume()
                    dragShare.floatValue = splitAfterDrag(dragShare.floatValue, dragAmount, widthPx, minShare, maxShare)
                }
            },
    )
}

/** The pane's share after a horizontal drag of [dragPx] (right is positive, so it shrinks the pane). */
internal fun splitAfterDrag(share: Float, dragPx: Float, widthPx: Float, minShare: Float, maxShare: Float): Float {
    if (widthPx <= 0f) return share.coerceIn(minShare, maxShare)
    return (share - dragPx / widthPx).coerceIn(minShare, maxShare)
}

/** Wide enough to grab without aiming; the divider drawn under it stays 6 dp. */
private val HandleWidth = 32.dp
