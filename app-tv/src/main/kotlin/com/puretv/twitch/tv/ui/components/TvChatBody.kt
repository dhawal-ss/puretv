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
import android.graphics.Canvas
import android.os.Build
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.transitionFactory
import coil3.size.Size
import coil3.transition.Transition
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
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
                is MessagePart.ThirdPartyEmote -> {
                    EmoteStills.record(part.url, part.staticUrl)
                    appendChatEmote("tp_${part.name}", part.name, part.url, inline)
                }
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
 * What to hand AsyncImage for an emote. Emotes appear at once rather than fading
 * in: a busy chat adds lines faster than the app-wide crossfade finishes, which
 * made every new line shimmer. They load at their own size, so a request starts
 * without waiting for the row's layout and rows showing the same still emote
 * share one memory-cache entry. With animation off, a still first frame under its
 * own memory-cache key, so an animated drawable cached earlier is never reused.
 */
@Composable
private fun emoteModel(url: String, staticUrl: String? = EmoteStills.of(url)): Any {
    val animate = LocalAnimateEmotes.current
    val context = LocalContext.current
    return remember(url, staticUrl, animate, context) {
        val source = emoteImageUrl(url, staticUrl, animate)
        ImageRequest.Builder(context)
            .data(source)
            .size(Size.ORIGINAL)
            .transitionFactory(Transition.Factory.NONE)
            .apply {
                if (!animate) {
                    decoderFactory(BitmapFactoryDecoder.Factory())
                    memoryCacheKey("$source#still")
                }
            }
            .build()
    }
}

/** Every emote image URL a chat line draws, resolved the way the line resolves them. */
internal fun tvChatEmoteUrls(message: ChatMessage, emotes: Map<String, String>): List<String> {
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
 * busy chat scrolls rows away within seconds. Animated 7TV emotes reach a couple
 * of MB, so every new row restarted the download from scratch and those emotes
 * could stay blank forever. These requests belong to no row: they finish into
 * the disk cache, and rows then load from disk. They stop there, without
 * decoding (a decoded copy here was thrown away and decoded again by the row), a
 * few at a time and newest first, so the lines on screen are served before
 * older ones and video segments keep some bandwidth (Fire TV Wi-Fi is often the bottleneck).
 */
@Composable
internal fun PrefetchTvChatEmotes(messages: List<ChatMessage>, emotes: Map<String, String>) {
    val context = LocalContext.current
    val animate = LocalAnimateEmotes.current
    val order = remember { PrefetchOrder() }
    val wake = remember { Channel<Unit>(Channel.CONFLATED) }
    LaunchedEffect(Unit) {
        val loader = SingletonImageLoader.get(context)
        repeat(PREFETCH_PARALLEL) {
            launch {
                while (true) {
                    val url = order.next()
                    if (url == null) {
                        wake.receive()
                        continue
                    }
                    // Another worker may as well start on the next one.
                    if (order.hasPending) wake.trySend(Unit)
                    downloadEmote(loader, context, url)
                }
            }
        }
    }
    LaunchedEffect(messages.lastOrNull()?.id, emotes, animate) {
        // Oldest of the window first, so the newest lines end up at the front.
        for (i in maxOf(0, messages.size - PREFETCH_WINDOW)..messages.lastIndex) {
            for (url in tvChatEmoteUrls(messages[i], emotes)) order.offer(emoteImageUrl(url, EmoteStills.of(url), animate))
        }
        if (order.hasPending) wake.trySend(Unit)
    }
}

private suspend fun downloadEmote(loader: ImageLoader, context: PlatformContext, url: String) {
    val download = EmoteDownloads.start(url) ?: return
    try {
        loader.execute(
            ImageRequest.Builder(context)
                .data(url)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .decoderFactory(DownloadOnly)
                .build(),
        )
    } finally {
        EmoteDownloads.finish(url, download)
    }
}

/**
 * Which emote to fetch next: each URL once, newest first, with at most [maxPending]
 * waiting. The oldest waiting ones are dropped past that (and may be offered again
 * later), since by then their lines have long scrolled away. Main thread only.
 */
internal class PrefetchOrder(private val maxPending: Int = 120, private val maxRemembered: Int = 4_000) {
    private val seen = HashSet<String>()
    private val pending = ArrayDeque<String>()

    val hasPending: Boolean get() = pending.isNotEmpty()

    fun offer(url: String) {
        if (seen.size >= maxRemembered) {
            seen.clear()
            seen.addAll(pending)
        }
        if (!seen.add(url)) return
        pending.addLast(url)
        if (pending.size > maxPending) seen.remove(pending.removeFirst())
    }

    fun next(): String? = pending.removeLastOrNull()
}

/**
 * The prefetcher's downloads under way. A row asking for one of these URLs waits
 * for it (see [AwaitTvEmotePrefetch]) and then reads the disk cache, instead of
 * downloading the same file a second time alongside it.
 */
internal object EmoteDownloads {
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /** Marks [url] as downloading; null when it already is. */
    fun start(url: String): CompletableDeferred<Unit>? {
        val download = CompletableDeferred<Unit>()
        return if (inFlight.putIfAbsent(url, download) == null) download else null
    }

    fun finish(url: String, download: CompletableDeferred<Unit>) {
        inFlight.remove(url, download)
        download.complete(Unit)
    }

    suspend fun awaitDownload(url: String) {
        inFlight[url]?.await()
    }
}

/** Holds an image request back while the emote prefetcher is downloading the same URL. */
class AwaitTvEmotePrefetch : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val url = request.data as? String
        if (url != null && request.decoderFactory !== DownloadOnly) EmoteDownloads.awaitDownload(url)
        return chain.proceed()
    }
}

/**
 * Ends a request once its bytes are on disk. Coil's network fetcher has written
 * the disk cache before any decoder runs, so the empty image this hands back
 * costs nothing, and the memory cache is off for these requests so no row ever
 * gets it.
 */
private val DownloadOnly = Decoder.Factory { _, _, _ -> Decoder { DecodeResult(EmptyImage, isSampled = false) } }

private object EmptyImage : Image {
    override val size: Long get() = 0L
    override val width: Int get() = 1
    override val height: Int get() = 1
    override val shareable: Boolean get() = true
    override fun draw(canvas: Canvas) = Unit
}

/**
 * Stills of animated emotes, by the animated emote's URL (core's `staticUrl`). Rows
 * match emotes by name against a name-to-URL map, so the still is looked up here;
 * the stream screens record every third-party emote set they load.
 */
object EmoteStills {
    private val stills = ConcurrentHashMap<String, String>()

    fun record(url: String, staticUrl: String?) {
        if (staticUrl != null && staticUrl != url) stills[url] = staticUrl
    }

    fun of(url: String): String? = stills[url]
}

/** 7TV's animated emotes, served as animated WebP: `https://cdn.7tv.app/emote/<id>/<n>x.webp`. */
private val SevenTvWebp = Regex("""(https://cdn\.7tv\.app/emote/[^/]+)/(\d)x\.webp""")

/**
 * The URL to load for an emote. An emote with no [staticUrl] is a still (or not
 * known to move) and loads as it is. With animation off an animated one loads its
 * still, a fraction of the download. Animated WebP only plays through ImageDecoder
 * (Android 9+), so older Android gets 7TV's GIF of the same emote, which Coil's GIF
 * decoder plays, and any other animated emote its still rather than nothing.
 */
internal fun emoteImageUrl(url: String, staticUrl: String?, animate: Boolean, animatedWebp: Boolean = ANIMATED_WEBP): String {
    if (staticUrl == null) return url
    if (!animate) return staticUrl
    if (animatedWebp) return url
    val sevenTv = SevenTvWebp.matchEntire(url) ?: return if (url.endsWith(".webp")) staticUrl else url
    val (base, scale) = sevenTv.destructured
    return "$base/${scale}x.gif"
}

private val ANIMATED_WEBP = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

private const val PREFETCH_WINDOW = 40
private const val PREFETCH_PARALLEL = 6
