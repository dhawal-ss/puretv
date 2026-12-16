package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.link.OpenTarget
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.model.VideoType
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenTargetRouteTest {
    private val video = VideoInfo(
        id = "123", userId = "9", userLogin = "Forsen", userName = "Forsen", title = "Chess", description = "",
        type = VideoType.ARCHIVE, durationSeconds = 7_200, createdAt = "", publishedAt = "",
        thumbnailUrl = "https://example.invalid/%{width}x%{height}.jpg", viewCount = 0, mutedSegments = emptyList(),
    )

    @Test fun liveAndChannelTargetsOpenThoseScreens() {
        assertEquals(Route.Stream("forsen"), OpenTarget.Stream("forsen").toRoute())
        assertEquals(Route.Channel("forsen"), OpenTarget.Channel("forsen").toRoute())
    }

    @Test fun aVideoOpensAtItsStartAndSkipsTheResumeOffer() {
        val route = OpenTarget.Vod(video, startSeconds = 3_723).toRoute() as Route.Vod
        assertEquals("123", route.launch.vodId)
        assertEquals("forsen", route.launch.channelLogin)
        assertEquals("Chess", route.launch.title)
        assertEquals(3_723_000L, route.launch.startMs)
    }

    @Test fun aVideoFromTheTopStillSkipsTheResumeOffer() {
        // A link with no t means "from the start", not "wherever I was".
        assertEquals(0L, (OpenTarget.Vod(video, startSeconds = 0).toRoute() as Route.Vod).launch.startMs)
    }

    @Test fun nothingToOpenIsNoRoute() {
        assertNull(OpenTarget.Unavailable("gone").toRoute())
    }

    @Test fun localMidnightIsTodaysStartInTheZone() {
        val zone = ZoneId.of("America/Chicago")
        val midnight = localMidnight(zone)
        val at = ZonedDateTime.ofInstant(Instant.ofEpochMilli(midnight), zone)
        assertEquals(0, at.hour)
        assertEquals(0, at.minute)
        assertTrue(System.currentTimeMillis() - midnight in 0 until 25 * 3_600_000L)
    }

    @Test fun theHistoryTabNamesItsWindow() {
        assertEquals("History - PureTV for Twitch", windowTitle(0, screenName(Route.Top, Destination.HISTORY)))
    }
}
