package com.puretv.twitch.core.adblock.soak

import com.puretv.twitch.core.adblock.AdBlockConfig
import com.puretv.twitch.core.adblock.AdBlockEngine
import com.puretv.twitch.core.adblock.AdBreakCapture
import com.puretv.twitch.core.adblock.BackupStreamResolver
import com.puretv.twitch.core.adblock.MediaPlaylistCleaner
import com.puretv.twitch.core.di.buildKtorClient
import com.puretv.twitch.core.stream.HlsMasterParser
import com.puretv.twitch.core.stream.PlayerTypeOrder
import com.puretv.twitch.core.stream.StreamResolver
import com.puretv.twitch.core.stream.TwitchGqlClient
import com.puretv.twitch.core.stream.TwitchGqlDirectoryClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test

/**
 * A live soak of the ad blocker: NOT part of the normal test run. It does nothing unless
 * the `puretv.soak` system property is set, because it talks to Twitch.
 *
 *     ./gradlew :core:desktopTest --tests "*LiveSoakTest*" -Dpuretv.soak=1 \
 *         -Dpuretv.soakMinutes=45 -Dpuretv.soakChannels=8 -Dpuretv.soakEntries=120
 *
 * It does what the desktop app does, signed out: mints a playback token for the primary
 * player type, reads the master playlist, picks the top rendition, and refreshes its media
 * playlist every two seconds through the same [MediaPlaylistCleaner] the desktop proxy
 * uses (backups, strip, hold). What the player would be given is played by a small live
 * player model, and checked against an ad oracle that does not use the cleaner's own
 * rules (see [Oracle]). Sessions are reopened every [SESSION_MINUTES] so pre-rolls show up.
 *
 * With `puretv.soakEntries`, it also opens that many short entries spread over the top
 * channels for every player type in [ENTRY_TYPES] and records whether the first window
 * carried an ad: the player-type evidence in PlayerTypeOrder, refreshed.
 *
 * During an ad break the blocker could not fill, it also asks the capped player types
 * once whether they are clean at that moment: the evidence for a low-resolution bridge.
 *
 * Request rate: one media playlist every two seconds per channel (what one viewer's
 * player does), a token per session, and entries spaced [ENTRY_SPACING_MS] apart.
 * Nothing about any account is used or sent. Results go to `build/reports/adblock-soak`,
 * with every URL cut down by [AdBreakCapture.redact].
 */
class LiveSoakTest {
    private val enabled = System.getProperty("puretv.soak") != null
    private fun prop(name: String, default: Int) = System.getProperty(name)?.toIntOrNull() ?: default

    @Test
    fun soak() {
        if (!enabled) return
        val minutes = prop("puretv.soakMinutes", 30)
        val channelCount = prop("puretv.soakChannels", 6)
        val entries = prop("puretv.soakEntries", 0)
        // Setups to compare, given round-robin to the channels: "primary>backup,backup",
        // separated by ';'. The default is what the apps ship. `puretv.soakStress` adds an
        // ad-heavy primary on every other channel, so the blocker meets many more breaks.
        val shipped = PlayerTypeOrder.PRIMARY + ">" + PlayerTypeOrder.BACKUPS.joinToString(",")
        val configs = (System.getProperty("puretv.soakConfigs")
            ?: if (System.getProperty("puretv.soakStress") != null) "$shipped;site>${PlayerTypeOrder.BACKUPS.joinToString(",")}" else shipped)
            .split(';').map { it.trim() }.filter { it.isNotEmpty() }
        val out = File(System.getProperty("puretv.soakOut") ?: "build/reports/adblock-soak").apply { mkdirs() }
        val http = buildKtorClient(OkHttp.create())
        val report = Report(out)
        val reports = configs.associateWith { Report(File(out, it.replace('>', '_').replace(',', '+')).apply { mkdirs() }) }
        runBlocking(Dispatchers.IO) {
            val directory = TwitchGqlDirectoryClient(http)
            val top = directory.topStreams(60).map { it.userLogin.lowercase() }.distinct()
            report.log("top channels: ${top.size}")
            // Named channels first (a channel known to run commercials, say), then the top ones.
            val named = System.getProperty("puretv.soakChannelList")?.split(",")?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() }.orEmpty()
            val watched = (named + top).distinct().take(maxOf(channelCount, named.size))
            val gql = TwitchGqlClient(http)
            val resolver = StreamResolver(http, gql)
            // One backup resolver and cleaner per setup, as one app would have.
            val cleaners = configs.associateWith { config ->
                val backupTypes = config.substringAfter('>', "").split(',').filter { it.isNotBlank() }
                MediaPlaylistCleaner(
                    adBlockEngine = AdBlockEngine(AdBlockConfig(), http),
                    backupStreamResolver = BackupStreamResolver(http, resolver, backupTypes),
                    httpClient = http,
                    nowMs = System::currentTimeMillis,
                    holdEmptyWindows = true,
                    lowLatency = { true },
                )
            }
            val endAt = System.currentTimeMillis() + minutes * 60_000L
            val jobs = watched.mapIndexed { i, login ->
                val config = configs[i % configs.size]
                report.log("$login: $config")
                launch {
                    delay(i * 1_500L) // stagger the first mints
                    Channel(login, config.substringBefore('>'), http, resolver, cleaners.getValue(config), reports.getValue(config), endAt).run()
                }
            }
            report.log("soaking ${watched.size} channels for $minutes min")
            if (entries > 0) launch { entryProbe(top, entries, http, resolver, report) }
            jobs.forEach { it.join() }
        }
        reports.forEach { (config, r) -> r.finish("setup $config") }
        report.finish("entries", "entries.txt")
        File(out, "summary.txt").writeText(
            (reports.map { (config, r) -> "### $config\n" + File(r.out, "summary.txt").readText() } +
                ("### entry probe\n" + File(out, "entries.txt").readText())).joinToString("\n"),
        )
        http.close()
    }

    // ---- Long sessions ---------------------------------------------------------------

    private class Channel(
        val login: String,
        val primary: String,
        val http: HttpClient,
        val resolver: StreamResolver,
        val cleaner: MediaPlaylistCleaner,
        val report: Report,
        val endAt: Long,
    ) {
        suspend fun run() {
            while (System.currentTimeMillis() < endAt) {
                val ok = runCatching { session() }.onFailure { report.log("$login session error: ${it.message?.take(160)}") }
                if (ok.isFailure) delay(10_000)
            }
        }

        private suspend fun session() {
            val master = resolver.resolveMasterPlaylist(login, null, primary)
            val variant = master.variants
                .filter { it.resolution.isNotBlank() && it.resolution.contains('x') }
                .maxWithOrNull(compareBy({ pixels(it.resolution) }, { it.frameRate }))
                ?: run { report.log("$login: no video variant"); delay(30_000); return }
            val quality = MediaPlaylistCleaner.VariantQuality(variant.resolution, variant.frameRate)
            report.log("$login: ${variant.resolution}@${variant.frameRate}")
            val stats = report.sessionOpened(login)
            val player = LivePlayer()
            val sessionEnd = minOf(endAt, System.currentTimeMillis() + SESSION_MINUTES * 60_000L)
            var first = true
            var pod: Pod? = null
            var failures = 0
            while (System.currentTimeMillis() < sessionEnd) {
                val started = System.currentTimeMillis()
                val raw = fetch(variant.url)
                if (raw == null) {
                    if (++failures >= 3) {
                        val failover = cleaner.failover(variant.url, login, quality)
                        if (failover == null) { report.log("$login: variant gone, reopening"); break }
                        player.load(failover.content, System.currentTimeMillis())
                        failures = 0
                    }
                    delay(2_000)
                    continue
                }
                failures = 0
                val upstreamAd = Oracle.windowHasAd(raw)
                val result = cleaner.clean(variant.url, raw, login, quality)
                val now = System.currentTimeMillis()
                player.advanceTo(now)
                val leaked = Oracle.servedAdSegments(result.content, raw)
                player.load(result.content, now)
                report.refresh(stats, raw, result, leaked, first, upstreamAd)
                Oracle.unusual(raw)?.let { report.unusual(login, it, raw) }
                // Pod bookkeeping: from the first window that shows an ad to the first clean one.
                if (upstreamAd && pod == null) {
                    pod = Pod("$login@$primary", now, first, player.stalledMs, player.started)
                    report.saveSample(pod, "first-upstream", raw, result.content)
                }
                pod?.let { p ->
                    p.refreshes++
                    p.strategies.merge(Report.label(result), 1, Int::plus)
                    p.trace.append(Report.letter(result))
                    p.heldMs += result.heldMs
                    p.leaked += leaked.size
                    if (leaked.isNotEmpty()) report.saveSample(p, "leak-${p.refreshes}", raw, result.content)
                    // Nothing clean to switch to: is a capped type clean right now? (bridge evidence)
                    if (!p.cappedProbed && (result.strategy == MediaPlaylistCleaner.Strategy.STRIP || result.heldMs > 0)) {
                        p.cappedProbed = true
                        p.capped = probeCapped(login, quality)
                        report.saveSample(p, "fill-failed", raw, result.content)
                    }
                    if (!upstreamAd) {
                        p.endedAt = now
                        p.stalledMs = player.stalledMs - p.stallAtStart
                        report.podEnded(p)
                        pod = null
                    }
                }
                first = false
                val elapsed = System.currentTimeMillis() - started
                delay((REFRESH_MS - elapsed).coerceAtLeast(200))
            }
            pod?.let { it.endedAt = System.currentTimeMillis(); it.stalledMs = player.stalledMs - it.stallAtStart; it.openEnded = true; report.podEnded(it) }
            player.advanceTo(System.currentTimeMillis())
            report.sessionClosed(stats, player)
        }

        /** Whether each capped type, and a fresh session of each full-quality type, is ad-free right now (one mint each). */
        private suspend fun probeCapped(login: String, quality: MediaPlaylistCleaner.VariantQuality): Map<String, String> =
            // The capped types (a low-resolution bridge), and fresh sessions of the full-quality
            // types, minted now rather than taken from the cache (a session opened mid-break).
            (PlayerTypeOrder.CAPPED + PlayerTypeOrder.PRIMARY + PlayerTypeOrder.BACKUPS).associateWith { type ->
                runCatching {
                    val m = resolver.resolveMasterPlaylist(login, null, type)
                    val v = m.variants.filter { it.resolution.contains('x') }
                        .maxByOrNull { pixels(it.resolution) } ?: return@runCatching "no video"
                    val body = fetch(v.url) ?: return@runCatching "fetch failed"
                    (if (Oracle.windowHasAd(body)) "AD" else "clean") + " ${v.resolution}"
                }.getOrElse { "error ${it.message?.take(60)}" }
            }

        private suspend fun fetch(url: String): String? = withTimeoutOrNull(5_000) {
            runCatching {
                val r = http.get(url)
                if (r.status.isSuccess()) r.bodyAsText().takeIf { it.trimStart().startsWith("#EXTM3U") } else null
            }.getOrNull()
        }
    }

    // ---- Entries: pre-roll odds per player type -------------------------------------

    private suspend fun entryProbe(top: List<String>, count: Int, http: HttpClient, resolver: StreamResolver, report: Report) {
        val pool = top.take(40)
        for (i in 0 until count) {
            val login = pool[i % pool.size]
            for (type in ENTRY_TYPES) {
                val outcome = runCatching {
                    val m = resolver.resolveMasterPlaylist(login, null, type)
                    val video = m.variants.filter { it.resolution.contains('x') }
                    val v = video.maxByOrNull { pixels(it.resolution) } ?: return@runCatching null
                    report.log("entry $i $type " + video.joinToString { "${it.resolution}@${it.frameRate}" })
                    val body = withTimeoutOrNull(5_000) { runCatching { http.get(v.url).bodyAsText() }.getOrNull() }
                        ?: return@runCatching null
                    Oracle.windowHasAd(body) to v.resolution
                }.getOrNull()
                report.entry(type, outcome)
                delay(ENTRY_SPACING_MS)
            }
        }
    }

    private class Pod(val login: String, val startedAt: Long, val atEntry: Boolean, val stallAtStart: Long, val playerStarted: Boolean) {
        var endedAt = 0L
        var refreshes = 0
        var heldMs = 0L
        var leaked = 0
        var stalledMs = 0L
        var openEnded = false
        var cappedProbed = false
        var capped: Map<String, String> = emptyMap()
        val strategies = LinkedHashMap<String, Int>()
        /** One letter per refresh: B backup, R rescued fresh session, S strip, H held empty, h held then filled, F failed, C clean. */
        val trace = StringBuilder()
        val id get() = "$login-$startedAt"
    }

    /**
     * What counts as an ad, decided without the cleaner's own rules, so the soak can
     * catch what those rules miss:
     *  - a `#EXT-X-DATERANGE` whose class or attributes mention an ad, or a CUE-OUT;
     *  - a segment whose `#EXTINF` title is anything but `live` (blank and our own
     *    promoted-hint title aside);
     *  - a segment whose program date falls inside an ad range of the same playlist.
     */
    object Oracle {
        private const val RANGE_TOLERANCE_MS = 100L
        private val AD_RANGE = Regex("""(?i)CLASS="[^"]*ad[^"]*"|X-TV-TWITCH-AD|stitched""")

        fun windowHasAd(playlist: String): Boolean = adSegmentUris(playlist).isNotEmpty() || adRanges(playlist).isNotEmpty() ||
            playlist.contains("#EXT-X-CUE-OUT")

        /** Segments of [playlist] the oracle calls ad. */
        fun adSegmentUris(playlist: String): Set<String> {
            val ranges = adRanges(playlist)
            val ads = HashSet<String>()
            var title: String? = null
            var pdt: Long? = null
            for (raw in playlist.lineSequence()) {
                val line = raw.trim()
                when {
                    line.startsWith("#EXT-X-PROGRAM-DATE-TIME:") -> pdt = iso(line.substringAfter(':'))
                    line.startsWith("#EXTINF:") -> title = line.substringAfter(',', "").trim()
                    line.isEmpty() || line.startsWith("#") -> Unit
                    else -> {
                        val t = title.orEmpty()
                        val titled = t.isNotEmpty() && !t.equals("live", true) && !t.equals("PROMOTED", true)
                        // Twitch rounds DURATION to the millisecond, so content right after an ad can
                        // start a hair before the range "ends": a tolerance keeps that from counting.
                        val inRange = pdt?.let { p -> ranges.any { (s, e) -> p >= s && p < e - RANGE_TOLERANCE_MS } } == true
                        if (titled || inRange) ads += line
                        title = null
                        pdt = null
                    }
                }
            }
            return ads
        }

        /** Ad DATERANGE intervals (start, end) in epoch ms; an open range runs for a minute. */
        fun adRanges(playlist: String): List<Pair<Long, Long>> =
            playlist.lineSequence().map { it.trim() }
                .filter { it.startsWith("#EXT-X-DATERANGE") && AD_RANGE.containsMatchIn(it) }
                .mapNotNull { line ->
                    val start = attr(line, "START-DATE")?.let(::iso) ?: return@mapNotNull null
                    val duration = attr(line, "DURATION")?.toDoubleOrNull()
                        ?: attr(line, "PLANNED-DURATION")?.toDoubleOrNull() ?: 60.0
                    start to start + (duration * 1000).toLong()
                }.toList()

        /** Ad segments that reached the player: oracle ads in what was served (or upstream ads served as they were). */
        fun servedAdSegments(served: String, upstream: String): Set<String> {
            val servedUris = segmentUris(served)
            return adSegmentUris(served) + (adSegmentUris(upstream) intersect servedUris)
        }

        fun segmentUris(playlist: String): Set<String> =
            playlist.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSet()

        /** Titles or range classes never seen in the known shapes, worth a look. Null when nothing is odd. */
        fun unusual(playlist: String): String? {
            val odd = LinkedHashSet<String>()
            for (raw in playlist.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("#EXTINF:")) {
                    val t = line.substringAfter(',', "").trim()
                    val known = t.isEmpty() || t.equals("live", true) || t.startsWith("Amazon", true) || '|' in t || t.all(Char::isDigit)
                    if (!known) odd += "title:$t"
                }
                if (line.startsWith("#EXT-X-DATERANGE")) {
                    val cls = attr(line, "CLASS").orEmpty()
                    if (cls !in KNOWN_CLASSES) odd += "class:$cls"
                }
                if (line.startsWith("#EXT-X-") && line.substringBefore(':') !in KNOWN_TAGS) odd += "tag:${line.substringBefore(':')}"
            }
            return odd.takeIf { it.isNotEmpty() }?.joinToString(", ")
        }

        private val KNOWN_CLASSES = setOf("timestamp", "twitch-session", "twitch-stream-source", "twitch-trigger",
            "twitch-stitched-ad", "twitch-ad-quartile", "twitch-assignment", "twitch-maf-ad", "twitch-ad-break")
        private val KNOWN_TAGS = setOf("#EXT-X-VERSION", "#EXT-X-TARGETDURATION", "#EXT-X-MEDIA-SEQUENCE",
            "#EXT-X-TWITCH-LIVE-SEQUENCE", "#EXT-X-TWITCH-ELAPSED-SECS", "#EXT-X-TWITCH-TOTAL-SECS", "#EXT-X-DATERANGE",
            "#EXT-X-PROGRAM-DATE-TIME", "#EXT-X-TWITCH-PREFETCH", "#EXT-X-DISCONTINUITY", "#EXT-X-START",
            "#EXT-X-DISCONTINUITY-SEQUENCE", "#EXT-X-CUE-OUT", "#EXT-X-CUE-IN", "#EXT-X-TWITCH-DISCONTINUITY")

        private fun attr(line: String, name: String): String? =
            Regex("""(?:^|[:,])$name=("([^"]*)"|[^,]*)""").find(line)?.let { m -> m.groupValues[2].ifEmpty { m.groupValues[1] } }

        private fun iso(text: String): Long? = runCatching { Instant.parse(text.trim()).toEpochMilli() }.getOrNull()
    }

    /**
     * A live HLS client, roughly as VLC or ExoPlayer: starts three segments from the end,
     * appends what is new by media sequence, and stalls when the buffer runs dry.
     */
    private class LivePlayer {
        var started = false
        var stalledMs = 0L
        var longestStallMs = 0L
        var emptyLoads = 0
        var startedAtMs: Long? = null
        private var openedAt: Long? = null
        private var clock = 0L
        private var buffer = 0.0
        private var lastSeq: Long? = null
        private var stallStart: Long? = null

        fun advanceTo(now: Long) {
            if (openedAt == null) { openedAt = now; clock = now }
            if (now <= clock) return
            if (started && stallStart == null) {
                val playable = (buffer * 1000).toLong()
                if (playable >= now - clock) buffer -= (now - clock) / 1000.0
                else { buffer = 0.0; stallStart = clock + playable }
            }
            clock = now
        }

        fun load(playlist: String, now: Long) {
            advanceTo(now)
            var seq = Regex("""#EXT-X-MEDIA-SEQUENCE:(\d+)""").find(playlist)?.groupValues?.get(1)?.toLong() ?: return
            val segs = ArrayList<Pair<Long, Double>>()
            var dur = 0.0
            for (raw in playlist.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("#EXTINF:")) dur = line.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() ?: 2.0
                else if (line.isNotEmpty() && !line.startsWith("#")) { segs += seq to dur; seq++ }
            }
            if (segs.isEmpty()) { emptyLoads++; return }
            val fresh = if (lastSeq == null) segs.takeLast(3) else segs.filter { it.first > lastSeq!! }
            if (fresh.isEmpty()) return
            lastSeq = fresh.last().first
            buffer += fresh.sumOf { it.second }
            if (!started) { started = true; startedAtMs = now }
            stallStart?.let { s -> val len = now - s; stalledMs += len; longestStallMs = maxOf(longestStallMs, len); stallStart = null }
        }
    }

    // ---- Report ------------------------------------------------------------------------

    private class Report(val out: File) {
        private val lock = Mutex()
        private val logFile = File(out, "soak.log").apply { writeText("") }
        val sessions = AtomicInteger()
        val preRolls = AtomicInteger()
        val refreshes = AtomicInteger()
        val adRefreshes = AtomicInteger()
        val backupRefreshes = AtomicInteger()
        val qualityFallbacks = AtomicInteger()
        val leakedSegments = AtomicInteger()
        val leakRefreshes = AtomicInteger()
        val strategies = ConcurrentHashMap<String, AtomicInteger>()
        val heldMs = AtomicLong()
        val pods = ArrayList<String>()
        val podStats = ArrayList<IntArray>() // [leaked, stalledMs, heldMs, refreshes, atEntry]
        val stalls = AtomicLong()
        val longestStall = AtomicLong()
        val startTimes = ArrayList<Long>()
        val unusual = ConcurrentHashMap<String, AtomicInteger>()
        val entries = ConcurrentHashMap<String, IntArray>() // type -> [entries, withAd, failed]
        val capped = ConcurrentHashMap<String, AtomicInteger>()

        class SessionStats(val login: String, val openedAt: Long)

        fun log(line: String) = synchronized(logFile) {
            val stamped = "${Instant.now()} $line"
            println(stamped)
            logFile.appendText(stamped + "\n")
        }

        fun sessionOpened(login: String): SessionStats { sessions.incrementAndGet(); return SessionStats(login, System.currentTimeMillis()) }

        fun refresh(s: SessionStats, raw: String, r: MediaPlaylistCleaner.Result, leaked: Set<String>, first: Boolean, upstreamAd: Boolean) {
            refreshes.incrementAndGet()
            if (r.strategy == MediaPlaylistCleaner.Strategy.BACKUP) backupRefreshes.incrementAndGet()
            if (r.qualityFallback) qualityFallbacks.incrementAndGet()
            if (upstreamAd) {
                adRefreshes.incrementAndGet()
                if (first) preRolls.incrementAndGet()
                strategies.computeIfAbsent(label(r)) { AtomicInteger() }.incrementAndGet()
            }
            heldMs.addAndGet(r.heldMs)
            if (leaked.isNotEmpty()) {
                leakRefreshes.incrementAndGet()
                leakedSegments.addAndGet(leaked.size)
                log("LEAK ${s.login}: ${leaked.size} ad segment(s) served, strategy ${label(r)}")
            }
        }

        fun unusual(login: String, what: String, raw: String) {
            for (item in what.split(", ")) {
                if (unusual.computeIfAbsent(item) { AtomicInteger() }.incrementAndGet() == 1) {
                    log("unusual in $login: $item")
                    runCatching { File(out, "unusual-${item.hashCode().toUInt()}.m3u8").writeText(AdBreakCapture.redact(raw)) }
                }
            }
        }

        fun podEnded(p: Pod) = synchronized(pods) {
            val line = "pod ${p.login} ${if (p.atEntry) "pre-roll" else "mid-roll"} " +
                "${(p.endedAt - p.startedAt) / 1000}s, ${p.refreshes} refreshes, ${p.strategies}, held ${p.heldMs / 1000}s, " +
                "player stalled ${p.stalledMs / 1000}s, leaked ${p.leaked}, trace ${p.trace}" + (if (p.openEnded) " (session ended mid-pod)" else "") +
                (if (p.capped.isNotEmpty()) ", capped now: ${p.capped}" else "")
            pods += line
            podStats += intArrayOf(p.leaked, p.stalledMs.toInt(), p.heldMs.toInt(), p.refreshes, if (p.atEntry) 1 else 0)
            p.capped.forEach { (type, v) -> capped.computeIfAbsent("$type ${v.substringBefore(' ')}") { AtomicInteger() }.incrementAndGet() }
            log(line)
        }

        fun sessionClosed(s: SessionStats, player: LivePlayer) {
            stalls.addAndGet(player.stalledMs)
            longestStall.accumulateAndGet(player.longestStallMs, ::maxOf)
            player.startedAtMs?.let { synchronized(startTimes) { startTimes += it - s.openedAt } }
        }

        fun entry(type: String, outcome: Pair<Boolean, String>?) {
            val e = entries.computeIfAbsent(type) { IntArray(3) }
            synchronized(e) {
                e[0]++
                when {
                    outcome == null -> e[2]++
                    outcome.first -> e[1]++
                }
            }
        }

        fun saveSample(p: Pod, name: String, upstream: String, served: String) {
            runCatching {
                val dir = File(out, "pods/${p.id}").apply { mkdirs() }
                File(dir, "$name-upstream.m3u8").writeText(AdBreakCapture.redact(upstream))
                File(dir, "$name-served.m3u8").writeText(AdBreakCapture.redact(served))
            }
        }

        fun finish(title: String, fileName: String = "summary.txt") {
            val podCount = podStats.size
            val cleanPods = podStats.count { it[0] == 0 }
            val text = buildString {
                appendLine("PureTV ad-block live soak, $title, ${Instant.now()}")
                appendLine("sessions ${sessions.get()}, refreshes ${refreshes.get()}, refreshes with an ad upstream ${adRefreshes.get()}")
                appendLine("pre-rolls at session start ${preRolls.get()} of ${sessions.get()} sessions")
                appendLine("ad pods $podCount, pods with zero leaked segments $cleanPods" +
                    (if (podCount > 0) " (${cleanPods * 100 / podCount}%)" else ""))
                appendLine("leaked ad segments ${leakedSegments.get()} in ${leakRefreshes.get()} refreshes")
                appendLine("strategies on ad refreshes: ${strategies.mapValues { it.value.get() }}")
                appendLine("backup refreshes ${backupRefreshes.get()}, quality fallbacks ${qualityFallbacks.get()}")
                appendLine("time held ${heldMs.get() / 1000}s; player stalled ${stalls.get() / 1000}s in all, longest ${longestStall.get() / 1000}s")
                if (podCount > 0) {
                    val stalled = podStats.map { it[1] / 1000 }.sorted()
                    appendLine("per-pod stall seconds: median ${stalled[stalled.size / 2]}, max ${stalled.last()}, pods stalled over 3 s: ${stalled.count { it > 3 }}")
                }
                synchronized(startTimes) {
                    if (startTimes.isNotEmpty()) {
                        val s = startTimes.sorted()
                        appendLine("time to first picture ms: median ${s[s.size / 2]}, max ${s.last()}")
                    }
                }
                if (entries.isNotEmpty()) {
                    appendLine("entries (ad in first window / entries, failures):")
                    entries.toSortedMap().forEach { (type, e) -> appendLine("  $type ${e[1]}/${e[0] - e[2]} (${e[2]} failed)") }
                }
                if (capped.isNotEmpty()) appendLine("capped types during unfilled breaks: ${capped.mapValues { it.value.get() }}")
                if (unusual.isNotEmpty()) appendLine("unusual playlist content: ${unusual.mapValues { it.value.get() }}")
                appendLine()
                pods.forEach { appendLine(it) }
            }
            File(out, fileName).writeText(text)
            log("\n" + text)
        }

        companion object {
            fun letter(r: MediaPlaylistCleaner.Result): Char = when {
                r.heldMs > 0 && MediaPlaylistCleaner.segmentCount(r.content) == 0 -> 'H'
                r.heldMs > 0 -> 'h'
                r.strategy == MediaPlaylistCleaner.Strategy.BACKUP -> if (r.backupPlayerType?.endsWith("*") == true) 'R' else 'B'
                r.strategy == MediaPlaylistCleaner.Strategy.STRIP -> 'S'
                r.strategy == MediaPlaylistCleaner.Strategy.FAILED -> 'F'
                else -> 'C'
            }

            fun label(r: MediaPlaylistCleaner.Result): String = when {
                r.heldMs > 0 && MediaPlaylistCleaner.segmentCount(r.content) == 0 -> "HOLD-EMPTY"
                r.heldMs > 0 -> "HOLD>${r.strategy}"
                r.strategy == MediaPlaylistCleaner.Strategy.BACKUP -> "BACKUP:${r.backupPlayerType}"
                else -> r.strategy.name
            }
        }
    }

    private companion object {
        const val REFRESH_MS = 2_000L
        val SESSION_MINUTES: Long = System.getProperty("puretv.soakSessionMinutes")?.toLongOrNull() ?: 10L
        const val ENTRY_SPACING_MS = 2_500L
        val ENTRY_TYPES = listOf(PlayerTypeOrder.PRIMARY) + PlayerTypeOrder.BACKUPS + "site"

        fun pixels(resolution: String): Long =
            resolution.split('x').let { (it.getOrNull(0)?.toLongOrNull() ?: 0) * (it.getOrNull(1)?.toLongOrNull() ?: 0) }
    }
}
