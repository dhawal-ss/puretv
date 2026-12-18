package com.puretv.twitch.core.adblock.replay

import com.puretv.twitch.core.adblock.AdBlockConfig
import com.puretv.twitch.core.adblock.AdBlockEngine
import com.puretv.twitch.core.adblock.BackupStreamResolver
import com.puretv.twitch.core.adblock.MediaPlaylistCleaner
import com.puretv.twitch.core.adblock.PrefetchGate
import com.puretv.twitch.core.adblock.replay.SyntheticPodGenerator.DateRangeStyle
import com.puretv.twitch.core.adblock.replay.SyntheticPodGenerator.Pod
import com.puretv.twitch.core.adblock.replay.SyntheticPodGenerator.SessionSpec
import com.puretv.twitch.core.adblock.replay.SyntheticPodGenerator.TitleStyle
import com.puretv.twitch.core.stream.StreamResolver
import com.puretv.twitch.core.stream.TwitchGqlClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.fail
import kotlin.time.Duration.Companion.minutes

/**
 * Deterministic replay benchmark for the ad blocker: the real
 * [MediaPlaylistCleaner], [BackupStreamResolver] and [AdBlockEngine], fed by
 * [SyntheticPodGenerator] through a Ktor MockEngine on virtual time, scored by
 * [ReplayPlayer] as a viewer would experience it.
 *
 * Every scenario runs once per player profile (VLC/mpv on desktop through the
 * local proxy, ExoPlayer on phone and TV) and the summary is written to
 * `build/reports/adblock-replay/<label>.json` (label from
 * `-Dpuretv.replayLabel`, default `summary`). The gates at the bottom keep
 * what is fixed fixed; [KNOWN_GAPS] lists the scenario/metric pairs that are
 * still expected to fail, so a fix shows up as a gap to delete.
 *
 * `-Dpuretv.replayDir=<dir>` also replays real captures (see [replayRealCaptures]).
 */
class ReplayBenchmarkTest {

    /** How a player family drives the cleaner; mirrors what each app ships. */
    data class Profile(
        val name: String,
        val holdEmptyWindows: Boolean,
        val lowLatency: Boolean,
        val singleRendition: Boolean,
        /** Serve a backup when the primary variant answers 4xx (the desktop proxy does). */
        val failover: Boolean,
        /** Promoted prefetch hints go through a [PrefetchGate] (the desktop proxy serves its route). */
        val gatePrefetch: Boolean = false,
    )

    /** The player types the code under test asks for, primary first. */
    class Roles(val primary: String, val backups: List<String>)

    class Scenario(
        val name: String,
        val description: String,
        val durationMs: Long,
        /** Profiles this applies to; null for all. */
        val profiles: Set<String>? = null,
        val sessions: (Roles) -> Map<String, SessionSpec>,
    )

    /** One weighted part of a scenario made of several stream entries. */
    class Mix(val name: String, val description: String, val durationMs: Long, val parts: List<Pair<Int, Scenario>>)

    @Test
    fun replayAllScenarios() = runTest(timeout = 10.minutes) {
        val results = LinkedHashMap<String, Map<String, Double>>()
        for (profile in PROFILES) {
            for (scenario in scenarios().filter { it.profiles == null || profile.name in it.profiles }) {
                results["${scenario.name}/${profile.name}"] = run(scenario, profile).toMap()
            }
            for (mix in mixes()) {
                results["${mix.name}/${profile.name}"] = weighted(mix.parts.map { (weight, part) -> weight to run(part, profile).toMap() })
            }
        }
        writeReport(results)
        printTable(results)
        checkGates(results)
    }

    /**
     * Replays real captures when `-Dpuretv.replayDir` names a folder. Each
     * subfolder is one capture: `primary/` holds the primary session's media
     * playlists in refresh order (one file per ~2 s read, sorted by name), and an
     * optional `backup/` holds the backup session's playlists at the same reads.
     * Captures stay on the machine that made them; nothing here is committed.
     */
    @Test
    fun replayRealCaptures() = runTest(timeout = 10.minutes) {
        val dir = System.getProperty("puretv.replayDir")?.takeIf { it.isNotBlank() }?.let(::File)
        if (dir == null || !dir.isDirectory) {
            println("replay: no -Dpuretv.replayDir, skipping real captures")
            return@runTest
        }
        val results = LinkedHashMap<String, Map<String, Double>>()
        for (capture in dir.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }) {
            val primary = capture.resolve("primary").listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }.map { it.readText() }
            if (primary.isEmpty()) continue
            val backup = capture.resolve("backup").listFiles().orEmpty().filter { it.isFile }.sortedBy { it.name }.map { it.readText() }
            for (profile in PROFILES) results["capture:${capture.name}/${profile.name}"] = runCapture(primary, backup, profile).toMap()
        }
        writeReport(results, suffix = "-captures")
        printTable(results)
    }

    // ---- Running ----

    private suspend fun TestScope.run(scenario: Scenario, profile: Profile): ReplayPlayer.Metrics {
        val roles = Roles(StreamResolver.PRIMARY_PLAYER_TYPE, BackupStreamResolver.DEFAULT_BACKUP_PLAYER_TYPES)
        val world = SyntheticPodGenerator(scenario.sessions(roles))
        val origin = testScheduler.currentTime
        val clock = { OPEN_MS + testScheduler.currentTime - origin }
        var primaryFetches = 0
        val http = mockClient { request ->
            if (request.url.host.startsWith("video-weaver.") && request.url.segments.getOrNull(2) == roles.primary) primaryFetches++
            serve(world, request, clock())
        }
        val primaryUrl = mediaUrl(roles.primary, PRIMARY_QUALITY.resolution)
        return drive(http, clock, primaryUrl, scenario.durationMs, profile, "${scenario.name}/${profile.name}") { cleanerScope ->
            newCleaner(http, clock, profile, cleanerScope)
        }.also { it.primaryPlaylistFetches = primaryFetches }
    }

    private suspend fun TestScope.runCapture(primary: List<String>, backup: List<String>, profile: Profile): ReplayPlayer.Metrics {
        var index = 0
        val origin = testScheduler.currentTime
        val clock = { OPEN_MS + testScheduler.currentTime - origin }
        val http = mockClient { request ->
            val url = request.url.toString()
            when {
                request.url.host == "gql.twitch.tv" -> respond(tokenJson("backup"), HttpStatusCode.OK, JSON)
                request.url.host == "usher.ttvnw.net" -> respond(
                    "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=8000000,RESOLUTION=1920x1080,VIDEO=\"chunked\",FRAME-RATE=60.000\n${mediaUrl("backup", "1920x1080")}\n",
                    HttpStatusCode.OK,
                )
                "/backup/" in url -> backup.getOrNull(index)?.let { respond(it, HttpStatusCode.OK) } ?: respond("", HttpStatusCode.NotFound)
                else -> {
                    val body = primary.getOrNull(index) ?: primary.last()
                    index = (index + 1).coerceAtMost(primary.size)
                    respond(body, HttpStatusCode.OK)
                }
            }
        }
        val duration = primary.size * SyntheticPodGenerator.SLOT_MS
        // Every primary request reads the next captured file, so the gate must not fetch any of its own.
        return drive(http, clock, mediaUrl("primary", "1920x1080"), duration, profile) { scope -> newCleaner(http, clock, profile, scope, gateFetches = false) }
    }

    private fun newCleaner(http: HttpClient, clock: () -> Long, profile: Profile, scope: CoroutineScope, gateFetches: Boolean = true): MediaPlaylistCleaner {
        val engine = AdBlockEngine(AdBlockConfig(), http)
        val resolver = BackupStreamResolver(http, StreamResolver(http, TwitchGqlClient(http)), scope = scope)
        return MediaPlaylistCleaner(
            adBlockEngine = engine,
            backupStreamResolver = resolver,
            httpClient = http,
            nowMs = clock,
            holdEmptyWindows = profile.holdEmptyWindows,
            lowLatency = { profile.lowLatency },
            prefetchGate = if (profile.gatePrefetch) PrefetchGate(GATE_ROUTE) else null,
            promotedPollMs = if (gateFetches) MediaPlaylistCleaner.DEFAULT_PROMOTED_POLL_MS else Long.MAX_VALUE,
        )
    }

    /** The player's refresh loop: fetch the primary variant every 2 s, clean it, load it. */
    private suspend fun TestScope.drive(
        http: HttpClient,
        clock: () -> Long,
        primaryUrl: String,
        durationMs: Long,
        profile: Profile,
        traceName: String = "",
        makeCleaner: (CoroutineScope) -> MediaPlaylistCleaner,
    ): ReplayPlayer.Metrics {
        val cleaner = makeCleaner(backgroundScope)
        val trace = System.getProperty("puretv.replayTrace")?.let { it == traceName } == true
        val player = ReplayPlayer(clock(), GATE_ROUTE.takeIf { cleaner.prefetchGate != null })
        // The player fetches segments one at a time, in order: a gated one is
        // asked for once it is next, and answered when the gate decides.
        fun fetchGated() {
            val (sequence, hint) = player.nextGatedRequest() ?: return
            backgroundScope.launch {
                val served = cleaner.awaitPromoted(hint, primaryUrl)
                player.resolveGated(sequence, served, clock())
                fetchGated()
            }
        }
        val end = clock() + durationMs
        while (clock() < end) {
            val startedAt = clock()
            val response = http.get(primaryUrl)
            val raw = response.bodyAsText()
            if (response.status.isSuccess()) {
                val t0 = System.nanoTime()
                val cleaned = cleaner.clean(
                    variantUrl = primaryUrl,
                    raw = raw,
                    channelLogin = CHANNEL,
                    quality = PRIMARY_QUALITY,
                    singleRendition = profile.singleRendition,
                )
                player.metrics.refreshNanos += System.nanoTime() - t0
                if (trace) println("replay trace t=${clock() - OPEN_MS} strategy=${cleaned.strategy} backup=${cleaned.backupPlayerType}\n--- raw\n$raw\n--- served\n${cleaned.content}")
                player.load(cleaned.content, clock())
                fetchGated()
            } else if (profile.failover && response.status.value in 400..499) {
                cleaner.failover(primaryUrl, CHANNEL, PRIMARY_QUALITY, profile.singleRendition)
                    ?.let { player.load(it.content, clock()); fetchGated() }
            }
            val next = startedAt + SyntheticPodGenerator.SLOT_MS
            if (clock() < next) delay(next - clock()) else player.advanceTo(clock())
        }
        player.finish(clock())
        return player.metrics
    }

    private fun TestScope.mockClient(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): HttpClient {
        // On the test scheduler, so request latency is virtual and timeouts in
        // the code under test fire exactly when the scenario says they should.
        val config = MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler(handler)
        }
        return HttpClient(MockEngine(config))
    }

    private suspend fun MockRequestHandleScope.serve(world: SyntheticPodGenerator, request: HttpRequestData, nowMs: Long): HttpResponseData {
        val host = request.url.host
        return when {
            host == "gql.twitch.tv" -> {
                val body = (request.body as TextContent).text
                val playerType = Regex("\"playerType\":\"([^\"]+)\"").find(body)?.groupValues?.get(1).orEmpty()
                val spec = world.spec(playerType) ?: SessionSpec(playerType)
                delay(spec.mintDelayMs)
                if (spec.mintFails) respond("""{"errors":[{"message":"service error"}]}""", HttpStatusCode.OK, JSON)
                else respond(tokenJson(playerType), HttpStatusCode.OK, JSON)
            }
            host == "usher.ttvnw.net" -> {
                val token = request.url.parameters["token"].orEmpty()
                val playerType = Regex("\"player_type\":\"([^\"]+)\"").find(token)?.groupValues?.get(1).orEmpty()
                val spec = world.spec(playerType) ?: return respond("[]", HttpStatusCode.Forbidden)
                delay(spec.masterDelayMs)
                respond(world.masterPlaylist(playerType) { mediaUrl(playerType, it) }, HttpStatusCode.OK)
            }
            host.startsWith("video-weaver.") -> {
                val playerType = request.url.segments.getOrNull(2).orEmpty()
                val spec = world.spec(playerType) ?: return respond("", HttpStatusCode.NotFound)
                delay(spec.mediaDelayMs + spec.mediaStallMs(nowMs))
                val status = spec.mediaStatus(nowMs)
                if (status != 200) respond("""[{"error":"synthetic $status"}]""", HttpStatusCode.fromValue(status))
                else respond(world.mediaPlaylist(playerType, nowMs + spec.mediaDelayMs), HttpStatusCode.OK)
            }
            else -> respond("", HttpStatusCode.NotFound)
        }
    }

    // ---- Scenarios ----

    private fun scenarios(): List<Scenario> = listOf(
        Scenario("clean", "No ads anywhere.", 120_000) { roles -> everyType(roles) { SessionSpec(it) } },
        Scenario("preroll_backup_clean", "30.235 s pre-roll on the primary, every backup clean.", 90_000) { roles ->
            everyType(roles) { type -> SessionSpec(type, pods = if (type == roles.primary) listOf(SyntheticPodGenerator.preroll(OPEN_MS)) else emptyList()) }
        },
        Scenario("preroll_no_clean_backup", "Pre-roll on every session, so nothing can be swapped in.", 90_000) { roles ->
            everyType(roles) { type -> SessionSpec(type, pods = listOf(SyntheticPodGenerator.preroll(OPEN_MS))) }
        },
        Scenario("preroll_unknown_titles", "Pre-roll titled with unrelated numeric ids, every session.", 90_000) { roles ->
            everyType(roles) { type -> SessionSpec(type, pods = listOf(SyntheticPodGenerator.preroll(OPEN_MS, TitleStyle.UNKNOWN_ID))) }
        },
        Scenario("midroll_backup_clean", "Three-spot mid-roll on the primary; backups clean and 2 s behind.", 240_000) { roles ->
            everyType(roles) { type ->
                if (type == roles.primary) SessionSpec(type, pods = listOf(midroll(60_000, 3)))
                else SessionSpec(type, edgeLagMs = 2_000)
            }
        },
        Scenario("midroll_backup_lags_4s", "Mid-roll on the primary; backups 4 s behind with skewed labels.", 240_000) { roles ->
            everyType(roles) { type ->
                if (type == roles.primary) SessionSpec(type, pods = listOf(midroll(60_000, 2)))
                else SessionSpec(type, edgeLagMs = 4_000, labelSkewSeconds = 0.235)
            }
        },
        Scenario("midroll_no_backup", "Two-spot mid-roll on every session.", 200_000) { roles ->
            everyType(roles) { type -> SessionSpec(type, pods = listOf(midroll(60_000, 2))) }
        },
        Scenario("midroll_daterange_scrolls_out", "Mid-roll whose DATERANGE leaves with its first segment; bare-id titles; no clean backup.", 200_000) { roles ->
            everyType(roles) { type -> SessionSpec(type, pods = listOf(midroll(60_000, 2, TitleStyle.BARE_ID, DateRangeStyle.SCROLLS_OUT))) }
        },
        Scenario("midroll_titles_only", "Mid-roll with no DATERANGE at all, unknown-id titles; no clean backup.", 200_000) { roles ->
            everyType(roles) { type -> SessionSpec(type, pods = listOf(midroll(60_000, 1, TitleStyle.UNKNOWN_ID, DateRangeStyle.NONE))) }
        },
        Scenario("midroll_renamed_class", "Mid-roll whose DATERANGE class is renamed inside the ad family; unrelated numeric titles; no clean backup.", 200_000) { roles ->
            everyType(roles) { type -> SessionSpec(type, pods = listOf(Pod(OPEN_MS + 60_000, listOf(30.235, 15.0), TitleStyle.UNKNOWN_ID, DateRangeStyle.REPEATED, "twitch-ad-break"))) }
        },
        Scenario("long_pod_no_backup", "Five-spot, 2.5 minute mid-roll on every session: nothing clean to show for the whole pod.", 300_000) { roles ->
            everyType(roles) { type -> SessionSpec(type, pods = listOf(midroll(40_000, 5))) }
        },
        Scenario("six_spot_midroll", "Six-spot mid-roll on the primary; backups clean.", 300_000) { roles ->
            everyType(roles) { type -> SessionSpec(type, pods = if (type == roles.primary) listOf(midroll(40_000, 6)) else emptyList()) }
        },
        Scenario("slow_first_backup_mint", "Pre-roll on the primary; the first backup's token mint takes 5 s, the second is clean and quick.", 90_000) { roles ->
            everyType(roles) { type ->
                when (type) {
                    roles.primary -> SessionSpec(type, pods = listOf(SyntheticPodGenerator.preroll(OPEN_MS)))
                    roles.backups.first() -> SessionSpec(type, mintDelayMs = 5_000)
                    else -> SessionSpec(type)
                }
            }
        },
        Scenario("backup_media_hangs", "Mid-roll on the primary; the first backup's media requests hang for 20 s; the second is clean.", 200_000) { roles ->
            everyType(roles) { type ->
                when (type) {
                    roles.primary -> SessionSpec(type, pods = listOf(midroll(60_000, 2)))
                    roles.backups.first() -> SessionSpec(type, mediaStallMs = { 20_000 })
                    else -> SessionSpec(type)
                }
            }
        },
        Scenario("backup_flaky_403", "Mid-roll on the primary; backups answer 403 on every third media request.", 200_000) { roles ->
            var n = 0
            everyType(roles) { type ->
                if (type == roles.primary) SessionSpec(type, pods = listOf(midroll(60_000, 2)))
                else SessionSpec(type, mediaStatus = { if (++n % 3 == 0) 403 else 200 })
            }
        },
        Scenario("backup_gets_its_own_ad", "Long mid-roll on the primary; the first backup starts its own pod halfway; the second stays clean.", 240_000) { roles ->
            everyType(roles) { type ->
                when (type) {
                    roles.primary -> SessionSpec(type, pods = listOf(midroll(60_000, 3)))
                    roles.backups.first() -> SessionSpec(type, pods = listOf(midroll(100_000, 1)), edgeLagMs = 2_000)
                    else -> SessionSpec(type, edgeLagMs = 4_000)
                }
            }
        },
        Scenario(
            "primary_session_expires",
            "The primary's media playlist answers 403 from 60 s on; backups clean. Desktop only (the phone and TV players restart).",
            150_000,
            profiles = setOf("desktop"),
        ) { roles ->
            everyType(roles) { type ->
                if (type == roles.primary) SessionSpec(type, mediaStatus = { if (it >= OPEN_MS + 60_000) 403 else 200 })
                else SessionSpec(type, edgeLagMs = 2_000)
            }
        },
        longSession(),
    )

    /**
     * Stream entries weighted by how often each player type had a pre-roll at
     * entry in the probe (1,005 signed-out entries). Of the 28 entries where any
     * of embed, frontpage or popout had an ad: 12 all three, 2 frontpage and
     * popout, 9 embed and popout, 2 embed alone, 3 popout alone (frontpage never
     * without popout). `site` had one whenever any of them did, and in about
     * half of the rest.
     */
    private fun mixes(): List<Mix> {
        fun entry(name: String, dirty: Set<String>) = Scenario("entry_$name", "", 70_000) { roles ->
            val types = (roles.backups + roles.primary + ALL_TYPES).distinct()
            types.associateWith { type ->
                val ad = type in dirty || (dirty.isNotEmpty() && type in DIRTY_WITH_ANY)
                SessionSpec(type, pods = if (ad) listOf(SyntheticPodGenerator.preroll(OPEN_MS)) else emptyList(), maxHeight = MAX_HEIGHT[type] ?: 1080)
            }
        }
        return listOf(
            Mix(
                "entry_mix",
                "Per 1,005 stream entries, pre-roll odds per player type from the probe.",
                70_000,
                listOf(
                    977 to entry("clean", emptySet()),
                    12 to entry("efp", setOf("embed", "frontpage", "popout")),
                    2 to entry("fp", setOf("frontpage", "popout")),
                    9 to entry("ep", setOf("embed", "popout")),
                    2 to entry("e", setOf("embed")),
                    3 to entry("p", setOf("popout")),
                ),
            ),
        )
    }

    /**
     * Two hours, mid-roll pods placed per player type at five times the probe's
     * hourly rate (so a short run still sees them): popout four 45 s pods,
     * frontpage sharing three of them, embed none, site five 151 s pods.
     */
    private fun longSession() = Scenario("long_session", "Two hours of per-type mid-rolls (popout/frontpage correlated, embed rare, site often).", 7_200_000) { roles ->
        val popout = listOf(10, 35, 70, 100).map { midroll(it * 60_000L, 0, spots = listOf(30.235, 15.0)) }
        val frontpage = popout.take(3)
        val site = listOf(5, 30, 55, 80, 105).map { midroll(it * 60_000L, 5) }
        (roles.backups + roles.primary + ALL_TYPES).distinct().associateWith { type ->
            val pods = when (type) {
                "popout", "thunderdome", "autoplay", "picture-by-picture" -> popout
                "frontpage" -> frontpage
                "site" -> site
                else -> emptyList()
            }
            SessionSpec(type, pods = pods, edgeLagMs = if (type == roles.primary) 0 else 2_000, maxHeight = MAX_HEIGHT[type] ?: 1080)
        }
    }

    private fun everyType(roles: Roles, spec: (String) -> SessionSpec): Map<String, SessionSpec> =
        (roles.backups + roles.primary + ALL_TYPES).distinct().associateWith(spec)

    private fun midroll(
        afterOpenMs: Long,
        spotCount: Int,
        titles: TitleStyle = TitleStyle.AMAZON,
        dateRange: DateRangeStyle = DateRangeStyle.REPEATED,
        spots: List<Double> = List(spotCount) { if (it == 0) 30.235 else if (it % 2 == 1) 15.0 else 30.0 },
    ) = Pod(OPEN_MS + afterOpenMs, spots, titles, dateRange)

    // ---- Reporting ----

    private fun ReplayPlayer.Metrics.toMap(): Map<String, Double> = linkedMapOf(
        "ad_segments_leaked" to adSegmentsLeaked.toDouble(),
        "content_segments_dropped" to contentSegmentsDropped.toDouble(),
        "content_repeats" to contentRepeats.toDouble(),
        "empty_playlists" to emptyPlaylists.toDouble(),
        "malformed_playlists" to malformedPlaylists.toDouble(),
        "backward_sequence_moves" to backwardSequenceMoves.toDouble(),
        "discontinuities" to discontinuities.toDouble(),
        "source_switches" to sourceSwitches.toDouble(),
        "unmarked_source_switches" to unmarkedSourceSwitches.toDouble(),
        "longest_stall_ms" to longestStallMs.toDouble(),
        "stalled_ms" to stalledMs.toDouble(),
        "time_to_first_content_ms" to (timeToFirstContentMs ?: -1L).toDouble(),
        "mean_live_latency_ms" to if (contentSegmentsPlayed == 0) 0.0 else liveLatencyMsSum.toDouble() / contentSegmentsPlayed,
        "refreshes" to refreshes.toDouble(),
        "ms_per_refresh" to if (refreshes == 0) 0.0 else refreshNanos / 1e6 / refreshes,
        "gated_segments_refused" to gatedSegmentsRefused.toDouble(),
        "primary_playlist_fetches" to primaryPlaylistFetches.toDouble(),
    ).also { map -> malformedReasons.forEach { (reason, n) -> map["malformed: $reason"] = n.toDouble() } }

    /** Sums scale by weight; the worst stall and first-content time are maxima; ms per refresh and latency are means. */
    private fun weighted(parts: List<Pair<Int, Map<String, Double>>>): Map<String, Double> {
        val total = parts.sumOf { it.first }.toDouble()
        val keys = parts.flatMap { it.second.keys }.distinct()
        return keys.associateWith { key ->
            when (key) {
                "longest_stall_ms", "time_to_first_content_ms" -> parts.maxOf { it.second[key] ?: 0.0 }
                "ms_per_refresh", "mean_live_latency_ms" -> parts.sumOf { (w, m) -> w * (m[key] ?: 0.0) } / total
                else -> parts.sumOf { (w, m) -> w * (m[key] ?: 0.0) }
            }
        }
    }

    private fun writeReport(results: Map<String, Map<String, Double>>, suffix: String = "") {
        val label = System.getProperty("puretv.replayLabel")?.takeIf { it.isNotBlank() } ?: "summary"
        val dir = File("build/reports/adblock-replay").apply { mkdirs() }
        val json = buildString {
            appendLine("{")
            appendLine("  \"primary\": \"${StreamResolver.PRIMARY_PLAYER_TYPE}\",")
            appendLine("  \"backups\": [${BackupStreamResolver.DEFAULT_BACKUP_PLAYER_TYPES.joinToString { "\"$it\"" }}],")
            appendLine("  \"runs\": {")
            results.entries.forEachIndexed { i, (name, metrics) ->
                append("    \"$name\": {")
                append(metrics.entries.joinToString(", ") { (k, v) -> "\"$k\": ${number(v)}" })
                appendLine(if (i == results.size - 1) "}" else "},")
            }
            appendLine("  }")
            appendLine("}")
        }
        File(dir, "$label$suffix.json").writeText(json)
    }

    private fun printTable(results: Map<String, Map<String, Double>>) {
        val columns = listOf(
            "ad_segments_leaked", "content_segments_dropped", "empty_playlists", "malformed_playlists",
            "backward_sequence_moves", "discontinuities", "unmarked_source_switches", "source_switches",
            "longest_stall_ms", "stalled_ms", "time_to_first_content_ms", "mean_live_latency_ms", "ms_per_refresh",
            "gated_segments_refused", "primary_playlist_fetches",
        )
        println("replay " + columns.joinToString(" | "))
        for ((name, m) in results) println("replay $name: " + columns.joinToString(" | ") { number(m[it] ?: 0.0) })
    }

    private fun number(v: Double): String =
        if (v == kotlin.math.floor(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString() else "%.3f".format(v)

    // ---- Gates ----

    private fun checkGates(results: Map<String, Map<String, Double>>) {
        val failures = mutableListOf<String>()
        val open = mutableListOf<String>()
        val passing = mutableSetOf<String>()
        fun gate(run: String, metric: String, max: Double) {
            val value = results[run]?.get(metric) ?: return
            val key = "$run:$metric"
            when {
                value <= max -> passing += key
                key in KNOWN_GAPS -> open += "$key = ${number(value)}"
                else -> failures += "$key = ${number(value)} (max ${number(max)})"
            }
        }
        for (run in results.keys) {
            gate(run, "malformed_playlists", 0.0)
            gate(run, "ad_segments_leaked", 0.0)
            gate(run, "backward_sequence_moves", 0.0)
            gate(run, "content_repeats", 0.0)
            gate(run, "unmarked_source_switches", 0.0)
            // A pod longer than one hold ends the hold with an empty playlist, by design: the player has nothing it may show.
            if (!run.startsWith("long_pod_no_backup/")) gate(run, "empty_playlists", 0.0)
        }
        for (profile in PROFILES.map { it.name }) {
            // Nothing to do on a clean stream: no switches, stalls or drops.
            for (metric in listOf("source_switches", "longest_stall_ms", "content_segments_dropped", "discontinuities")) {
                gate("clean/$profile", metric, 0.0)
            }
            // Nothing clean to show: the picture waits out the pod and no longer (the pod is 120.2 s, the renamed-class one 45.2 s).
            gate("long_pod_no_backup/$profile", "longest_stall_ms", 127_000.0)
            gate("midroll_renamed_class/$profile", "longest_stall_ms", 52_000.0)
            // With a clean, quick backup available the picture never waits on the ad.
            for (scenario in listOf("preroll_backup_clean", "slow_first_backup_mint")) {
                gate("$scenario/$profile", "time_to_first_content_ms", 5_000.0)
            }
            for (scenario in listOf("midroll_backup_clean", "six_spot_midroll", "backup_media_hangs", "primary_session_expires")) {
                gate("$scenario/$profile", "longest_stall_ms", 6_000.0)
                gate("$scenario/$profile", "content_segments_dropped", 2.0)
            }
        }
        if (open.isNotEmpty()) println("replay known gaps still open:\n  " + open.joinToString("\n  "))
        val closed = KNOWN_GAPS.filter { it in passing }
        if (closed.isNotEmpty()) println("replay known gaps now closed (delete them from KNOWN_GAPS):\n  " + closed.joinToString("\n  "))
        if (failures.isNotEmpty()) fail("replay gates failed:\n  " + failures.joinToString("\n  "))
    }

    private companion object {
        const val OPEN_MS = 3_600_000L
        const val CHANNEL = "somechannel"
        const val GATE_ROUTE = "http://127.0.0.1:7979/prefetch"
        val PRIMARY_QUALITY = MediaPlaylistCleaner.VariantQuality("1920x1080", 60.0)
        val JSON = headersOf(HttpHeaders.ContentType, "application/json")

        val PROFILES = listOf(
            // LocalStreamProxy: VLC/mpv, low latency on, one rendition, promoted hints held by its prefetch gate.
            Profile(
                "desktop", holdEmptyWindows = true, lowLatency = true, singleRendition = true, failover = true,
                // -Dpuretv.replayGate=off replays the hints ungated, for comparison.
                gatePrefetch = System.getProperty("puretv.replayGate") != "off",
            ),
            // Phone and TV: ExoPlayer, automatic quality.
            Profile("exoplayer", holdEmptyWindows = true, lowLatency = false, singleRendition = false, failover = false),
        )

        val ALL_TYPES = listOf("site", "embed", "frontpage", "popout", "thunderdome", "autoplay", "picture-by-picture")
        val DIRTY_WITH_ANY = setOf("site", "thunderdome", "autoplay", "picture-by-picture")
        val MAX_HEIGHT = mapOf("thunderdome" to 480, "autoplay" to 360, "picture-by-picture" to 360)

        /**
         * Scenario/metric pairs the current code is known to fail, each to be
         * deleted by the change that fixes it.
         *
         * The desktop mid-roll with a clean backup waits 6.1 s for content
         * (limit 6 s). The two prefetch hints promoted just before the pod are
         * its first segments; the prefetch gate now refuses them, where they
         * used to play as 4 s of ad, and the backup is 2 s behind, so its
         * content for those slots comes after the player has moved past them.
         */
        val KNOWN_GAPS: Set<String> = gaps(
            "longest_stall_ms" to "midroll_backup_clean/desktop",
        )

        private fun gaps(vararg byMetric: Pair<String, String>): Set<String> =
            byMetric.flatMap { (metric, runs) -> runs.split(' ').filter { it.isNotBlank() }.map { "$it:$metric" } }.toSet()

        fun mediaUrl(playerType: String, resolution: String) =
            "https://video-weaver.synthetic.hls.ttvnw.net/v1/playlist/$playerType/$resolution.m3u8"

        fun tokenJson(playerType: String) =
            """{"data":{"streamPlaybackAccessToken":{"value":"{\"player_type\":\"$playerType\"}","signature":"sig"}}}"""
    }
}
