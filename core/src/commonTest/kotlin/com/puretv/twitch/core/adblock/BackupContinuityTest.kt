package com.puretv.twitch.core.adblock

import com.puretv.twitch.core.stream.StreamResolver
import com.puretv.twitch.core.stream.TwitchGqlClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Serving one continuous timeline across the primary and a backup session. */
class BackupContinuityTest {

    private val variantUrl = "https://video-weaver.example.hls.ttvnw.net/v1/playlist/primary.m3u8"
    private val quality = MediaPlaylistCleaner.VariantQuality("1280x720", 60.0)

    /** What the backup session's media playlist currently says. */
    private var backupMedia = ""

    /** Names the backup session a mint hands out now; an older session's media URL answers 403. */
    private var backupSession = ""

    private fun TestScope.cleaner(lowLatency: Boolean = false): MediaPlaylistCleaner {
        val config = MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                val url = request.url.toString()
                when {
                    request.url.host.contains("gql") -> {
                        val type = Regex("\"playerType\":\"([^\"]+)\"").find((request.body as TextContent).text)!!.groupValues[1]
                        respond(
                            """{"data":{"streamPlaybackAccessToken":{"value":"{\"t\":\"$type\"}","signature":"s"}}}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                    "usher" in url -> respond(
                        "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720,FRAME-RATE=60.000\n" +
                            "https://video-weaver.example.hls.ttvnw.net/v1/playlist/backup$backupSession.m3u8\n",
                        HttpStatusCode.OK,
                    )
                    "/backup$backupSession.m3u8" in url -> respond(backupMedia, HttpStatusCode.OK)
                    "/backup" in url -> respond("", HttpStatusCode.Forbidden)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }
        }
        val http = HttpClient(MockEngine(config))
        val engine = AdBlockEngine(AdBlockConfig(), http)
        return MediaPlaylistCleaner(
            adBlockEngine = engine,
            backupStreamResolver = BackupStreamResolver(
                http,
                StreamResolver(http, TwitchGqlClient(http)),
                backupPlayerTypes = listOf("frontpage"),
                scope = backgroundScope,
            ),
            httpClient = http,
            nowMs = { currentTime },
            holdEmptyWindows = false,
            lowLatency = { lowLatency },
        )
    }

    private suspend fun MediaPlaylistCleaner.refresh(raw: String, single: Boolean = false) =
        clean(variantUrl, raw, "somechannel", quality, singleRendition = single)

    @Test
    fun theBackupKeepsServingUntilItShowsAnAdThenThePrimaryReturnsMarked() = runTest {
        val cleaner = cleaner()
        backupMedia = window(first = 100, session = "b")

        assertEquals(MediaPlaylistCleaner.Strategy.CLEAN, cleaner.refresh(window(first = 99, session = "p")).strategy)

        val swapped = cleaner.refresh(window(first = 100, session = "p", adFrom = 102))
        assertEquals("frontpage", swapped.backupPlayerType)
        assertEquals(1, swapped.content.lines().count { it == "#EXT-X-DISCONTINUITY" }, swapped.content)

        // The primary is clean again, but switching back would be a second jump.
        backupMedia = window(first = 101, session = "b")
        val stayed = cleaner.refresh(window(first = 101, session = "p"))
        assertEquals("frontpage", stayed.backupPlayerType)

        // Now the backup has its own ad: back to the primary, marked once more.
        backupMedia = window(first = 102, session = "b", adFrom = 104)
        val back = cleaner.refresh(window(first = 102, session = "p"))
        assertEquals(MediaPlaylistCleaner.Strategy.CLEAN, back.strategy)
        assertTrue("/p/105.ts" in back.content, back.content)
        val lines = back.content.lines()
        assertEquals("#EXT-X-DISCONTINUITY", lines[lines.indexOfFirst { it.endsWith("/p/105.ts") } - 2], back.content)
    }

    @Test
    fun aLowerRenditionOnlyBridgesTheBreakAndReturnsOnTheSameTimeline() = runTest {
        val cleaner = cleaner()
        val source = MediaPlaylistCleaner.VariantQuality("1920x1080", 60.0)
        cleaner.clean(variantUrl, window(99, "p"), "somechannel", source)
        backupMedia = window(100, "b")
        val bridge = cleaner.clean(variantUrl, window(100, "p", adFrom = 102), "somechannel", source)
        assertEquals("frontpage", bridge.backupPlayerType)
        assertTrue(bridge.qualityFallback)
        backupMedia = window(101, "b")
        val restored = cleaner.clean(variantUrl, window(101, "p"), "somechannel", source)
        assertEquals(MediaPlaylistCleaner.Strategy.CLEAN, restored.strategy)
        assertTrue("/p/104.ts" in restored.content, restored.content)
        assertTrue("#EXT-X-DISCONTINUITY" in restored.content, restored.content)
    }

    @Test
    fun aLowerFailoverDoesNotPinPlaybackOnceThePrimaryRecovers() = runTest {
        val cleaner = cleaner()
        val source = MediaPlaylistCleaner.VariantQuality("1920x1080", 60.0)
        backupMedia = window(100, "b")
        assertEquals("frontpage", cleaner.failover(variantUrl, "somechannel", source)?.backupPlayerType)
        val restored = cleaner.clean(variantUrl, window(101, "p"), "somechannel", source)
        assertEquals(MediaPlaylistCleaner.Strategy.CLEAN, restored.strategy)
    }

    @Test
    fun aReMintedSessionOfTheSameBackupTypeIsMarkedAsASwitch() = runTest {
        val cleaner = cleaner()
        backupMedia = window(first = 100, session = "b1")
        cleaner.refresh(window(first = 99, session = "p"))
        assertEquals("frontpage", cleaner.refresh(window(first = 100, session = "p", adFrom = 100)).backupPlayerType)

        // The session expires: its media URL answers 403, the type is minted
        // again, and the new session's segments carry their own timestamps.
        backupSession = "-2"
        backupMedia = window(first = 101, session = "b2")
        val remint = cleaner.refresh(window(first = 101, session = "p", adFrom = 101))
        assertEquals("frontpage", remint.backupPlayerType)
        val lines = remint.content.lines()
        val firstNew = lines.indexOfFirst { it.endsWith("/b2/104.ts") }
        assertTrue(firstNew > 0, remint.content)
        assertEquals("#EXT-X-DISCONTINUITY", lines[firstNew - 2], remint.content)
    }

    @Test
    fun aStrippedWindowLosesItsStartTag() = runTest {
        val cleaner = cleaner()
        backupMedia = window(first = 100, session = "b", adFrom = 100)
        val stripped = cleaner.refresh(PrerollWindowTest.REAL_PREROLL_WINDOW)
        assertEquals(MediaPlaylistCleaner.Strategy.STRIP, stripped.strategy)
        assertFalse("#EXT-X-START" in stripped.content, stripped.content)
    }

    @Test
    fun hintsAreNotPromotedOnTheFirstRefreshAfterASwitch() = runTest {
        val cleaner = cleaner(lowLatency = true)
        backupMedia = window(first = 100, session = "b", hint = true)
        cleaner.refresh(window(first = 99, session = "p"), single = true)

        val swapped = cleaner.refresh(window(first = 100, session = "p", adFrom = 102), single = true)
        assertEquals("frontpage", swapped.backupPlayerType)
        assertFalse("/b/104.ts" in swapped.content, "a hint right after a switch can be an ad:\n${swapped.content}")

        // The refresh right after the ad verdict still does not promote.
        backupMedia = window(first = 101, session = "b", hint = true)
        assertFalse("/b/105.ts" in cleaner.refresh(window(first = 101, session = "p"), single = true).content)
        backupMedia = window(first = 102, session = "b", hint = true)
        val settled = cleaner.refresh(window(first = 102, session = "p"), single = true)
        assertTrue("/b/106.ts" in settled.content, "settled on the backup, hints are promoted again:\n${settled.content}")
    }

    private fun window(first: Long, session: String, adFrom: Long = Long.MAX_VALUE, hint: Boolean = false) = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-TARGETDURATION:6")
        appendLine("#EXT-X-MEDIA-SEQUENCE:${first - 90}")
        appendLine("#EXT-X-TWITCH-ELAPSED-SECS:${first * 2}.000")
        for (seq in first until first + 4) {
            if (seq == adFrom) appendLine("#EXT-X-DISCONTINUITY")
            appendLine(if (seq >= adFrom) "#EXTINF:2.000,Amazon|1" else "#EXTINF:2.000,live")
            appendLine("https://cdn.invalid/$session/$seq.ts")
        }
        if (hint) appendLine("#EXT-X-TWITCH-PREFETCH:https://cdn.invalid/$session/${first + 4}.ts")
    }
}
