package com.puretv.twitch.android.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.puretv.twitch.android.ui.theme.PureTvTheme

/**
 * SECTION 10: loading skeletons. A traveling-highlight shimmer plus card-shaped
 * placeholders, so a list that is still fetching shows its eventual SHAPE rather
 * than a spinner over a void. The sweep runs from `surfaceLow` to
 * `surfaceHighest`, the same ends of the elevation ladder the real cards sit on,
 * and the placeholders share their corner shapes, so the loading state dissolves
 * cleanly into the loaded one.
 */

/**
 * Paints an animated diagonal highlight sweep across the element. Apply to any
 * placeholder box; pair with .clip(shape) before it so the sweep is contained.
 */
@Composable
fun Modifier.shimmer(): Modifier {
    val c = PureTvTheme.colors
    val transition = rememberInfiniteTransition(label = "shimmer")
    // Read only while drawing: in composition it recomposed every skeleton block on
    // every frame of the sweep, where this only redraws it.
    val translate = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1000f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer-translate",
    )
    val colors = listOf(c.surfaceLow, c.surfaceHighest, c.surfaceLow)
    return this.drawBehind {
        val t = translate.value
        drawRect(Brush.linearGradient(colors = colors, start = Offset(t - 300f, t - 300f), end = Offset(t, t)))
    }
}

/** A single shimmering block of the given shape. */
@Composable
private fun ShimmerBlock(modifier: Modifier, corner: Int = 6) {
    Spacer(modifier.clip(RoundedCornerShape(corner.dp)).shimmer())
}

/**
 * Placeholder matching [StreamCard]: the same surfaceLow card housing a
 * shimmering `thumbShape` thumbnail over three stacked text lines of
 * decreasing width.
 */
@Composable
fun StreamCardSkeleton(modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    Column(
        modifier = modifier
            .clip(shapes.cardShape)
            .background(c.surfaceLow)
            .padding(10.dp),
    ) {
        ShimmerBlock(Modifier.fillMaxWidth().aspectRatio(16f / 9f), corner = shapes.thumb.value.toInt())
        Column(modifier = Modifier.padding(top = 10.dp)) {
            ShimmerBlock(Modifier.fillMaxWidth(0.7f).height(13.dp))
            Spacer(Modifier.height(6.dp))
            ShimmerBlock(Modifier.fillMaxWidth(0.45f).height(11.dp))
            Spacer(Modifier.height(6.dp))
            ShimmerBlock(Modifier.fillMaxWidth(0.9f).height(11.dp))
        }
    }
}

/** Placeholder matching [GameTile]: a `card`-shaped 3:4 box-art block plus a label line. */
@Composable
fun GameTileSkeleton(modifier: Modifier = Modifier) {
    val shapes = PureTvTheme.shapes
    Column(modifier = modifier.width(120.dp)) {
        ShimmerBlock(Modifier.width(120.dp).aspectRatio(3f / 4f), corner = shapes.card.value.toInt())
        Spacer(Modifier.height(8.dp))
        ShimmerBlock(Modifier.fillMaxWidth(0.8f).height(13.dp))
    }
}
