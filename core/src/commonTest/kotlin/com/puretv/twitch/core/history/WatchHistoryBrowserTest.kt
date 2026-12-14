package com.puretv.twitch.core.history

import com.puretv.twitch.core.link.OpenTarget
import com.puretv.twitch.core.link.OpenTargetResolver
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.storage.TextStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class WatchHistoryBrowserTest {
    private class MapStore : TextStore {
        val files = mutableMapOf<String, String>()
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
    }

    @Test fun groupsOpensRemovesAndClears() = runTest {
        val history = WatchHistory(MapStore(), { 1_000L })
        history.recordLive(StreamInfo(id = "s1", userId = "1", userLogin = "forsen", userName = "Forsen"), 0)
        val resolver = OpenTargetResolver(liveStream = { StreamInfo(id = "s1", userId = "1", userLogin = it, userName = it) }, videoById = { null })
        val browser = WatchHistoryBrowser(history, resolver, backgroundScope, startOfToday = { 0L })
        runCurrent()
        val state = browser.state.value
        assertFalse(state.loading)
        assertEquals(HistoryGroup.TODAY, state.groups.single().first)

        val entry = state.groups.single().second.single()
        browser.openEntry(entry)
        assertEquals(OpenTarget.Stream("forsen"), browser.open.first())
        assertNull(browser.state.value.openingKey)

        browser.remove(entry); runCurrent()
        assertEquals(true, browser.state.value.isEmpty)
        history.recordLive(StreamInfo(id = "s2", userId = "1", userLogin = "x", userName = "x"), 0)
        browser.clearAll(); runCurrent()
        assertEquals(true, browser.state.value.isEmpty)
    }
}
