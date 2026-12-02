package com.puretv.twitch.tv.ui.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.em
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ImageRequest
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart

/**
 * A chat line's body with emotes drawn inline as images, for the TV chat rail.
 * Ported from the phone app's `ChatPanel` builder (app-tv shares no UI code with
 * app-android, only `core`). Twitch's own emotes come tagged in
 * [ChatMessage.parsedParts]; third-party (7TV/BTTV/FFZ) ones are matched word by
 * word against [emotes]. Emotes are 1.6 em so they grow with the chat text size
 * and stay readable from the sofa.
 */
internal fun buildTvChatBody(
    message: ChatMessage,
    emotes: Map<String, String>,
): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val inline = HashMap<String, InlineTextContent>()
    val text = buildAnnotatedString {
        message.parsedParts.forEach { part ->
            when (part) {
                is MessagePart.Text -> appendChatWords(part.content, emotes, inline)
                is MessagePart.TwitchEmote -> appendChatEmote("tw_${part.id}", part.name, twitchEmoteUrl(part.id), inline)
                is MessagePart.ThirdPartyEmote -> appendChatEmote("tp_${part.name}", part.name, part.url, inline)
            }
        }
    }
    return text to inline
}

private fun AnnotatedString.Builder.appendChatWords(
    content: String,
    emotes: Map<String, String>,
    inline: HashMap<String, InlineTextContent>,
) {
    val tokens = content.split(" ")
    tokens.forEachIndexed { i, token ->
        val url = if (token.isNotBlank()) emotes[token] else null
        if (url != null) appendChatEmote("tp_$token", token, url, inline) else append(token)
        if (i < tokens.lastIndex) append(" ")
    }
}

private fun AnnotatedString.Builder.appendChatEmote(
    id: String,
    name: String,
    url: String,
    inline: HashMap<String, InlineTextContent>,
) {
    appendInlineContent(id, name)
    if (!inline.containsKey(id)) {
        inline[id] = InlineTextContent(
            Placeholder(width = 1.6.em, height = 1.6.em, placeholderVerticalAlign = PlaceholderVerticalAlign.Center),
        ) {
            AsyncImage(
                model = emoteModel(url),
                contentDescription = name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
    }
}

/** Twitch first-party emote CDN URL (dark, 2x); `default` serves the GIF for animated emotes. */
private fun twitchEmoteUrl(id: String): String =
    "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/2.0"

/** Settings, "Animate emotes". Provided at the root from AppSettings. */
val LocalAnimateEmotes = staticCompositionLocalOf { true }

/**
 * The URL itself when animating (the app's ImageLoader has the animated decoders),
 * otherwise a request that decodes a still first frame under its own memory-cache
 * key, so an animated drawable cached earlier is never reused for it.
 */
@Composable
private fun emoteModel(url: String): Any {
    if (LocalAnimateEmotes.current) return url
    val context = LocalContext.current
    return remember(url, context) {
        ImageRequest.Builder(context)
            .data(url)
            .decoderFactory(BitmapFactoryDecoder.Factory())
            .memoryCacheKey("$url#still")
            .build()
    }
}

/**
 * Starts each new emote's download once, outside any chat row. A row cancels its
 * image request when it scrolls out, and a busy chat moves faster than a large
 * animated emote downloads, so without this those emotes could stay blank.
 */
@Composable
internal fun PrefetchTvChatEmotes(messages: List<ChatMessage>, emotes: Map<String, String>) {
    val context = LocalContext.current
    val started = remember { HashSet<String>() }
    LaunchedEffect(messages.lastOrNull()?.id, emotes) {
        val loader = SingletonImageLoader.get(context)
        if (started.size > 4000) started.clear()
        for (i in messages.lastIndex downTo maxOf(0, messages.size - 40)) {
            val message = messages[i]
            if (message.isSystem || message.deleted) continue
            for (part in message.parsedParts) {
                val urls = when (part) {
                    is MessagePart.TwitchEmote -> listOf(twitchEmoteUrl(part.id))
                    is MessagePart.ThirdPartyEmote -> listOf(part.url)
                    is MessagePart.Text -> part.content.split(' ').mapNotNull { emotes[it] }
                }
                for (url in urls) {
                    if (started.add(url)) {
                        loader.enqueue(ImageRequest.Builder(context).data(url).memoryCachePolicy(CachePolicy.DISABLED).build())
                    }
                }
            }
        }
    }
}
