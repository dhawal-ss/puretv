package com.puretv.twitch.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.puretv.twitch.core.i18n.LocaleFormat
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr

/**
 * TV counterpart of the phone app's `LiveBadge`. Thin wrapper over [TvLivePill]
 * so the app carries exactly one LIVE badge implementation: this one folds the
 * viewer count into the pill's `trailing` slot ("LIVE · 12.3K"), which already
 * renders in [com.puretv.twitch.tv.ui.theme.PureTvTvType.badge]'s mono face.
 */
@Composable
fun TvLiveBadge(viewerCount: Long, modifier: Modifier = Modifier) {
    TvLivePill(modifier = modifier, trailing = formatTvViewerCount(viewerCount), pulse = false)
}

// Always one decimal ("1.0K"), as before; the decimal mark and K/M suffix follow
// the UI language ("1,0 mil", "1,2 Mio.").
internal fun formatTvViewerCount(count: Long): String = when {
    count >= 1_000_000 -> tr(Str.CompactMillions, "n" to LocaleFormat.decimal(count / 1_000_000.0, 1))
    count >= 1_000 -> tr(Str.CompactThousands, "n" to LocaleFormat.decimal(count / 1_000.0, 1))
    else -> count.toString()
}
