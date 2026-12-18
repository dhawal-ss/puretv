package com.puretv.twitch.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr

/**
 * "Drops" over a live card: the stream has Drops switched on. Only a marker, since
 * Twitch credits Drops from its own player and not from here.
 */
@Composable
fun DropsPill(modifier: Modifier = Modifier, height: Dp = 20.dp) {
    val c = PureTvTheme.colors
    Box(
        modifier
            .height(height)
            .clip(CircleShape)
            .background(c.tertiaryContainer)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(tr(Str.DropsBadge), style = PureTvType.badge, color = c.onTertiaryContainer, maxLines = 1)
    }
}
