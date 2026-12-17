package com.puretv.twitch.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.puretv.twitch.android.ui.components.ExpressiveButton
import com.puretv.twitch.android.ui.components.ExpressiveButtonStyle
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.link.OpenTarget
import com.puretv.twitch.core.link.OpenTargetResolver
import com.puretv.twitch.core.link.TwitchLinkParser
import com.puretv.twitch.core.repository.ClipRepository
import com.puretv.twitch.core.repository.StreamRepository
import com.puretv.twitch.core.repository.VodRepository
import org.koin.compose.koinInject

/**
 * A twitch.tv or puretv:// link opened from another app. It shows a spinner while
 * the link is looked up (is the channel live, whose video is it), then hands the
 * answer to [onOpen], which replaces this screen with the real one. Only a link
 * that can't be opened stays here, to say why.
 */
@Composable
fun LinkScreen(url: String, onOpen: (OpenTarget) -> Unit, onBack: () -> Unit) {
    val c = PureTvTheme.colors
    val streams = koinInject<StreamRepository>()
    val vods = koinInject<VodRepository>()
    val clips = koinInject<ClipRepository>()
    var problem by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(url) {
        val link = TwitchLinkParser.parse(url)
        val target = if (link == null) {
            OpenTarget.Unavailable(tr(Str.LinkCantOpen))
        } else {
            OpenTargetResolver.from(streams, vods, clips).resolve(link)
        }
        if (target is OpenTarget.Unavailable) problem = target.message else onOpen(target)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.surfaceLowest)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        val message = problem
        if (message == null) {
            CircularProgressIndicator(color = c.primary)
        } else {
            Text(message, style = MaterialTheme.typography.bodyLarge, color = c.onSurface, textAlign = TextAlign.Center)
            ExpressiveButton(text = tr(Str.GoBack), onClick = onBack, style = ExpressiveButtonStyle.Tonal)
        }
    }
}
