package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.model.EmoteProvider

/**
 * What the larger look at a tapped chat emote shows: its name, where it comes from,
 * a bigger picture, and (for 7TV, BTTV and FFZ) the emote's own page, where a viewer
 * can add it to their channel.
 *
 * Twitch's own emotes have no [pageUrl]: Twitch offers no public page or lookup for
 * an emote id, and the owner of an arbitrary emote is not available from the official
 * API, so the sheet says what it knows (name, that it is a Twitch emote) and no more.
 */
data class EmotePreview(
    val name: String,
    /** Null when the picture comes from a host PureTV does not recognise. */
    val source: EmoteProvider?,
    /** The picture to draw large: the one chat used, at the host's bigger size where there is one. */
    val imageUrl: String,
    val id: String?,
    val pageUrl: String?,
)

private val SEVENTV_ID = Regex("""cdn\.7tv\.app/emote/([^/?#]+)""")
private val BTTV_ID = Regex("""cdn\.betterttv\.net/emote/([^/?#]+)""")
private val FFZ_ID = Regex("""cdn\.frankerfacez\.com/emot(?:e|icon)/(\d+)""")
private val TWITCH_ID = Regex("""jtvnw\.net/emoticons/v2/([^/?#]+)""")
private val SIZE_SEGMENT = Regex("""/([12])x(\.\w+)?$""")
private val FFZ_SIZE = Regex("""/[12]$""")

/** Which provider's CDN [url] points at, or null for a host PureTV does not know. */
fun emoteProviderOf(url: String): EmoteProvider? = when {
    "cdn.7tv.app/" in url -> EmoteProvider.SEVENTV
    "cdn.betterttv.net/" in url -> EmoteProvider.BTTV
    "cdn.frankerfacez.com/" in url -> EmoteProvider.FFZ
    "jtvnw.net/emoticons/" in url -> EmoteProvider.TWITCH
    else -> null
}

/**
 * The preview for an emote chat drew from [url]. Chat's word matching keeps only a
 * name and a picture, so the provider and id are read from the picture's address; an
 * unknown host still gets a name and a picture, just no page.
 */
fun emotePreview(name: String, url: String): EmotePreview {
    val source = emoteProviderOf(url)
    val id = when (source) {
        EmoteProvider.SEVENTV -> SEVENTV_ID.find(url)?.groupValues?.get(1)
        EmoteProvider.BTTV -> BTTV_ID.find(url)?.groupValues?.get(1)
        EmoteProvider.FFZ -> FFZ_ID.find(url)?.groupValues?.get(1)
        EmoteProvider.TWITCH -> TWITCH_ID.find(url)?.groupValues?.get(1)
        null -> null
    }
    val page = id?.let {
        when (source) {
            EmoteProvider.SEVENTV -> "https://7tv.app/emotes/$it"
            EmoteProvider.BTTV -> "https://betterttv.com/emotes/$it"
            EmoteProvider.FFZ -> "https://www.frankerfacez.com/emoticon/$it"
            else -> null
        }
    }
    val big = when (source) {
        EmoteProvider.SEVENTV, EmoteProvider.BTTV -> url.replace(SIZE_SEGMENT) { "/3x" + it.groupValues[2] }
        EmoteProvider.FFZ -> url.replace(FFZ_SIZE, "/4")
        EmoteProvider.TWITCH -> url.replace("/1.0", "/3.0").replace("/2.0", "/3.0")
        null -> url
    }
    return EmotePreview(name, source, big, id, page)
}

/** The preview for one of Twitch's own emotes, by the id chat messages carry. */
fun twitchEmotePreview(id: String, name: String): EmotePreview = EmotePreview(
    name = name,
    source = EmoteProvider.TWITCH,
    imageUrl = "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/3.0",
    id = id,
    pageUrl = null,
)
