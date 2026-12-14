package com.puretv.twitch.desktop.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.puretv.twitch.desktop.ui.theme.PureTvTheme

/**
 * A short label that appears when the pointer rests on a player button, naming what it
 * does and its key ("Theater mode (T)", see PlayerShortcuts.tooltip), so the shortcuts
 * are found without opening the list.
 *
 * Below the pointer: the player's buttons sit along the bottom of the window or of the
 * see-through window over the video, where a label above them would fall on the native
 * video surface, which paints over anything the main window draws there.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlayerTooltip(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = PureTvTheme.colors
    TooltipArea(
        tooltip = {
            Box(
                Modifier
                    .clip(PureTvTheme.shapes.mdShape)
                    .background(c.surfaceHighest)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(text, style = MaterialTheme.typography.labelMedium, color = c.onSurface, maxLines = 1)
            }
        },
        modifier = modifier,
        delayMillis = TOOLTIP_DELAY_MS,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 18.dp)),
        content = content,
    )
}

private const val TOOLTIP_DELAY_MS = 500
