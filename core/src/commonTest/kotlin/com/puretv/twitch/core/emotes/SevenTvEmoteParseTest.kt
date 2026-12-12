package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.model.ChannelEmote
import com.puretv.twitch.core.model.EmoteProvider
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SevenTvEmoteParseTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun obj(s: String) = json.parseToJsonElement(s).jsonObject

    @Test fun detectsZeroWidthFromActiveFlag() {
        val e = obj("""{"id":"1","name":"ZW","flags":1,"data":{"animated":false}}""").toSevenTvEmote()
        assertEquals(true, e.zeroWidth)
    }

    @Test fun detectsZeroWidthFromDataFlag() {
        val e = obj("""{"id":"1","name":"ZW","flags":0,"data":{"animated":true,"flags":256}}""").toSevenTvEmote()
        assertEquals(true, e.zeroWidth)
        assertEquals(true, e.animated)
    }

    @Test fun normalAnimatedEmoteIsNotZeroWidth() {
        val e = obj("""{"id":"60a","name":"catJAM","flags":0,"data":{"animated":true,"flags":0}}""").toSevenTvEmote()
        assertEquals(false, e.zeroWidth)
        assertEquals(true, e.animated)
        assertEquals("https://cdn.7tv.app/emote/60a/3x.webp", e.url)
    }

    @Test fun stillEmoteUsesWebpAndHasNoSeparateStill() {
        val e = obj("""{"id":"5f","name":"OMEGALUL","flags":0,"data":{"animated":false,"flags":0}}""").toSevenTvEmote()
        // 7TV serves every emote as WebP; a still's WebP is smaller than its PNG.
        assertEquals("https://cdn.7tv.app/emote/5f/3x.webp", e.url)
        assertNull(e.staticUrl)
    }

    @Test fun animatedEmoteOffersItsFirstFrame() {
        val e = obj("""{"id":"60a","name":"catJAM","flags":0,"data":{"animated":true,"flags":0}}""").toSevenTvEmote()
        assertEquals("https://cdn.7tv.app/emote/60a/3x_static.webp", e.staticUrl)
    }

    @Test fun userPayloadSkipsMalformedEntries() {
        val user = json.decodeFromString(
            SevenTvUserDto.serializer(),
            """{"id":"u","emote_set":{"id":"set1","owner":{"id":"o"},"emotes":[
                {"id":"1","name":"catJAM","flags":0,"data":{"animated":true,"flags":256,"host":{"files":[{"name":"1x.webp"}]}}},
                {"id":"2","name":{"oops":true}},
                {"name":"noId"},
                {"id":"3","name":"Still","flags":1,"data":null}
            ]}}""",
        )
        val emotes = sevenTvEmotes(user.emoteSet)
        assertEquals(listOf("catJAM", "Still"), emotes.map { it.name })
        assertEquals(listOf(true, true), emotes.map { it.zeroWidth })
        assertEquals("set1", user.emoteSet?.id)
    }

    @Test fun emptySetsDecodeToNoEmotes() {
        assertEquals(emptyList(), sevenTvEmotes(json.decodeFromString(SevenTvEmoteSetDto.serializer(), """{"id":"s","emotes":null}""")))
        assertEquals(emptyList(), sevenTvEmotes(json.decodeFromString(SevenTvUserDto.serializer(), """{"emote_set":null}""").emoteSet))
    }

    @Test fun listsCachedBeforeStillUrlsStillDecode() {
        val old = """[{"id":"9","name":"peepoHey","url":"https://cdn.7tv.app/emote/9/3x.png","provider":"SEVENTV","animated":false,"zeroWidth":true}]"""
        val decoded = json.decodeFromString(ListSerializer(ChannelEmote.serializer()), old)
        assertEquals(ChannelEmote("9", "peepoHey", "https://cdn.7tv.app/emote/9/3x.png", EmoteProvider.SEVENTV, animated = false, zeroWidth = true), decoded.single())
        assertNull(decoded.single().staticUrl)
    }
}
