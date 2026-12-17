package com.puretv.twitch.desktop.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.model.VideoType
import com.puretv.twitch.core.repository.ChannelRepository
import com.puretv.twitch.core.repository.VodRepository
import com.puretv.twitch.core.vod.VodFormat
import com.puretv.twitch.desktop.player.formatTimecode
import com.puretv.twitch.desktop.ui.ParsedVideo
import com.puretv.twitch.desktop.ui.TileSource
import com.puretv.twitch.desktop.ui.VodKind
import com.puretv.twitch.desktop.ui.VodTileLogic
import com.puretv.twitch.desktop.ui.components.CoverImage
import com.puretv.twitch.desktop.ui.components.ExpressiveButton
import com.puretv.twitch.desktop.ui.components.ExpressiveButtonSize
import com.puretv.twitch.desktop.ui.components.ExpressiveChipRow
import com.puretv.twitch.desktop.ui.components.ExpressiveIcons
import com.puretv.twitch.desktop.ui.components.expressiveClickable
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import com.puretv.twitch.desktop.ui.theme.fadeInOnEnter
import kotlinx.coroutines.launch
import org.koin.core.Koin

private val PICKER_FILTERS: List<VideoType?> = listOf(null, VideoType.ARCHIVE, VideoType.HIGHLIGHT)

private fun pickerFilterLabel(type: VideoType?): String = when (type) {
    VideoType.ARCHIVE -> tr(Str.VodFilterBroadcasts)
    VideoType.HIGHLIGHT -> tr(Str.VodFilterHighlights)
    else -> tr(Str.FilterAll)
}

/**
 * Pick a past broadcast or highlight to add to multi-stream: type a channel to see its latest
 * videos, or paste a twitch.tv/videos link (or the video number) to add that video at once.
 * The pasted link's own start time (`?t=1h2m3s`) is kept.
 */
@Composable
fun VodPickerPanel(
    koin: Koin,
    onFocusChanged: (Boolean) -> Unit,
    onPick: (TileSource.Vod) -> Unit,
) {
    val c = PureTvTheme.colors
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<VideoType?>(null) }
    var channelLogin by remember { mutableStateOf("") }
    var videos by remember { mutableStateOf<List<VideoInfo>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    // True when the channel was found and its videos are shown.
    suspend fun load(login: String, type: VideoType?): Boolean {
        loading = true
        status = null
        val found = runCatching {
            val channel = koin.get<ChannelRepository>().getChannel(login) ?: error("no such channel")
            channel to koin.get<VodRepository>().videosFor(channel.id, type, 12).videos
        }
        loading = false
        val result = found.getOrNull()
        if (result == null) {
            videos = emptyList()
            status = tr(Str.VodPickerNotFound, "name" to login)
            return false
        }
        channelLogin = result.first.login
        videos = result.second
        status = if (videos.isEmpty()) tr(Str.VodPickerNone, "name" to result.first.displayName) else null
        return true
    }

    fun pickVideo(video: ParsedVideo) {
        // The title and channel are looked up by the tile once it opens.
        onPick(TileSource.Vod(video.videoId, "", "", video.startMs))
        typed = ""
    }

    fun submit() {
        val text = typed.trim()
        if (text.isEmpty()) return
        val video = VodTileLogic.parseVideo(text)
        // A link or a v123 id is a video. A bare number is a channel first: only a long one
        // that is no channel is taken for a video id.
        if (video != null && video.certain) {
            pickVideo(video)
            return
        }
        scope.launch {
            if (!load(text.removePrefix("@").lowercase(), filter) && video != null) pickVideo(video)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(c.surfaceHigh)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (typed.isEmpty()) {
                    Text(
                        tr(Str.VodPickerPlaceholder),
                        color = c.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                BasicTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    singleLine = true,
                    textStyle = TextStyle(color = c.onSurface, fontSize = MaterialTheme.typography.bodyMedium.fontSize),
                    cursorBrush = SolidColor(c.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { onFocusChanged(it.isFocused) },
                )
            }
            ExpressiveButton(text = tr(Str.FindVideos), onClick = ::submit, size = ExpressiveButtonSize.Medium, icon = ExpressiveIcons.Search)
        }
        // This panel sits above the multi-stream video tiles, so nothing here animates its
        // height (the tiles would resize every frame): each state just fades in, in the layer,
        // when it replaces the one before.
        if (channelLogin.isNotEmpty()) {
            ExpressiveChipRow(
                options = PICKER_FILTERS,
                selected = filter,
                label = ::pickerFilterLabel,
                onSelect = {
                    filter = it
                    scope.launch { load(channelLogin, it) }
                },
                modifier = Modifier.fadeInOnEnter(),
            )
        }
        when {
            loading -> Text(tr(Str.Loading), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fadeInOnEnter())
            status != null -> Text(status!!, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fadeInOnEnter())
            videos.isNotEmpty() -> Row(
                modifier = Modifier.fadeInOnEnter().fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                videos.forEach { v ->
                    // The same card feedback as everywhere else (lift, rounder corners, press-in,
                    // hand cursor) in place of a bare ripple. All of it runs in the layer.
                    val interaction = remember { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .width(168.dp)
                            .expressiveClickable(
                                interaction = interaction,
                                onClick = {
                                    onPick(
                                        TileSource.Vod(
                                            videoId = v.id,
                                            title = v.title,
                                            channelLogin = v.userLogin.ifBlank { channelLogin },
                                            kind = VodKind.from(v.type),
                                            thumbnailUrl = v.thumbnailUrl,
                                        ),
                                    )
                                },
                                restRadius = 16.dp,
                                hoverRadius = PureTvTheme.shapes.cardMorph,
                                color = c.surfaceHigh,
                                hoverColor = c.surfaceHighest,
                                lift = 3.dp,
                                pressScale = PureTvMotion.CardPressScale,
                            ),
                    ) {
                        Box(Modifier.fillMaxWidth().height(94.dp)) {
                            CoverImage(imageUrl = VodFormat.thumbnail(v.thumbnailUrl), seed = v.id, contentDescription = v.title, modifier = Modifier.size(168.dp, 94.dp))
                            Text(
                                formatTimecode(v.durationSeconds * 1000),
                                style = PureTvType.dataSmall,
                                color = Color.White,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(6.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.Black.copy(alpha = 0.6f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            v.title.ifBlank { tr(Str.Untitled) },
                            style = MaterialTheme.typography.labelMedium,
                            color = c.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
            }
        }
    }
}
