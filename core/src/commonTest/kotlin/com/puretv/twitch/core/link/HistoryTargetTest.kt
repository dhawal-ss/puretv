package com.puretv.twitch.core.link

import com.puretv.twitch.core.history.WatchHistoryEntry
import com.puretv.twitch.core.history.WatchKind
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.model.VideoType
import com.puretv.twitch.core.vod.WatchProgress
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class HistoryTargetTest {
    private fun archive(id: String, streamId: String, createdAt: String = "2023-11-14T22:13:20Z") = VideoInfo(
        id = id, userId = "22", userLogin = "forsen", userName = "Forsen", title = "t", description = "",
        type = VideoType.ARCHIVE, durationSeconds = 10_000, createdAt = createdAt, publishedAt = createdAt,
        thumbnailUrl = "", viewCount = 0, mutedSegments = emptyList(), streamId = streamId,
    )
    private val session = WatchHistoryEntry(
        kind = WatchKind.LIVE, login = "forsen", userId = "22", streamId = "s1",
        startedAt = 1_700_000_000_000L, offsetSeconds = 3_600,
    )

    private fun resolver(live: StreamInfo?, archives: List<VideoInfo>, video: VideoInfo? = null) = OpenTargetResolver(
        liveStream = { live },
        videoById = { video },
        archives = { archives },
    )

    @Test fun aBroadcastStillOnOpensTheStream() = runTest {
        val r = resolver(StreamInfo(id = "s1", userId = "22", userLogin = "forsen", userName = "Forsen"), emptyList())
        assertEquals(OpenTarget.Stream("forsen"), r.forHistory(session))
    }

    @Test fun anEndedBroadcastOpensItsArchiveAtTheOffset() = runTest {
        val match = archive("v2", "s1")
        val r = resolver(null, listOf(archive("v3", "s9"), match))
        assertEquals(OpenTarget.Vod(match, 3_600), r.forHistory(session))
    }

    @Test fun aNewBroadcastDoesNotCountAsTheOldOne() = runTest {
        val match = archive("v2", "s1")
        val r = resolver(StreamInfo(id = "s2", userId = "22", userLogin = "forsen", userName = "Forsen"), listOf(match))
        assertEquals(OpenTarget.Vod(match, 3_600), r.forHistory(session))
    }

    @Test fun withoutStreamIdsTheStartTimeMatches() = runTest {
        val close = archive("v2", "", createdAt = "2023-11-14T22:15:00Z")
        val far = archive("v3", "", createdAt = "2023-11-15T22:15:00Z")
        assertEquals(OpenTarget.Vod(close, 3_600), resolver(null, listOf(far, close)).forHistory(session))
    }

    @Test fun noArchiveOpensTheChannel() = runTest {
        assertEquals(OpenTarget.Channel("forsen"), resolver(null, listOf(archive("v3", "s9"))).forHistory(session))
        val failing = OpenTargetResolver(liveStream = { error("net") }, videoById = { null }, archives = { error("net") })
        assertEquals(OpenTarget.Channel("forsen"), failing.forHistory(session))
    }

    @Test fun videoEntriesReopenWhereTheyWereOrTheChannelIfGone() = runTest {
        val v = archive("v1", "s1")
        val entry = WatchHistoryEntry(WatchKind.VIDEO, "forsen", video = WatchProgress("v1", 125_000, 10_000_000, 0))
        assertEquals(OpenTarget.Vod(v, 125), resolver(null, emptyList(), video = v).forHistory(entry))
        assertEquals(OpenTarget.Channel("forsen"), resolver(null, emptyList(), video = null).forHistory(entry))
    }
}
