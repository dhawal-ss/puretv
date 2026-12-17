package com.puretv.twitch.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.link.OpenTarget
import com.puretv.twitch.core.link.OpenTargetResolver
import com.puretv.twitch.core.link.TwitchLinkParser
import com.puretv.twitch.core.repository.ClipRepository
import com.puretv.twitch.core.repository.StreamRepository
import com.puretv.twitch.core.repository.VodRepository
import com.puretv.twitch.tv.ui.components.TvButtonStyle
import com.puretv.twitch.tv.ui.components.TvExpressiveButton
import com.puretv.twitch.tv.ui.theme.PureTvTvTheme
import org.koin.compose.koinInject

/**
 * A twitch.tv or puretv:// link opened from another app. Says "Opening link" while
 * it is looked up (is the channel live, whose video is it), then hands the answer
 * to [onOpen], which replaces this screen. Only a link that can't be opened stays,
 * to say why, with the Back button focused.
 */
@Composable
fun TvLinkScreen(url: String, onOpen: (OpenTarget) -> Unit, onBack: () -> Unit) {
    val c = PureTvTvTheme.colors
    val streams = koinInject<StreamRepository>()
    val vods = koinInject<VodRepository>()
    val clips = koinInject<ClipRepository>()
    var problem by remember { mutableStateOf<String?>(null) }
    val backFocus = remember { FocusRequester() }

    LaunchedEffect(url) {
        val link = TwitchLinkParser.parse(url)
        val target = if (link == null) {
            OpenTarget.Unavailable(tr(Str.LinkCantOpen))
        } else {
            OpenTargetResolver.from(streams, vods, clips).resolve(link)
        }
        if (target is OpenTarget.Unavailable) problem = target.message else onOpen(target)
    }
    LaunchedEffect(problem) {
        if (problem != null) runCatching { backFocus.requestFocus() }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(c.surface).padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        val message = problem
        Text(
            text = message ?: tr(Str.OpeningLink),
            style = MaterialTheme.typography.titleMedium,
            color = c.onSurface,
            textAlign = TextAlign.Center,
        )
        if (message != null) {
            TvExpressiveButton(
                text = tr(Str.GoBack),
                onClick = onBack,
                style = TvButtonStyle.Filled,
                modifier = Modifier.focusRequester(backFocus),
            )
        }
    }
}
