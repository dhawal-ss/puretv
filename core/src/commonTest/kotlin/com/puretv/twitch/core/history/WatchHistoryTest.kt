package com.puretv.twitch.core.history

import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.storage.TextStore
import com.puretv.twitch.core.vod.WatchProgress
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WatchHistoryTest {
    private class MapStore : TextStore {
        val files = mutableMapOf<String, String>()
        override suspend fun read(name: String) = files[name]
        override suspend fun write(name: String, text: String) { files[name] = text }
    }

    private var now = 1_700_000_000_000L
    private fun stream(id: String = "s1", login: String = "Forsen") = StreamInfo(
        id = id, userId = "22", userLogin = login, userName = login, gameName = "Chess",
        title = "title $id", startedAt = "2023-11-14T22:13:20Z", // 1_700_000_000_000 ms
    )

    @Test fun liveSessionsRecordTheOffsetIntoTheBroadcast() = runTest {
        val h = WatchHistory(MapStore(), { now })
        now += 3_600_000 // an hour in
        h.recordLive(stream(), behindLiveMs = 8_000)
        val e = h.entries.value.single()
        assertEquals(WatchKind.LIVE, e.kind)
        assertEquals("forsen", e.login)
        assertEquals("s1", e.streamId)
        assertEquals("22", e.userId)
        assertEquals("Chess", e.game)
        assertEquals(1_700_000_000_000L, e.startedAt)
        assertEquals(3_600L - 8, e.offsetSeconds)
    }

    @Test fun theSameBroadcastUpdatesItsEntryAndMovesToTheTop() = runTest {
        val h = WatchHistory(MapStore(), { now })
        h.recordLive(stream("s1"), 0)
        now += 1000
        h.recordLive(stream("s2", "xqc"), 0)
        now += 1000
        h.recordLive(stream("s1"), 0)
        assertEquals(listOf("live:s1", "live:s2"), h.entries.value.map { it.key })
    }

    @Test fun videosAreKeptByVodId() = runTest {
        val h = WatchHistory(MapStore(), { now })
        h.recordVideo(WatchProgress("v1", 10_000, 100_000, now, "t", "forsen"))
        h.recordVideo(WatchProgress("v1", 20_000, 100_000, now, "t", "forsen"))
        val e = h.entries.value.single()
        assertEquals("video:v1", e.key)
        assertEquals(20_000, e.video?.positionMs)
    }

    @Test fun cappedRemovableClearableAndPersisted() = runTest {
        val store = MapStore()
        val h = WatchHistory(store, { now }, cap = 3)
        for (i in 1..5) { now += 1; h.recordLive(stream("s$i"), 0) }
        assertEquals(listOf("live:s5", "live:s4", "live:s3"), h.entries.value.map { it.key })
        h.remove("live:s4")
        assertEquals(listOf("live:s5", "live:s3"), h.entries.value.map { it.key })

        val reopened = WatchHistory(store, { now }, cap = 3)
        reopened.load()
        assertEquals(listOf("live:s5", "live:s3"), reopened.entries.value.map { it.key })
        reopened.clear()
        assertTrue(WatchHistory(store, { now }).apply { load() }.entries.value.isEmpty())
    }

    @Test fun aCorruptFileStartsEmpty() = runTest {
        val store = MapStore().apply { files[WatchHistory.FILE] = "{nope" }
        val h = WatchHistory(store, { now })
        h.load()
        assertTrue(h.entries.value.isEmpty())
        h.recordLive(stream(), 0)
        assertEquals(1, h.entries.value.size)
    }

    @Test fun groupsByDayAndFilters() {
        val day = 24 * 60 * 60 * 1000L
        val today = 10 * day
        fun live(seen: Long) = WatchHistoryEntry(WatchKind.LIVE, "a", lastSeen = seen, streamId = "s$seen")
        fun vod(seen: Long) = WatchHistoryEntry(WatchKind.VIDEO, "a", lastSeen = seen, video = WatchProgress("v$seen", 0, 0, 0))
        val all = listOf(live(today + 5), vod(today - day), live(today - 6 * day), vod(today - 7 * day - 1))
        val grouped = WatchHistoryView.grouped(all, HistoryFilter.ALL, today)
        assertEquals(listOf(HistoryGroup.TODAY, HistoryGroup.THIS_WEEK, HistoryGroup.EARLIER), grouped.map { it.first })
        assertEquals(2, grouped[1].second.size)
        val videos = WatchHistoryView.grouped(all, HistoryFilter.VIDEOS, today)
        assertEquals(listOf(HistoryGroup.THIS_WEEK, HistoryGroup.EARLIER), videos.map { it.first })
        assertEquals(1, WatchHistoryView.grouped(all, HistoryFilter.LIVE, today).first().second.size)
    }

    @Test fun offsetIsZeroWithoutAStart() {
        assertEquals(0, WatchHistory.liveOffsetSeconds(0, 5_000, 0))
        assertEquals(0, WatchHistory.liveOffsetSeconds(10_000, 5_000, 0))
    }

    @Test fun aHistoryThatWillNotParseIsKeptAsideBeforeItIsWrittenOver() = runTest {
        val store = MapStore()
        store.files[WatchHistory.FILE] = "{ not json"
        store.files[WatchHistory.FILE + WatchHistory.BAD_SUFFIX] = "an older bad copy"
        val h = WatchHistory(store, { now })
        h.load()
        assertTrue(h.entries.value.isEmpty())
        assertEquals("{ not json", store.files[WatchHistory.FILE], "loading alone changes nothing")

        h.recordLive(stream(), 0)
        assertEquals("{ not json", store.files[WatchHistory.FILE + WatchHistory.BAD_SUFFIX])
        assertTrue("\"streamId\":\"s1\"" in store.files.getValue(WatchHistory.FILE))

        // Only the first write after the failed parse moves the file.
        h.recordLive(stream("s2"), 0)
        assertEquals("{ not json", store.files[WatchHistory.FILE + WatchHistory.BAD_SUFFIX])
    }
}

class WatchHistoryTextTest {
    @Test fun rowWords() {
        val live = WatchHistoryEntry(WatchKind.LIVE, "forsen", displayName = "Forsen", game = "Chess", offsetSeconds = 3723)
        assertEquals("Forsen · Chess", WatchHistoryText.subtitle(live))
        assertEquals("Live, 1:02:03 in", WatchHistoryText.progress(live))
        assertEquals("Live broadcast", WatchHistoryText.title(live))
        val vod = WatchHistoryEntry(WatchKind.VIDEO, "forsen", video = WatchProgress("v", 65_000, 3_600_000, 0))
        assertEquals("forsen", WatchHistoryText.subtitle(vod))
        assertEquals("Video, 1:05 of 1:00:00", WatchHistoryText.progress(vod))
    }
}
