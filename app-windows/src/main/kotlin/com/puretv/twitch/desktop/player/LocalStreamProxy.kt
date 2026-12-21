package com.puretv.twitch.desktop.player

import com.puretv.twitch.core.adblock.AdBlockEngine
import com.puretv.twitch.core.adblock.AdBreakCapture
import com.puretv.twitch.desktop.platform.AppDirs
import java.io.File
import com.puretv.twitch.core.adblock.AdMarkers
import com.puretv.twitch.core.adblock.BackupStreamResolver
import com.puretv.twitch.core.adblock.MediaPlaylistCleaner
import com.puretv.twitch.core.adblock.PrefetchGate
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.AdBlockStrategyResult
import com.puretv.twitch.core.model.CleanStreamResult
import com.puretv.twitch.core.model.StreamQuality
import com.puretv.twitch.core.stream.LiveEdge
import com.puretv.twitch.core.stream.Failure
import com.puretv.twitch.core.stream.FailureKind
import com.puretv.twitch.core.stream.HlsMasterParser
import com.puretv.twitch.core.stream.PlayableStreamCache
import com.puretv.twitch.core.stream.StreamFailures
import com.puretv.twitch.core.stream.StreamResolver
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * SECTION 08.3 [CRITICAL] — local ad-blocked HLS delivery.
 *
 * VLCJ/libVLC fetches playlists over plain HTTP; rather than teaching it to
 * speak our in-process Kotlin APIs, we run a tiny embedded Ktor/Netty server
 * on `localhost:7979` that VLC requests against like any other HLS origin:
 *
 *   GET http://localhost:7979/stream?channel=<login>&quality=<SOURCE|...>
 *       → resolves the channel's GQL playback token + master playlist
 *         (`PlayableStreamCache`, so a hover prewarm or a quality change
 *         reuses the session instead of minting a new one)
 *       → runs it through `AdBlockEngine.resolveCleanStream` (proxy-router
 *         or manifest-rewrite strategy per Section 4)
 *       → returns the cleaned m3u8 text with the correct HLS content type
 *
 * This keeps 100% of the ad-block logic in `core`, shared verbatim with the
 * phone/TV apps' in-process equivalents — only the *transport* differs
 * because VLCJ needs a URL, not a Kotlin object.
 */
/** Thrown by [LocalStreamProxy.start] when the local HLS proxy cannot bind its port. */
class ProxyUnavailableException(message: String) : Exception(message)

class LocalStreamProxy(
    private val playableStreamCache: PlayableStreamCache,
    private val adBlockEngine: AdBlockEngine,
    private val httpClient: HttpClient,
    private val backupStreamResolver: BackupStreamResolver,
    /** Settings > Low latency, read on every variant refresh. */
    lowLatency: () -> Boolean = { false },
) {
    companion object {
        // A playlist refresh normally takes 100 to 300 ms; see fetchVariant.
        private const val VARIANT_TIMEOUT_MS = 3_000L
        private const val VARIANT_ATTEMPTS = 2

        // A promoted segment is still being written: it arrives at about its own
        // length (2 s), and the player has moved past it well before this.
        private const val SEGMENT_TIMEOUT_MS = 10_000L

        // A Twitch segment is 2 s of video, a few MB at the very most: anything larger is
        // not one, and is refused rather than buffered whole.
        internal const val MAX_SEGMENT_BYTES = 8 * 1024 * 1024

        // Prefetches held at once. A low-latency player holds one or two; multi-stream a few
        // more. The cap keeps a flood of local requests from piling up downloads and waits.
        internal const val MAX_HELD_PREFETCHES = 24

        /**
         * All of [channel], or null when it carries more than [max] bytes. Read in chunks so
         * an oversized body is dropped as soon as it passes the cap instead of first being
         * buffered whole.
         */
        internal suspend fun readCapped(channel: ByteReadChannel, max: Int): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = channel.readAvailable(buffer, 0, buffer.size)
                if (read < 0) break
                if (out.size().toLong() + read > max) return null
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }

        /** The channel a player was given by [streamUrl], or null for any other URL. */
        fun channelOfStreamUrl(url: String?): String? =
            url?.takeIf { it.startsWith("http://$HOST:$PORT/stream?") }
                ?.let { queryParam(it, "channel") }

        /** The player tag (see [forPlayer]) of a URL this proxy handed out, or null. */
        fun playerOfUrl(url: String?): String? =
            url?.takeIf { it.startsWith("http://$HOST:$PORT/") }?.let { validPlayer(queryParam(it, PLAYER_PARAM)) }

        /**
         * [streamUrl] tagged with [playerId], the player that will play it. The tag rides
         * along into the variant and prefetch URLs the proxy hands that player, so stopping
         * it lets go of only its own held segments: two players can share a channel (a
         * window and a multi-stream tile) and so the same cached variant URLs. Other URLs
         * are returned as they are.
         */
        fun forPlayer(streamUrl: String, playerId: Int): String {
            if (channelOfStreamUrl(streamUrl) == null) return streamUrl
            val untagged = streamUrl.replace(Regex("&$PLAYER_PARAM=[^&]*"), "")
            return "$untagged&$PLAYER_PARAM=$playerId"
        }

        /** A query parameter of [url], undecoded; null when missing or blank. */
        private fun queryParam(url: String, name: String): String? =
            url.substringAfter('?', "").split('&')
                .firstOrNull { it.startsWith("$name=") }
                ?.substringAfter('=')?.takeIf { it.isNotBlank() }

        private const val PLAYER_PARAM = "p"

        // Player tags are numbers; anything else in a request is ignored rather than echoed.
        private fun validPlayer(raw: String?): String? = raw?.takeIf { it.length in 1..9 && it.all { c -> c in '0'..'9' } }

        // The running proxy (one per app), for players that do not hold a reference.
        @Volatile private var running: LocalStreamProxy? = null

        /** How old the end of the playlist last sent to player [playerId] was (null: untagged player), or null when unknown or stale. */
        fun liveEdgeAgeMs(playerId: Int?): Long? {
            val reading = running?.liveEdgeReadings?.get(playerId?.toString().orEmpty()) ?: return null
            return reading.ageMs.takeIf { System.currentTimeMillis() - reading.atMs <= EDGE_READING_FRESH_MS }
        }

        private const val EDGE_READING_FRESH_MS = 15_000L

        /**
         * A player is leaving [streamUrl] (stopping, or switching to another stream):
         * lets go of that player's held prefetch segments (see [releaseHeldSegments]).
         * No-op for URLs this proxy did not hand out, or that carry no player tag.
         */
        fun playerLeaving(streamUrl: String?) {
            val player = playerOfUrl(streamUrl) ?: return
            running?.releaseHeldSegments(player)
        }

        /**
         * Adds the [player] tag to the prefetch URLs in a media playlist served to that
         * player: the ad blocker wraps them (PrefetchGate.wrap) without knowing who asked.
         */
        internal fun tagPrefetches(playlist: String, player: String?): String {
            if (player == null) return playlist
            val prefix = "http://$HOST:$PORT/prefetch?"
            if (prefix !in playlist) return playlist
            return playlist.lines().joinToString("\n") { line ->
                if (line.trim().startsWith(prefix)) "${line.trimEnd()}&$PLAYER_PARAM=$player" else line
            }
        }

        /**
         * The longest the first media playlist can take to reach the player: every
         * try of [fetchVariant], then the cleaner's backup waits and its all-ad
         * hold. While a hold is on, [PlaybackStallWatchdog] waits longer than this
         * before calling a stream that never started stuck.
         */
        internal const val MAX_FIRST_PLAYLIST_MS =
            VARIANT_ATTEMPTS * VARIANT_TIMEOUT_MS + MediaPlaylistCleaner.MAX_HELD_REFRESH_MS

        /** One attribute of an `#EXT-X-STREAM-INF` line (quotes removed), or "". */
        internal fun hlsAttr(line: String, name: String): String =
            Regex("(?:^|[,:])$name=([^,]+)").find(line)?.groupValues?.get(1)?.trim()?.trim('"').orEmpty()

        /**
         * Whether a master playlist's `#EXT-X-STREAM-INF` line is the rendition for [quality].
         * Use the advertised height when present. Twitch names its top rendition
         * "chunked" (Source) even when it is the 1080p60 one, so on most channels a 1080p60
         * pick matched nothing by name, VLC got every rendition, and it started at 160p and
         * climbed, rebuilding its video output at each step.
         */
        internal fun variantMatches(streamInf: String, quality: StreamQuality): Boolean {
            val name = hlsAttr(streamInf, "VIDEO")
            if (quality == StreamQuality.SOURCE) return name.equals("chunked", ignoreCase = true)
            val height = hlsAttr(streamInf, "RESOLUTION").substringAfter('x', "").toIntOrNull()
                ?: return name.isNotBlank() && StreamQuality.fromVariantName(name) == quality
            return when (quality) {
                StreamQuality.P1080P60 -> height == 1080
                StreamQuality.P720P60 -> height == 720
                StreamQuality.P480P -> height == 480
                StreamQuality.P360P -> height == 360
                else -> false
            }
        }

        /**
         * Which of a master playlist's `#EXT-X-STREAM-INF` lines plays [quality], by index,
         * or null when there is nothing to choose from.
         *  - Source: the largest picture, then frame rate. Prefer "chunked" on a tie.
         *  - A height (1080p60 ... 360p): that rendition (see [variantMatches]); when the
         *    channel has none, the nearest one below it, else the lowest above it.
         *  - Anything else (Auto, audio only): null, the caller keeps its own handling.
         */
        internal fun chooseVariant(streamInfs: List<String>, quality: StreamQuality): Int? {
            if (streamInfs.isEmpty()) return null
            fun height(line: String) = hlsAttr(line, "RESOLUTION").substringAfter('x', "").toIntOrNull() ?: 0
            fun bandwidth(line: String) = hlsAttr(line, "BANDWIDTH").toLongOrNull() ?: 0L
            val best = compareBy<Int>(
                { height(streamInfs[it]) },
                { hlsAttr(streamInfs[it], "FRAME-RATE").toDoubleOrNull() ?: 0.0 },
                { variantMatches(streamInfs[it], StreamQuality.SOURCE) },
                { bandwidth(streamInfs[it]) },
            )
            val wanted = when (quality) {
                StreamQuality.SOURCE -> return streamInfs.indices.maxWithOrNull(best)
                StreamQuality.P1080P60 -> 1080
                StreamQuality.P720P60 -> 720
                StreamQuality.P480P -> 480
                StreamQuality.P360P -> 360
                else -> return null
            }
            streamInfs.indices.filter { variantMatches(streamInfs[it], quality) }.maxWithOrNull(best)?.let { return it }
            val video = streamInfs.indices.filter { height(streamInfs[it]) > 0 }
            val ceiling = video.filter { height(streamInfs[it]) <= wanted }
            if (ceiling.isNotEmpty()) return ceiling.maxWithOrNull(best)
            val lowest = video.minOfOrNull { height(streamInfs[it]) } ?: return null
            return video.filter { height(streamInfs[it]) == lowest }.maxWithOrNull(best)
        }

        // Fixed, so a second launch finds it busy (see SingleInstance). The property is only
        // for running a test copy beside an installed PureTV.
        val PORT: Int = System.getProperty("puretv.proxy.port")?.toIntOrNull() ?: 7979

        /** @see StreamResolver.PRIMARY_PLAYER_TYPE */
        const val PRIMARY_PLAYER_TYPE = StreamResolver.PRIMARY_PLAYER_TYPE

        /**
         * The address the proxy listens on. URLs name it as 127.0.0.1, not `localhost`:
         * `localhost` can resolve to IPv6 ::1 first, where another program may hold the same
         * port (seen with WSL, whose localhost forwarding listens on [::1]:7979 while a Linux
         * PureTV runs), and the player would then talk to that program instead.
         */
        const val HOST = "127.0.0.1"

        /** Builds the URL VLCJ should be pointed at for [channelLogin]/[quality]. */
        fun streamUrl(channelLogin: String, quality: StreamQuality = StreamQuality.AUTO): String =
            "http://$HOST:$PORT/stream?channel=$channelLogin&quality=${quality.name}"

        /**
         * The URL for a multi-stream tile: one rendition, the best one at or below
         * [maxHeight] (see [TileQuality.capMaster]). Each tile asks for its own
         * channel, and the proxy serves all of them at once.
         */
        fun tileStreamUrl(channelLogin: String, maxHeight: Int): String =
            "http://$HOST:$PORT/stream?channel=$channelLogin&quality=AUTO&cap=$maxHeight"

        /**
         * The /variant route fetches an upstream URL on the player's behalf, so
         * restrict it to the Twitch HLS CDN — otherwise it is an open localhost
         * proxy (SSRF): any local process or a crafted page could hit
         * `http://127.0.0.1:7979/variant?url=http://169.254.169.254/...` and use
         * the app as a confused-deputy fetcher. Twitch variant media playlists
         * are always served from *.ttvnw.net (video-edge-*.abs.hls.ttvnw.net /
         * usher.ttvnw.net), so this allowlist never blocks real playback.
         */
        fun isAllowedVariantHost(url: String): Boolean {
            val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase() ?: return false
            return host == "ttvnw.net" || host.endsWith(".ttvnw.net")
        }

        /**
         * True when a request's Host header names this machine's loopback address. A web page
         * can reach 127.0.0.1 through its own domain (DNS rebinding) and would then be
         * "same origin" with the proxy, able to read /diag and the playlists and to drive
         * /simulate; its requests carry that domain as Host, so anything else is refused.
         * The players always send 127.0.0.1:7979 (see [HOST]).
         */
        fun isAllowedHostHeader(host: String?): Boolean {
            val name = host?.trim()?.lowercase()?.substringBeforeLast(':') ?: return false
            return name == HOST || name == "localhost"
        }

        /**
         * True if [t] (or any exception in its cause chain) is a port-in-use bind
         * failure. Netty wraps the underlying [java.net.BindException], so we walk the
         * causes. The visited-set guards against a cyclic chain.
         */
        fun isAddressInUse(t: Throwable?): Boolean {
            var cur = t
            val seen = HashSet<Throwable>()
            while (cur != null && seen.add(cur)) {
                if (cur is java.net.BindException) return true
                cur = cur.cause
            }
            return false
        }
    }

    // Ktor 3: embeddedServer { }.start() returns EmbeddedServer (engine-typed),
    // not the older ApplicationEngine interface.
    private var engine: EmbeddedServer<*, *>? = null
    private val lifecycleLock = Mutex()

    // Diagnostic counters — observable via GET /diag. Netty dispatches requests
    // across worker threads, so plain Int would race; AtomicInteger is the
    // cheap correct primitive here.
    private val totalRequests = AtomicInteger(0)
    private val proxySuccesses = AtomicInteger(0)
    private val rewriterFallbacks = AtomicInteger(0)
    private val failures = AtomicInteger(0)
    private val variantFetches = AtomicInteger(0)
    private val variantBackupSwaps = AtomicInteger(0)
    private val variantAdSegmentsStripped = AtomicInteger(0)
    private val variantSequenceNormalizations = AtomicInteger(0)
    private val variantTimelineSegmentsTrimmed = AtomicInteger(0)
    private val variantFailures = AtomicInteger(0)
    private val prefetchServed = AtomicInteger(0)
    private val prefetchRefused = AtomicInteger(0)
    private val variantFallback = VariantFallback()

    // How old the end of the media playlist was when it last went to each player (keyed by its
    // tag, "" for an untagged one), for the stats overlay and diagnostics. See [LiveEdge].
    private class EdgeReading(val ageMs: Long, val atMs: Long)
    private val liveEdgeReadings = java.util.concurrent.ConcurrentHashMap<String, EdgeReading>()

    private sealed interface VariantFetch {
        class Playlist(val body: String) : VariantFetch
        class Failed(val status: HttpStatusCode, val reason: String) : VariantFetch
    }

    /**
     * One media playlist refresh from Twitch. A status other than 2xx, or a body that is
     * not a playlist, is a failure: it has no ad markers, so it used to pass for a clean
     * playlist and reach VLC with a 200. Each try gets [VARIANT_TIMEOUT_MS] instead of the
     * client's 15 s, since the buffer ahead of the picture is only a few seconds with low
     * latency on; a timeout or a 5xx is tried once more (usually on a fresh connection).
     */
    private suspend fun fetchVariant(url: String): VariantFetch {
        var outcome: VariantFetch = VariantFetch.Failed(HttpStatusCode.BadGateway, "not fetched")
        repeat(VARIANT_ATTEMPTS) {
            outcome = try {
                val response = httpClient.get(url) { timeout { requestTimeoutMillis = VARIANT_TIMEOUT_MS } }
                val body = response.bodyAsText()
                when {
                    !response.status.isSuccess() -> VariantFetch.Failed(response.status, "HTTP ${response.status.value}")
                    !body.trimStart().startsWith("#EXTM3U") -> VariantFetch.Failed(HttpStatusCode.BadGateway, "not a playlist")
                    else -> return VariantFetch.Playlist(body)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                VariantFetch.Failed(HttpStatusCode.BadGateway, e.message ?: e::class.simpleName.orEmpty())
            }
            // A 4xx (an expired or ended session) answers the same on a retry.
            if ((outcome as VariantFetch.Failed).status.value in 400..499) return outcome
        }
        return outcome
    }

    private class Segment(val bytes: ByteArray, val contentType: ContentType)

    // How many /prefetch requests are in flight (see MAX_HELD_PREFETCHES).
    private val prefetchesInFlight = AtomicInteger(0)

    // Each /prefetch request waiting on Twitch's listing, by the player tag it came with
    // ("" for none), so a stopping player can let go of only its own held segments.
    private val heldPrefetches = ConcurrentHashMap<CompletableDeferred<Unit>, String>()

    init {
        running = this
    }

    /**
     * Answers every held prefetch segment of [player] at once (as refused), because
     * that player is stopping. libVLC waits for its open segment request when
     * stopped, so without this, switching away from a low-latency stream could hold
     * up the next one by the length of a hold. Other players keep theirs, even on the
     * same channel (a multi-view tile or popped-out window shares its variant URLs).
     */
    fun releaseHeldSegments(player: String) {
        heldPrefetches.forEach { (release, owner) ->
            if (owner == player) release.complete(Unit)
        }
    }

    /** A segment from Twitch's CDN, or null if it could not be had (or is too big to be one). */
    private suspend fun fetchSegment(url: String): Segment? = try {
        httpClient.prepareGet(url) { timeout { requestTimeoutMillis = SEGMENT_TIMEOUT_MS } }.execute { response ->
            val declared = response.contentLength()
            if (!response.status.isSuccess() || (declared != null && declared > MAX_SEGMENT_BYTES)) return@execute null
            val bytes = readCapped(response.bodyAsChannel(), MAX_SEGMENT_BYTES) ?: return@execute null
            Segment(bytes, response.contentType() ?: ContentType("video", "mp2t"))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private val lastSuccess = AtomicReference<FetchSnapshot?>(null)
    private val lastFailure = AtomicReference<FetchSnapshot?>(null)
    private val lastVariant = AtomicReference<FetchSnapshot?>(null)

    // Why the last /stream for each channel failed, classified for the viewer.
    // VLC only ever sees an HTTP error and reports a generic fault, so the stream
    // screen asks here what really happened (offline, restricted, region...).
    private val streamFailures = ConcurrentHashMap<String, Failure>()

    /** The classified reason the last /stream for [channelLogin] failed, or null if it worked. */
    fun failureFor(channelLogin: String): Failure? = streamFailures[channelLogin.lowercase()]

    // Test hook (see GET /simulate): when true, EVERY variant is treated as if
    // it contained an ad, forcing the backup player-type swap so the whole path
    // (backup token mint → master fetch → same-quality match → clean
    // check → serve) can be exercised live without waiting for a real midroll.
    // The same idea as a browser blocker's ad-simulation switch.
    private val simulateAds = AtomicBoolean(false)

    // Which channels have an all-ad window held right now (see adHoldActivityMs).
    private val adHolds = AdHoldTracker()

    /**
     * Now while an all-ad window of [channelLogin] is being held, otherwise when the last
     * such hold ended, or null. The stall watchdog waits out a pre-roll only while this
     * says one is held, rather than always allowing for the longest hold.
     */
    fun adHoldActivityMs(channelLogin: String): Long? = adHolds.lastActivityMs(channelLogin)

    // Decides promoted prefetch hints; the /prefetch route also asks it which URLs it handed out.
    private val prefetchGate = PrefetchGate("http://$HOST:$PORT/prefetch")

    // The ad-blocking rules shared with the phone and TV apps, including the
    // issue #22 hold: an all-ad window with no clean backup is held (re-fetched
    // until content appears) rather than served. VLC read an empty playlist as a
    // stream with nothing left in it, and for a 30 s pre-roll that was 15 empty
    // refreshes in a row, ending in an offline error or a frozen picture.
    // Opt-in record of recent ad breaks (Settings > Ad blocking). Off until the viewer
    // turns it on; saved to a file when a hold runs long or the player is restarted.
    val adBreakCapture = AdBreakCapture(System::currentTimeMillis)
    private val captureSaver by lazy { AdBreakCaptureSaver(File(AppDirs.data, "ad-break-captures")) }

    init {
        // Called on the thread serving a playlist: the text is taken now, the file is written
        // on a thread of its own so the player is not kept waiting on the disk.
        adBreakCapture.onTrigger = { reason ->
            val text = captureText()
            Thread({ captureSaver.save(text, reason) }, "ad-break-capture").apply { isDaemon = true }.start()
        }
    }

    /** Settings turns the capture on or off; off also forgets what was recorded. */
    fun setAdBreakCapture(on: Boolean) {
        adBreakCapture.enabled = on
        if (!on) adBreakCapture.clear()
    }

    /** The capture as text, redacted, with [header] lines (app version and so on) first. */
    fun captureText(header: List<String> = emptyList()): String =
        adBreakCapture.render(
            header + "OS: ${System.getProperty("os.name")} ${System.getProperty("os.version")}",
        )

    /** Saves the capture now, whatever happened recently. Null when the file could not be written. */
    fun saveCapture(header: List<String> = emptyList()): File? =
        captureSaver.save(captureText(header), "saved by viewer", force = true)

    /** The folder the capture files go to. */
    val captureFolder: File get() = captureSaver.folder

    /** The player was restarted by the stall watchdog: the moment worth keeping. */
    fun noteWatchdogRestart(channelLogin: String?, detail: String) {
        adBreakCapture.trigger(channelLogin, "watchdog-restart", detail)
    }

    private val cleaner = MediaPlaylistCleaner(
        capture = adBreakCapture,
        adBlockEngine = adBlockEngine,
        backupStreamResolver = backupStreamResolver,
        httpClient = httpClient,
        nowMs = System::currentTimeMillis,
        holdEmptyWindows = true,
        lowLatency = lowLatency,
        onHold = { channel, holding ->
            if (!channel.isNullOrBlank()) if (holding) adHolds.started(channel) else adHolds.ended(channel)
        },
        prefetchGate = prefetchGate,
    )

    /**
     * Snapshot of one /stream resolution, captured so the user can inspect
     * what actually came back from Twitch / the proxy without having to
     * attach a debugger or read process logs.
     */
    private data class FetchSnapshot(
        val channel: String,
        val strategy: String,
        val contentLength: Int,
        val containsStitchedAdMarker: Boolean,
        val sample: String,
        val timestampMs: Long,
        val errorMessage: String? = null,
    )

    suspend fun start() = lifecycleLock.withLock {
        if (engine != null) return@withLock
        val server = embeddedServer(Netty, port = PORT, host = HOST) {
            intercept(ApplicationCallPipeline.Plugins) {
                if (!isAllowedHostHeader(call.request.headers[HttpHeaders.Host])) {
                    call.respondText("Forbidden", status = HttpStatusCode.Forbidden)
                    finish()
                }
            }
            routing {
                get("/stream") {
                    val channel = call.request.queryParameters["channel"]
                    val qualityParam = call.request.queryParameters["quality"]
                    if (channel.isNullOrBlank()) {
                        call.respondText("Missing 'channel' query parameter", status = HttpStatusCode.BadRequest)
                        return@get
                    }
                    val quality = runCatching { StreamQuality.valueOf(qualityParam ?: "AUTO") }.getOrDefault(StreamQuality.AUTO)
                    // Multi-stream tiles cap the picture by tile count (see TileQuality).
                    val capHeight = call.request.queryParameters["cap"]?.toIntOrNull()
                    val player = validPlayer(call.request.queryParameters[PLAYER_PARAM])

                    totalRequests.incrementAndGet()
                    streamFailures.remove(channel.lowercase())
                    // A new play of this channel: its reports count again. Multi-stream tiles
                    // (they send a cap) claim their own channel when they open, so a request
                    // from a tile that was just closed cannot bring the channel back to life.
                    if (capHeight == null) adBlockEngine.claimChannel(channel)
                    runCatching {
                        val requestQuality = if (capHeight != null && capHeight <= 720) StreamQuality.P720P60 else quality
                        val playable = playableStreamCache.get(channel, requestQuality)
                        // Mint the backup sessions while VLC is still reading the master,
                        // so a pre-roll on the first media playlist finds them ready.
                        backupStreamResolver.prewarm(channel, System.currentTimeMillis())
                        // Resolution already fetched and validated the master; reuse it.
                        adBlockEngine.resolveCleanStream(
                            playable.masterUrl,
                            quality,
                            prefetchedMaster = playable.rawContent,
                            channel = channel,
                        )
                    }.onSuccess { result ->
                        when (result) {
                            is CleanStreamResult.Success -> {
                                when (result.strategyUsed) {
                                    AdBlockStrategyResult.PROXY -> proxySuccesses.incrementAndGet()
                                    AdBlockStrategyResult.MANIFEST_REWRITE -> rewriterFallbacks.incrementAndGet()
                                    else -> Unit
                                }
                                // VLC picks renditions by bandwidth, so it never sees the
                                // audio-only one unless that is what was asked for (then it
                                // sees nothing else). When the user selects a specific video
                                // quality, filter the master down to only that variant too.
                                // Without this VLC always receives the full multi-variant
                                // master and ignores the quality param.
                                val playable = HlsMasterParser.forPlayback(
                                    result.playlistContent,
                                    audioOnly = quality == StreamQuality.AUDIO_ONLY,
                                )
                                val qualityFiltered = when {
                                    capHeight != null -> TileQuality.capMaster(playable, capHeight)
                                    quality != StreamQuality.AUTO && quality != StreamQuality.AUDIO_ONLY ->
                                        filterMasterToQuality(playable, quality)
                                    else -> playable
                                }
                                // CRITICAL: rewrite variant URLs so VLC fetches each per-quality
                                // media playlist through us (ad-block choke point).
                                val singleRendition = HlsMasterParser.parseVariants(qualityFiltered).size == 1
                                val rewrittenMaster = rewriteVariantUrls(qualityFiltered, channel, singleRendition, player)
                                lastSuccess.set(snapshot(channel, result, rewrittenMaster))
                                call.respondText(
                                    text = rewrittenMaster,
                                    contentType = ContentType.parse("application/vnd.apple.mpegurl"),
                                )
                            }
                            is CleanStreamResult.Failure -> {
                                failures.incrementAndGet()
                                streamFailures[channel.lowercase()] = Failure(FailureKind.UNKNOWN, result.reason)
                                lastFailure.set(
                                    FetchSnapshot(
                                        channel = channel,
                                        strategy = "NONE",
                                        contentLength = 0,
                                        containsStitchedAdMarker = false,
                                        sample = "",
                                        timestampMs = System.currentTimeMillis(),
                                        errorMessage = result.reason,
                                    ),
                                )
                                call.respondText(
                                    text = "# Ad-block resolution failed: ${result.reason}",
                                    contentType = ContentType.parse("application/vnd.apple.mpegurl"),
                                    status = HttpStatusCode.BadGateway,
                                )
                            }
                        }
                    }.onFailure { e ->
                        failures.incrementAndGet()
                        streamFailures[channel.lowercase()] = StreamFailures.classify(e)
                        // Resolution threw before resolveCleanStream could run (e.g. the
                        // GQL token mint failed). resolveCleanStream never set a status, so
                        // flip the engine off UNKNOWN here — otherwise the pill hangs on
                        // "Checking…" forever and hides the outage (GOTCHA #1 lesson).
                        adBlockEngine.reportResolutionFailure(channel)
                        lastFailure.set(
                            FetchSnapshot(
                                channel = channel,
                                strategy = "EXCEPTION",
                                contentLength = 0,
                                containsStitchedAdMarker = false,
                                sample = "",
                                timestampMs = System.currentTimeMillis(),
                                errorMessage = e.message ?: e::class.simpleName,
                            ),
                        )
                        call.respondText(
                            text = "Failed to resolve stream for '$channel': ${e.message}",
                            status = HttpStatusCode.InternalServerError,
                        )
                    }
                }

                // SECTION 4 IN PRACTICE — every variant (per-quality media) playlist
                // VLC requests comes through here. When it contains a stitched ad we
                // first try the BACKUP PLAYER-TYPE SWAP (Section 4.1): fetch the same
                // quality from a backup player type's manifest and, if that one is clean,
                // serve it verbatim — seamless, no stall. Only if every backup is also
                // ad-showing do we fall back to ManifestRewriter stripping (Section 4.3,
                // which freezes through the ad). Clean playlists pass straight through.
                // Segment .ts requests are NOT intercepted (would burn bandwidth); they
                // stream straight from the CDN.
                get("/variant") {
                    val encoded = call.request.queryParameters["url"]
                    if (encoded.isNullOrBlank()) {
                        call.respondText("Missing 'url' query parameter", status = HttpStatusCode.BadRequest)
                        return@get
                    }
                    // Ktor already decoded the query parameter. Decoding it again turned any
                    // '+' or '%xx' inside Twitch's URL into something else.
                    val originalUrl = encoded
                    if (!originalUrl.startsWith("http")) {
                        call.respondText("Invalid 'url' query parameter", status = HttpStatusCode.BadRequest)
                        return@get
                    }
                    // SSRF guard: only proxy the Twitch HLS CDN, never an
                    // arbitrary host supplied via ?url= (see isAllowedVariantHost).
                    if (!isAllowedVariantHost(originalUrl)) {
                        call.respondText("Disallowed upstream host", status = HttpStatusCode.Forbidden)
                        return@get
                    }
                    val channel = call.request.queryParameters["channel"].orEmpty()
                    val resolution = call.request.queryParameters["res"].orEmpty()
                    val frameRate = call.request.queryParameters["fps"]?.toDoubleOrNull() ?: 0.0
                    val player = validPlayer(call.request.queryParameters[PLAYER_PARAM])
                    variantFetches.incrementAndGet()
                    val callJob = currentCoroutineContext()[Job]
                    val fetched = fetchVariant(originalUrl)
                    if (fetched is VariantFetch.Failed) {
                        variantFailures.incrementAndGet()
                        // A 4xx means this session is gone (expired, or Twitch moved the
                        // stream). A backup session of the same stream can carry on at the
                        // same quality, on the same timeline, without restarting VLC.
                        if (fetched.status.value in 400..499) {
                            val failover = cleaner.failover(
                                variantUrl = originalUrl,
                                channelLogin = channel.ifBlank { null },
                                quality = MediaPlaylistCleaner.VariantQuality(resolution, frameRate),
                                singleRendition = call.request.queryParameters["single"] == "1",
                            )
                            if (failover != null) {
                                variantBackupSwaps.incrementAndGet()
                                lastVariant.set(
                                    FetchSnapshot(
                                        channel = channel.ifBlank { "(variant)" },
                                        strategy = "FAILOVER_${failover.backupPlayerType?.uppercase()}",
                                        contentLength = failover.content.length,
                                        containsStitchedAdMarker = false,
                                        sample = failover.content.take(800),
                                        timestampMs = System.currentTimeMillis(),
                                        errorMessage = fetched.reason,
                                    ),
                                )
                                variantFallback.remember(originalUrl, failover.content)
                                call.respondText(text = tagPrefetches(failover.content, player), contentType = ContentType.parse("application/vnd.apple.mpegurl"))
                                return@get
                            }
                        }
                        val stale = variantFallback.fallback(originalUrl)
                        lastVariant.set(
                            FetchSnapshot(
                                channel = channel.ifBlank { "(variant)" },
                                strategy = if (stale != null) "LAST_GOOD" else "FAILED",
                                contentLength = stale?.length ?: 0,
                                containsStitchedAdMarker = false,
                                sample = "",
                                timestampMs = System.currentTimeMillis(),
                                errorMessage = fetched.reason,
                            ),
                        )
                        if (stale != null) {
                            call.respondText(text = tagPrefetches(stale, player), contentType = ContentType.parse("application/vnd.apple.mpegurl"))
                        } else {
                            call.respondText(
                                text = "# Variant fetch failed: ${fetched.reason}",
                                contentType = ContentType.parse("application/vnd.apple.mpegurl"),
                                status = fetched.status,
                            )
                        }
                        return@get
                    }
                    (fetched as VariantFetch.Playlist).body.let { raw ->
                        // Backup swap, strip, and the timeline normalization that keeps
                        // VLC's view continuous across player-type sessions (a backup's
                        // MEDIA-SEQUENCE can differ by thousands from the primary's).
                        // A variant without a resolution is the audio-only rendition;
                        // its backup is the audio-only rendition of another session.
                        val cleaned = cleaner.clean(
                            variantUrl = originalUrl,
                            raw = raw,
                            channelLogin = channel.ifBlank { null },
                            quality = MediaPlaylistCleaner.VariantQuality(resolution, frameRate),
                            forceAd = simulateAds.get(),
                            // A hold ends as soon as VLC drops this request (a quality
                            // change, a stop, its own timeout): Ktor cancels the call.
                            isCancelled = { callJob?.isActive == false },
                            singleRendition = call.request.queryParameters["single"] == "1",
                        )
                        when (cleaned.strategy) {
                            MediaPlaylistCleaner.Strategy.BACKUP -> variantBackupSwaps.incrementAndGet()
                            MediaPlaylistCleaner.Strategy.STRIP ->
                                if (cleaned.adSegmentsRemoved > 0) variantAdSegmentsStripped.addAndGet(cleaned.adSegmentsRemoved)
                            else -> Unit
                        }
                        if (cleaned.sequenceNormalized) variantSequenceNormalizations.incrementAndGet()
                        if (cleaned.segmentsTrimmed > 0) {
                            variantTimelineSegmentsTrimmed.addAndGet(cleaned.segmentsTrimmed)
                        }
                        val deliveredText = cleaned.content
                        LiveEdge.ageMs(deliveredText, System.currentTimeMillis())?.let {
                            liveEdgeReadings[player.orEmpty()] = EdgeReading(it, System.currentTimeMillis())
                        }
                        val strategy = cleaned.backupPlayerType
                            ?.let { "BACKUP_${it.uppercase()}" }
                            ?: cleaned.strategy.name
                        lastVariant.set(
                            FetchSnapshot(
                                channel = channel.ifBlank { "(variant)" },
                                strategy = strategy,
                                contentLength = deliveredText.length,
                                containsStitchedAdMarker = AdMarkers.containsAds(deliveredText),
                                sample = deliveredText.take(800),
                                timestampMs = System.currentTimeMillis(),
                                errorMessage = null,
                            ),
                        )
                        variantFallback.remember(originalUrl, deliveredText)
                        call.respondText(
                            text = tagPrefetches(deliveredText, player),
                            contentType = ContentType.parse("application/vnd.apple.mpegurl"),
                        )
                    }
                }

                // A prefetch hint promoted into a segment (low latency, one
                // rendition). It may be the first segment of an ad pod that no
                // playlist has marked yet, so it is only served once Twitch lists
                // it as content (see PrefetchGate); refused, VLC and mpv skip it.
                // Twitch is still writing it, so the download starts at once and
                // the wait for the listing runs alongside it.
                get("/prefetch") {
                    val url = call.request.queryParameters["url"].orEmpty()
                    val variant = call.request.queryParameters["variant"].orEmpty()
                    if (!isAllowedVariantHost(url) || !isAllowedVariantHost(variant)) {
                        call.respondText("Disallowed upstream host", status = HttpStatusCode.Forbidden)
                        return@get
                    }
                    // Only a hint some playlist named was ever handed to a player. Anything
                    // else is a request no player made, and is refused before any download.
                    if (!prefetchGate.knownHint(url)) {
                        prefetchRefused.incrementAndGet()
                        call.respondText("", status = HttpStatusCode.NotFound)
                        return@get
                    }
                    if (prefetchesInFlight.incrementAndGet() > MAX_HELD_PREFETCHES) {
                        prefetchesInFlight.decrementAndGet()
                        prefetchRefused.incrementAndGet()
                        call.respondText("", status = HttpStatusCode.ServiceUnavailable)
                        return@get
                    }
                    // Released early when the player that asked stops (see
                    // releaseHeldSegments): libVLC's stop waits for this request, so a
                    // hold would otherwise delay the next stream by up to its deadline.
                    val release = CompletableDeferred<Unit>()
                    heldPrefetches[release] = validPlayer(call.request.queryParameters[PLAYER_PARAM]).orEmpty()
                    val (allowed, segment) = try {
                        coroutineScope {
                            val download = async { fetchSegment(url) }
                            val verdict = async { cleaner.awaitPromoted(url, variant) }
                            val allowed = select { verdict.onAwait { it }; release.onAwait { false } }
                            if (!allowed) {
                                verdict.cancel()
                                download.cancel()
                                false to null
                            } else {
                                select<Pair<Boolean, Segment?>> {
                                    download.onAwait { true to it }
                                    release.onAwait { download.cancel(); false to null }
                                }
                            }
                        }
                    } finally {
                        heldPrefetches.remove(release)
                        prefetchesInFlight.decrementAndGet()
                    }
                    when {
                        !allowed -> {
                            prefetchRefused.incrementAndGet()
                            call.respondText("", status = HttpStatusCode.NotFound)
                        }
                        segment == null -> call.respondText("", status = HttpStatusCode.BadGateway)
                        else -> {
                            prefetchServed.incrementAndGet()
                            call.respondBytes(segment.bytes, segment.contentType)
                        }
                    }
                }

                get("/health") {
                    call.respondText("ok")
                }

                // Test hook — toggle forced ad simulation to prove the backup
                // swap works without waiting for a real midroll:
                //   http://localhost:7979/simulate?ads=on   (then watch /diag)
                //   http://localhost:7979/simulate?ads=off
                // With it on, variant_backup_swaps should climb and playback
                // should keep going (we serve the clean backup playlist).
                get("/simulate") {
                    when (call.request.queryParameters["ads"]?.lowercase()) {
                        "on", "true", "1" -> simulateAds.set(true)
                        "off", "false", "0" -> simulateAds.set(false)
                        else -> {
                            call.respondText("Usage: /simulate?ads=on|off (currently ${if (simulateAds.get()) "ON" else "OFF"})")
                            return@get
                        }
                    }
                    call.respondText("simulate ads = ${if (simulateAds.get()) "ON" else "OFF"}")
                }

                // Human-readable JSON-ish diagnostic. Hit
                // http://localhost:7979/diag in a browser while a stream is
                // playing to see exactly which strategy is winning and what
                // playlist content came back from the upstream proxy.
                get("/diag") {
                    val success = lastSuccess.get()
                    val failure = lastFailure.get()
                    call.respondText(
                        text = renderDiag(success, failure),
                        contentType = ContentType.Application.Json,
                    )
                }
            }
        }
        // Binding happens synchronously inside start(); a second PureTV process (or a
        // leftover Netty from a hard-killed one) holding port 7979 throws here. Translate
        // it into a clear, typed failure instead of letting a raw BindException escape
        // uncaught into the stream ViewModel's init coroutine (which silently leaves the
        // player on an endless "Loading…" with no explanation).
        try {
            server.start(wait = false)
            engine = server
        } catch (e: Throwable) {
            runCatching { server.stop(0, 0) } // release anything half-bound
            engine = null
            if (isAddressInUse(e)) {
                // Shown as is on the stream screen, so worded in the UI language.
                throw ProxyUnavailableException(tr(Str.ProxyPortInUse, "port" to PORT.toString()))
            }
            throw e
        }
    }

    suspend fun stop() = lifecycleLock.withLock {
        engine?.stop(gracePeriodMillis = 200, timeoutMillis = 1_000)
        engine = null
    }

    /**
     * Counters and the last results for "Copy diagnostics". Unlike /diag it leaves
     * out playlist samples: those quote signed media URLs, and this text is meant
     * to be pasted into a bug report.
     */
    fun diagnosticsSummary(): String = buildString {
        appendLine("master requests ${totalRequests.get()}, failures ${failures.get()}, rewriter ${rewriterFallbacks.get()}")
        appendLine(
            "variant fetches ${variantFetches.get()}, backup swaps ${variantBackupSwaps.get()}, " +
                "ad segments stripped ${variantAdSegmentsStripped.get()}, variant failures ${variantFailures.get()}, " +
                "prefetch served ${prefetchServed.get()}, refused ${prefetchRefused.get()}",
        )
        appendLine(
            if (adBreakCapture.enabled) {
                val (refreshes, events) = adBreakCapture.snapshot()
                "ad-break capture on: ${refreshes.size} refreshes, ${events.size} events buffered" +
                    (captureSaver.lastSaved?.let { ", last saved ${it.name}" } ?: "")
            } else {
                "ad-break capture off"
            },
        )
        liveEdgeReadings.forEach { (tag, r) -> appendLine("live edge age ${LiveEdge.seconds(r.ageMs)} (player ${tag.ifEmpty { "-" }}, ${(System.currentTimeMillis() - r.atMs) / 1000} s ago)") }
        lastFailure.get()?.let { appendLine("last failure: ${it.channel} ${it.strategy} ${it.errorMessage.orEmpty()}") }
        lastVariant.get()?.let { appendLine("last variant: ${it.channel} ${it.strategy}, ad marker ${it.containsStitchedAdMarker}") }
        streamFailures.forEach { (channel, failure) -> appendLine("classified: $channel ${failure.kind}") }
    }

    private fun snapshot(channel: String, result: CleanStreamResult.Success, deliveredContent: String): FetchSnapshot {
        // The "delivered" content is what VLC actually got — i.e. after we
        // rewrote variant URLs through localhost:7979. Marker detection runs
        // on the upstream content so a "true" here means upstream sent us a
        // dirty playlist, not that our rewrite somehow re-introduced ads.
        val upstream = result.playlistContent
        return FetchSnapshot(
            channel = channel,
            strategy = result.strategyUsed.name,
            contentLength = deliveredContent.length,
            containsStitchedAdMarker = upstream.contains("twitch-stitched-ad", ignoreCase = true) ||
                upstream.contains("#EXT-X-CUE-OUT") ||
                upstream.contains("stitched-ad"),
            sample = deliveredContent.take(800),
            timestampMs = System.currentTimeMillis(),
        )
    }

    /**
     * Return a copy of [masterPlaylist] with only the one `#EXT-X-STREAM-INF` + URL pair
     * [chooseVariant] picks for [quality]. All header/tag lines (including `#EXTM3U`,
     * `#EXT-X-TWITCH-INFO`, `#EXT-X-MEDIA`) are preserved so VLC still parses a valid
     * HLS master. Only a master with no variants at all comes back unfiltered: handing
     * VLC every rendition makes it start at the lowest (160p) and climb.
     */
    private fun filterMasterToQuality(masterPlaylist: String, quality: StreamQuality): String {
        val lines = masterPlaylist.lines()
        val variants = buildList {
            lines.forEachIndexed { i, line ->
                val trimmed = line.trim()
                val url = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (trimmed.startsWith("#EXT-X-STREAM-INF") && url.isNotEmpty() && !url.startsWith("#")) add(i to trimmed)
            }
        }
        val chosen = chooseVariant(variants.map { it.second }, quality)?.let { variants[it].first } ?: return masterPlaylist
        val out = StringBuilder(masterPlaylist.length)
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (variants.any { it.first == i }) {
                // A variant and its URL line: keep only the chosen one.
                if (i == chosen) out.append(line).append('\n').append(lines[i + 1]).append('\n')
                i += 2
                continue
            }
            // Keep all non-variant lines: headers, EXT-X-MEDIA, blanks, etc.
            out.append(line).append('\n')
            i++
        }
        return out.toString()
    }

    /**
     * Walk a master playlist line-by-line; any non-comment line that looks
     * like an absolute HTTP(S) URL is treated as a variant (per-quality media
     * playlist) reference and rewritten to point at our `/variant` route,
     * carrying the [channel] plus the variant's RESOLUTION/FRAME-RATE (read
     * from the preceding `#EXT-X-STREAM-INF`) so `/variant` can request the
     * same quality from a backup player type, and whether it is the only
     * rendition VLC was given ([singleRendition]), and the [player] tag (see [forPlayer]).
     * Comment/tag lines are preserved
     * verbatim — only URI lines change.
     *
     * Twitch's master playlists use absolute URLs exclusively (verified
     * against `video-edge-*.abs.hls.ttvnw.net` and `usher.ttvnw.net`
     * responses), so we don't bother with relative-URL resolution here. If
     * that ever changes a stream will fail loudly (VLC can't fetch a
     * relative URL with no base) rather than silently leak ads.
     */
    private fun rewriteVariantUrls(masterPlaylist: String, channel: String, singleRendition: Boolean, player: String?): String {
        val out = StringBuilder(masterPlaylist.length + 512)
        var pendingResolution = ""
        var pendingFrameRate = ""
        for (line in masterPlaylist.lineSequence()) {
            val trimmed = line.trim()
            when {
                trimmed.startsWith("#EXT-X-STREAM-INF") -> {
                    pendingResolution = streamInfAttr(trimmed, "RESOLUTION")
                    pendingFrameRate = streamInfAttr(trimmed, "FRAME-RATE")
                    out.append(line).append('\n')
                }
                trimmed.isNotEmpty() && !trimmed.startsWith("#") &&
                    (trimmed.startsWith("http://") || trimmed.startsWith("https://")) -> {
                    out.append("http://127.0.0.1:").append(PORT)
                        .append("/variant?url=").append(URLEncoder.encode(trimmed, StandardCharsets.UTF_8))
                    if (channel.isNotBlank()) {
                        out.append("&channel=").append(URLEncoder.encode(channel, StandardCharsets.UTF_8))
                    }
                    if (pendingResolution.isNotBlank()) {
                        out.append("&res=").append(URLEncoder.encode(pendingResolution, StandardCharsets.UTF_8))
                    }
                    if (pendingFrameRate.isNotBlank()) {
                        out.append("&fps=").append(URLEncoder.encode(pendingFrameRate, StandardCharsets.UTF_8))
                    }
                    // VLC has no other rendition to switch to, so low latency may
                    // promote prefetch hints (see TwitchPrefetch).
                    if (singleRendition) out.append("&single=1")
                    if (player != null) out.append("&$PLAYER_PARAM=").append(player)
                    out.append('\n')
                    pendingResolution = ""
                    pendingFrameRate = ""
                }
                else -> out.append(line).append('\n')
            }
        }
        return out.toString()
    }

    /**
     * Pull an unquoted `#EXT-X-STREAM-INF` attribute value (RESOLUTION,
     * FRAME-RATE) — both are comma-free so matching up to the next comma is
     * safe. Anchored on a `:`/`,` boundary so e.g. FRAME-RATE isn't matched
     * inside another token.
     */
    private fun streamInfAttr(line: String, name: String): String = hlsAttr(line, name)

    private fun renderDiag(success: FetchSnapshot?, failure: FetchSnapshot?): String {
        // Hand-rolled JSON to avoid pulling kotlinx-serialization into this
        // file just for one debug endpoint. Values are escaped for the only
        // characters that would break JSON parsing (\, ", control chars).
        fun esc(s: String?): String = s?.let {
            buildString(it.length + 8) {
                append('"')
                for (c in it) when (c) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
                }
                append('"')
            }
        } ?: "null"

        fun snap(s: FetchSnapshot?): String = s?.let {
            """
            {
                "channel": ${esc(it.channel)},
                "strategy": ${esc(it.strategy)},
                "content_length": ${it.contentLength},
                "contains_stitched_ad_marker": ${it.containsStitchedAdMarker},
                "error": ${esc(it.errorMessage)},
                "timestamp_ms": ${it.timestampMs},
                "age_seconds": ${(System.currentTimeMillis() - it.timestampMs) / 1000},
                "sample_first_800_chars": ${esc(it.sample)}
            }
            """.trimIndent()
        } ?: "null"

        return """
        {
            "counters": {
                "simulate_ads": ${simulateAds.get()},
                "total_master_requests": ${totalRequests.get()},
                "proxy_successes": ${proxySuccesses.get()},
                "rewriter_fallbacks": ${rewriterFallbacks.get()},
                "failures": ${failures.get()},
                "variant_fetches": ${variantFetches.get()},
                "variant_backup_swaps": ${variantBackupSwaps.get()},
                "variant_ad_segments_stripped": ${variantAdSegmentsStripped.get()},
                "variant_sequence_normalizations": ${variantSequenceNormalizations.get()},
                "variant_timeline_segments_trimmed": ${variantTimelineSegmentsTrimmed.get()},
                "variant_failures": ${variantFailures.get()},
                "prefetch_served": ${prefetchServed.get()},
                "prefetch_refused": ${prefetchRefused.get()}
            },
            "last_master_success": ${snap(success)},
            "last_master_failure": ${snap(failure)},
            "last_variant": ${snap(lastVariant.get())},
            "notes": [
                "variant_backup_swaps counts clean backup refreshes, including temporary quality fallbacks and session failover.",
                "variant_sequence_normalizations > 0 means backup/primary HLS session timelines were mapped onto one continuous VLC timeline; this prevents ad-transition freezes.",
                "variant_timeline_segments_trimmed > 0 means overlapping backup segments were removed to keep the served timeline monotonic.",
                "variant_ad_segments_stripped > 0 means every backup player type was also showing the ad, so ad segments were removed and HLS sequence metadata was repaired.",
                "prefetch_refused > 0 means a low-latency prefetch hint turned out to be an ad segment (or was never confirmed) and the player skipped it instead of playing it.",
                "variant_fetches grows at roughly 1/sec per active stream once VLC settles, since live variants refresh every 2s.",
                "the primary stream starts with playerType='${StreamResolver.PRIMARY_PLAYER_TYPE}'. If it falls short of full HD, a clean higher resolution can be selected at startup."
            ]
        }
        """.trimIndent()
    }
}
