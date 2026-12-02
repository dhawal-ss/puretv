package com.puretv.twitch.core.api

import com.puretv.twitch.core.model.StreamInfo
import kotlin.test.Test
import kotlin.test.assertEquals

class NullFieldsParseTest {
    // Trimmed from a real GET /streams?game_id=1867279146 (Grand Theft Auto VI) page.
    private val page = """
    {"data":[
      {"id":"1","user_id":"10","user_login":"a","user_name":"A","game_id":"1867279146","game_name":"Grand Theft Auto VI",
       "type":"live","title":"t","viewer_count":5,"started_at":"2026-12-02T00:00:00Z","language":"en",
       "thumbnail_url":"https://x/{width}x{height}.jpg","tag_ids":[],"tags":["English"],"is_mature":false},
      {"id":"2","user_id":"20","user_login":"b","user_name":"B","game_id":"1867279146","game_name":"Grand Theft Auto VI",
       "type":"live","title":null,"viewer_count":3,"started_at":"2026-12-02T00:00:00Z","language":null,
       "thumbnail_url":"https://x/{width}x{height}.jpg","tag_ids":[],"tags":null,"is_mature":false}
    ],"pagination":{"cursor":"c"}}
    """.trimIndent()

    @Test fun aStreamWithNullTagsDoesNotSinkThePage() {
        val streams = TwitchJson.decodeFromString<HelixEnvelope<StreamInfo>>(page).data
        assertEquals(listOf("a", "b"), streams.map { it.userLogin })
        assertEquals(emptyList(), streams[1].tags)
        assertEquals("", streams[1].title, "other nulls fall back to their defaults too")
        assertEquals("en", streams[1].language)
    }
}
