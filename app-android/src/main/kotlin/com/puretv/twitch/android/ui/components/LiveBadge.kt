package com.puretv.twitch.android.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.i18n.LocaleFormat
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.trn

/**
 * The LIVE badge + abbreviated viewer count, used on stream cards and the
 * player overlay (Section 10.3). Built on [LivePill] so there is exactly one
 * LIVE pill implementation in the app; the viewer count rides alongside it in
 * monospace so it never jitters the layout as viewers tick up and down.
 */
@Composable
fun LiveBadge(viewerCount: Long, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        LivePill(pulse = false)
        Spacer(Modifier.width(6.dp))
        Text(
            text = trn(Str.ViewerCount, viewerCount, "count" to formatViewerCount(viewerCount)),
            style = PureTvType.data,
            color = c.onSurfaceVariant,
        )
    }
}

/**
 * Abbreviates a viewer count: 950 -> "950", 1000 -> "1K", 12_345 -> "12.3K",
 * 1_200_000 -> "1.2M" in English, with the decimal mark and suffix of the UI
 * language elsewhere ("12,3 mil", "1,2 Mio."). No trailing ".0".
 */
internal fun formatViewerCount(count: Long): String = LocaleFormat.compact(count)
