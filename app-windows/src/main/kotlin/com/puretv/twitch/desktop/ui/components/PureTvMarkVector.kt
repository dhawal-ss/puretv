package com.puretv.twitch.desktop.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.brand.PureTvMark

/**
 * The PureTV mark as a vector, for [androidx.compose.material3.Icon] to tint.
 * [withTv] false drops the "tv" for marks too small for it to read (about 40dp and under).
 */
fun pureTvMark(withTv: Boolean = true): ImageVector = if (withTv) fullMark else pOnlyMark

private val fullMark by lazy { build(withTv = true) }
private val pOnlyMark by lazy { build(withTv = false) }

private fun build(withTv: Boolean): ImageVector {
    val (left, top, right, bottom) = (if (withTv) PureTvMark.FULL_BOUNDS else PureTvMark.P_BOUNDS).toList()
    val width = right - left
    val height = bottom - top
    return ImageVector.Builder(
        name = if (withTv) "PureTvMark" else "PureTvMarkP",
        defaultWidth = (24f * width / height).dp,
        defaultHeight = 24.dp,
        viewportWidth = width,
        viewportHeight = height,
    ).apply {
        addGroup(translationX = -left, translationY = -top)
        addPath(addPathNodes(PureTvMark.P_BODY), pathFillType = PathFillType.EvenOdd, fill = SolidColor(Color.White))
        if (withTv) {
            addPath(
                addPathNodes(PureTvMark.TV),
                stroke = SolidColor(Color.White),
                strokeLineWidth = PureTvMark.TV_STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        clearGroup()
    }.build()
}
