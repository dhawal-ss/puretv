package com.puretv.twitch.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.decode.BitmapFactoryDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.MessagePart

/**
 * Twitch first-party emote CDN URL (dark, 2x), built from the emote id. The
 * `default` format serves the animated GIF for animated emotes and the still
 * PNG for the rest, so chat needs no per-emote format lookup.
 */
fun twitchEmoteUrl(id: String): String =
    "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/2.0"

/**
 * Settings, Chat, "Animate emotes". Provided at the root from AppSettings; read by
 * every emote image (chat lines, the picker and suggestions) through [emoteModel].
 */
val LocalAnimateEmotes = staticCompositionLocalOf { true }

/**
 * What to hand AsyncImage for an emote. Animating, that is just the URL (the app's
 * ImageLoader has the animated decoders). With animation off it is a request that
 * decodes a still first frame, under its own memory-cache key so an animated
 * drawable cached earlier in the session is never reused for it.
 */
@Composable
fun emoteModel(url: String): Any {
    val animate = LocalAnimateEmotes.current
    if (animate) return url
    val context = LocalContext.current
    return remember(url, context) {
        ImageRequest.Builder(context)
            .data(url)
            .decoderFactory(BitmapFactoryDecoder.Factory())
            .memoryCacheKey("$url#still")
            .build()
    }
}

/** Every emote image URL a chat line draws, in the same way the line itself resolves them. */
fun chatEmoteUrls(message: ChatMessage, emotes: Map<String, String>): List<String> {
    if (message.isSystem || message.deleted) return emptyList()
    val out = ArrayList<String>(4)
    for (part in message.parsedParts) {
        when (part) {
            is MessagePart.TwitchEmote -> out += twitchEmoteUrl(part.id)
            is MessagePart.ThirdPartyEmote -> out += part.url
            is MessagePart.Text -> if (emotes.isNotEmpty()) {
                for (token in part.content.split(' ')) emotes[token]?.let { out += it }
            }
        }
    }
    return out
}

/**
 * Starts each new emote's download once, outside any chat row.
 *
 * A row's AsyncImage cancels its request when the row leaves composition, and a
 * busy chat scrolls rows away within seconds. Animated 7TV emotes are several
 * hundred KB, so every new row restarted the download from scratch and those
 * emotes could stay blank forever. These requests belong to no row: they finish
 * into the disk cache, and rows then load from disk.
 */
@Composable
fun PrefetchChatEmotes(messages: List<ChatMessage>, emotes: Map<String, String>) {
    val context = LocalContext.current
    val started = remember { HashSet<String>() }
    LaunchedEffect(messages.lastOrNull()?.id, emotes) {
        val loader = SingletonImageLoader.get(context)
        if (started.size > MAX_PREFETCH_MEMORY) started.clear()
        // Newest first: in a capped list only the last few lines are new.
        for (i in messages.lastIndex downTo maxOf(0, messages.size - PREFETCH_WINDOW)) {
            for (url in chatEmoteUrls(messages[i], emotes)) {
                if (started.add(url)) {
                    loader.enqueue(
                        ImageRequest.Builder(context)
                            .data(url)
                            .memoryCachePolicy(CachePolicy.DISABLED)
                            .build(),
                    )
                }
            }
        }
    }
}

private const val PREFETCH_WINDOW = 40
private const val MAX_PREFETCH_MEMORY = 4000
