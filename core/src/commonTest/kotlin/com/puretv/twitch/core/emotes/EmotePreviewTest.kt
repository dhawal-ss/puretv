package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.model.EmoteProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EmotePreviewTest {
    @Test fun aSevenTvEmoteLinksToItsPageAndUsesTheBigFile() {
        val p = emotePreview("KEKW", "https://cdn.7tv.app/emote/01F6MQ33FG000FFJ97ZB8MWV52/2x.webp")
        assertEquals(EmoteProvider.SEVENTV, p.source)
        assertEquals("01F6MQ33FG000FFJ97ZB8MWV52", p.id)
        assertEquals("https://7tv.app/emotes/01F6MQ33FG000FFJ97ZB8MWV52", p.pageUrl)
        assertEquals("https://cdn.7tv.app/emote/01F6MQ33FG000FFJ97ZB8MWV52/3x.webp", p.imageUrl)
    }

    @Test fun aBttvEmoteLinksToItsPage() {
        val p = emotePreview("catJAM", "https://cdn.betterttv.net/emote/5f1b0186cf6d2144653d2970/2x")
        assertEquals(EmoteProvider.BTTV, p.source)
        assertEquals("https://betterttv.com/emotes/5f1b0186cf6d2144653d2970", p.pageUrl)
        assertEquals("https://cdn.betterttv.net/emote/5f1b0186cf6d2144653d2970/3x", p.imageUrl)
    }

    @Test fun anFfzEmoteLinksToItsPageWithProtocolRelativeOrHttps() {
        val p = emotePreview("ZreknarF", "https://cdn.frankerfacez.com/emote/9/2")
        assertEquals(EmoteProvider.FFZ, p.source)
        assertEquals("https://www.frankerfacez.com/emoticon/9", p.pageUrl)
        assertEquals("https://cdn.frankerfacez.com/emote/9/4", p.imageUrl)
        assertEquals("https://www.frankerfacez.com/emoticon/12", emotePreview("x", "https://cdn.frankerfacez.com/emoticon/12/1").pageUrl)
    }

    @Test fun anAlreadyBigPictureIsLeftAlone() {
        val url = "https://cdn.7tv.app/emote/abc/4x.webp"
        assertEquals(url, emotePreview("x", url).imageUrl)
    }

    @Test fun aTwitchEmoteHasNoPageBecauseTwitchOffersNone() {
        val p = twitchEmotePreview("25", "Kappa")
        assertEquals(EmoteProvider.TWITCH, p.source)
        assertNull(p.pageUrl)
        assertEquals("https://static-cdn.jtvnw.net/emoticons/v2/25/default/dark/3.0", p.imageUrl)
    }

    @Test fun aTwitchPictureAddressIsRecognisedToo() {
        val p = emotePreview("Kappa", "https://static-cdn.jtvnw.net/emoticons/v2/25/default/dark/2.0")
        assertEquals(EmoteProvider.TWITCH, p.source)
        assertEquals("25", p.id)
        assertEquals("https://static-cdn.jtvnw.net/emoticons/v2/25/default/dark/3.0", p.imageUrl)
    }

    @Test fun anUnknownHostKeepsTheNameAndPictureButNoPage() {
        val p = emotePreview("odd", "https://example.test/e/1.png")
        assertNull(p.source)
        assertNull(p.pageUrl)
        assertEquals("https://example.test/e/1.png", p.imageUrl)
    }
}
