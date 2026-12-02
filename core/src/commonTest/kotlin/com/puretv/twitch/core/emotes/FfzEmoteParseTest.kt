package com.puretv.twitch.core.emotes

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class FfzEmoteParseTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun obj(s: String) = json.parseToJsonElement(s).jsonObject

    @Test fun staticEmoteUsesTheLargestStill() {
        val e = obj(
            """{"id":1,"name":"Still","urls":{"1":"//cdn.frankerfacez.com/emote/1/1","4":"//cdn.frankerfacez.com/emote/1/4"},"animated":null}""",
        ).toFfzEmote()
        assertEquals("https://cdn.frankerfacez.com/emote/1/4", e.url)
        assertEquals(false, e.animated)
    }

    @Test fun animatedEmoteUsesItsMovingVersion() {
        val e = obj(
            """{"id":2,"name":"Moving","urls":{"1":"https://cdn.frankerfacez.com/emote/2/1","4":"https://cdn.frankerfacez.com/emote/2/4"},""" +
                """"animated":{"1":"https://cdn.frankerfacez.com/emote/2/animated/1","2":"https://cdn.frankerfacez.com/emote/2/animated/2"}}""",
        ).toFfzEmote()
        assertEquals("https://cdn.frankerfacez.com/emote/2/animated/2", e.url)
        assertEquals(true, e.animated)
    }
}
