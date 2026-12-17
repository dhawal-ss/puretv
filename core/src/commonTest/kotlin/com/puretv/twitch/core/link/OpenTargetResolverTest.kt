package com.puretv.twitch.core.link

import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.core.model.VideoInfo
import com.puretv.twitch.core.model.VideoType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OpenTargetResolverTest {
    private val video = VideoInfo(
        id = "9", userId = "1", userLogin = "forsen", userName = "Forsen", title = "t", description = "",
        type = VideoType.ARCHIVE, durationSeconds = 7200, createdAt = "", publishedAt = "",
        thumbnailUrl = "", viewCount = 0, mutedSegments = emptyList(),
    )
    private fun live(login: String) = StreamInfo(id = "s", userId = "1", userLogin = login, userName = login)

    private val resolver = OpenTargetResolver(
        liveStream = { login -> if (login == "forsen") live(login) else null },
        videoById = { id -> if (id == "9") video else if (id == "boom") error("net") else null },
    )

    @Test fun liveChannelsOpenTheStreamOfflineOnesTheChannel() = runTest {
        assertEquals(OpenTarget.Stream("forsen"), resolver.resolve(TwitchLink.Channel("forsen")))
        assertEquals(OpenTarget.Channel("xqc"), resolver.resolve(TwitchLink.Channel("xqc")))
    }

    @Test fun aFailedLiveCheckStillOpensTheChannel() = runTest {
        val r = OpenTargetResolver(liveStream = { error("net") }, videoById = { null })
        assertEquals(OpenTarget.Channel("forsen"), r.resolve(TwitchLink.Channel("forsen")))
    }

    @Test fun videosKeepTheirStartUnlessItIsPastTheEnd() = runTest {
        assertEquals(OpenTarget.Vod(video, 3723), resolver.resolve(TwitchLink.Video("9", 3723)))
        assertEquals(OpenTarget.Vod(video, 0), resolver.resolve(TwitchLink.Video("9", 99_999)))
        assertEquals(OpenTarget.Unavailable(OpenTargetResolver.VIDEO_GONE), resolver.resolve(TwitchLink.Video("1", 0)))
        assertEquals(OpenTarget.Unavailable(OpenTargetResolver.VIDEO_LOOKUP_FAILED), resolver.resolve(TwitchLink.Video("boom", 0)))
    }

    @Test fun withoutAClipSourceClipsOpenTheirChannel() = runTest {
        assertEquals(OpenTarget.Stream("forsen"), resolver.resolve(TwitchLink.Clip("slug", "forsen")))
        assertIs<OpenTarget.Unavailable>(resolver.resolve(TwitchLink.Clip("slug", null)))
    }

    private val clip = ClipInfo(
        slug = "Slug", title = "t", broadcasterId = "1", broadcasterLogin = "forsen", broadcasterName = "Forsen",
        creatorName = "c", gameName = "g", viewCount = 1, durationSeconds = 30.0, createdAt = "", thumbnailUrl = "",
    )
    private val clipResolver = OpenTargetResolver(
        liveStream = { null },
        videoById = { null },
        clipBySlug = { slug -> if (slug == "Slug") clip else if (slug == "boom") error("net") else null },
    )

    @Test fun clipLinksOpenTheClipPlayerFromEitherHost() = runTest {
        // twitch.tv/<login>/clip/<slug> and clips.twitch.tv/<slug> land in the same place.
        assertEquals(OpenTarget.Clip(clip), clipResolver.resolve(TwitchLinkParser.parse("https://www.twitch.tv/forsen/clip/Slug")!!))
        assertEquals(OpenTarget.Clip(clip), clipResolver.resolve(TwitchLinkParser.parse("https://clips.twitch.tv/Slug")!!))
    }

    @Test fun aMissingOrUnreachableClipSaysWhy() = runTest {
        assertEquals(OpenTarget.Unavailable(OpenTargetResolver.CLIP_GONE), clipResolver.resolve(TwitchLink.Clip("gone", "forsen")))
        assertEquals(OpenTarget.Unavailable(OpenTargetResolver.CLIP_LOOKUP_FAILED), clipResolver.resolve(TwitchLink.Clip("boom", null)))
    }
}
