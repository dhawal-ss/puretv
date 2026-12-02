package com.puretv.twitch.desktop.ui.emotes

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * Animated emotes take their bytes from the file Coil's network fetcher stored, looked up by
 * the emote's URL; probed Twitch emotes have no other source. This runs the real Coil loader
 * (configured as App does) and checks that hand-off holds for each CDN's URL shape.
 */
class CoilDiskCacheHandoffTest {
    private val dir = Files.createTempDirectory("coil-handoff").toFile()
    private val disk = DiskCache.Builder().directory(dir.toOkioPath()).maxSizeBytes(1024 * 1024).build()
    private val gif = testGif(frames = 2, size = 16, delayCs = 10)
    private val cdn = HttpClient(MockEngine { respond(gif, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/gif")) })
    private val noNetwork = HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) })
    private val loader: ImageLoader

    init {
        // Coil's loader scope needs a Main dispatcher, which a plain JVM test does not have.
        Dispatchers.setMain(Dispatchers.Unconfined)
        loader = ImageLoader.Builder(PlatformContext.INSTANCE)
            .components { add(KtorNetworkFetcherFactory(cdn)) }
            .diskCache { disk }
            .build()
    }

    @AfterTest fun cleanup() {
        loader.shutdown()
        cdn.close()
        noNetwork.close()
        dir.deleteRecursively()
        Dispatchers.resetMain()
    }

    private fun assertHandOff(url: String) = runBlocking {
        // Built the way EmoteImage builds it.
        val request = ImageRequest.Builder(PlatformContext.INSTANCE).data(url).crossfade(false).build()
        assertIs<SuccessResult>(loader.execute(request))
        assertNotNull(disk.openSnapshot(url), "Coil stored the file under the URL").close()
        val frames = assertNotNull(EmoteFrameCache(noNetwork, disk).frames(url, download = false))
        assertEquals(2, frames.frames.size)
    }

    @Test fun twitchEmote() = assertHandOff("https://static-cdn.jtvnw.net/emoticons/v2/emotesv2_x/default/dark/2.0")

    @Test fun bttvEmoteWithoutExtension() = assertHandOff("https://cdn.betterttv.net/emote/566ca38765dbbdab32ec0560/3x")

    @Test fun ffzAnimatedEmote() = assertHandOff("https://cdn.frankerfacez.com/emote/739826/animated/4")
}
