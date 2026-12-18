package com.puretv.twitch.core.adblock

import kotlin.concurrent.Volatile
import kotlin.jvm.Synchronized

/**
 * A local, opt-in record of what the ad blocker saw and served around recent ad
 * breaks, so a "black screen during an ad" report can be answered with the
 * playlists themselves instead of a description.
 *
 * It keeps a rolling window ([windowMs], default three minutes) of media-playlist
 * refreshes: the playlist as Twitch sent it, the one the player was given, which
 * strategy produced it, how long it was held, plus free-form [event]s from the
 * player layer (a stall-watchdog decision, say). Nothing is written or sent by
 * this class. [render] produces text with every signed URL reduced to its path
 * (see [redact]); the person decides whether to save or copy it.
 *
 * Off by default ([enabled]); while off, [record] and [event] return at once.
 * Persisting on a trigger (a long hold, a watchdog restart) is the host's job:
 * it sets [onTrigger] and writes [render] wherever it keeps files.
 */
class AdBreakCapture(
    private val nowMs: () -> Long,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    /** One media-playlist refresh. Playlists are stored already [redact]ed. */
    data class Refresh(
        val atMs: Long,
        val channel: String?,
        /** Which variant, as a short stable label (the URL's last path segment), never the URL. */
        val variant: String,
        val upstream: String,
        val served: String,
        /** `CLEAN`, `BACKUP:<type>`, `STRIP`, `HOLD` (held, still empty at the end), `HOLD>STRIP` (held, content came), `FAILED`. */
        val outcome: String,
        val heldMs: Long,
        val adSegmentsRemoved: Int,
        val verdict: AdVerdict,
        /** Segments left in what was served. Zero is a picture with nothing to play. */
        val servedSegments: Int,
    )

    data class Event(val atMs: Long, val channel: String?, val kind: String, val detail: String)

    @Volatile
    var enabled: Boolean = false

    /**
     * Called with a short reason when something worth saving happened: a hold past
     * [LONG_HOLD_MS] or an event the host marks with [trigger]. Runs on the calling
     * thread, which is a network thread, so it must hand work off.
     */
    @Volatile
    var onTrigger: ((reason: String) -> Unit)? = null

    private val refreshes = ArrayDeque<Refresh>()
    private val events = ArrayDeque<Event>()

    @Synchronized
    fun record(
        channel: String?,
        variantUrl: String,
        upstream: String,
        result: MediaPlaylistCleaner.Result,
    ) {
        if (!enabled) return
        val held = result.heldMs > 0
        val servedSegments = MediaPlaylistCleaner.segmentCount(result.content)
        val outcome = when {
            held && servedSegments == 0 -> "HOLD"
            held -> "HOLD>${label(result)}"
            else -> label(result)
        }
        val now = nowMs()
        refreshes.addLast(
            Refresh(
                atMs = now,
                channel = channel,
                variant = variantLabel(variantUrl),
                upstream = redact(upstream),
                served = redact(result.content),
                outcome = outcome,
                heldMs = result.heldMs,
                adSegmentsRemoved = result.adSegmentsRemoved,
                verdict = result.verdict,
                servedSegments = servedSegments,
            ),
        )
        trim(now)
        if (result.heldMs >= LONG_HOLD_MS) onTrigger?.invoke("hold of ${result.heldMs / 1000} s")
    }

    @Synchronized
    fun event(channel: String?, kind: String, detail: String = "") {
        if (!enabled) return
        val now = nowMs()
        events.addLast(Event(now, channel, kind, redact(detail)))
        trim(now)
    }

    /** An event that also asks the host to save the capture (a watchdog restart, say). */
    fun trigger(channel: String?, kind: String, detail: String = "") {
        if (!enabled) return
        event(channel, kind, detail)
        onTrigger?.invoke(kind)
    }

    @Synchronized
    fun snapshot(): Pair<List<Refresh>, List<Event>> = refreshes.toList() to events.toList()

    @Synchronized
    fun clear() {
        refreshes.clear()
        events.clear()
    }

    /**
     * The capture as text, newest last. [header] lines (version, OS, engine) come
     * first; they are the host's to fill and are redacted like everything else.
     */
    @Synchronized
    fun render(header: List<String> = emptyList()): String = buildString {
        appendLine("PureTV ad-break capture")
        header.forEach { appendLine(redact(it)) }
        appendLine("window: last ${windowMs / 1000} s, ${refreshes.size} refreshes, ${events.size} events")
        appendLine("playlists are as received with every URL cut to its path; nothing else was removed")
        appendLine()
        // One timeline: refreshes and events interleaved by time.
        var r = 0
        var e = 0
        val rs = refreshes.toList()
        val es = events.toList()
        while (r < rs.size || e < es.size) {
            val takeEvent = e < es.size && (r >= rs.size || es[e].atMs <= rs[r].atMs)
            if (takeEvent) {
                val ev = es[e++]
                appendLine("[${ev.atMs}] EVENT ${ev.channel.orEmpty()} ${ev.kind} ${ev.detail}".trimEnd())
            } else {
                val f = rs[r++]
                appendLine(
                    "[${f.atMs}] REFRESH ${f.channel.orEmpty()} ${f.variant} outcome=${f.outcome} " +
                        "verdict=${f.verdict} held=${f.heldMs}ms stripped=${f.adSegmentsRemoved} served=${f.servedSegments}",
                )
                appendLine("--- upstream")
                appendLine(f.upstream.trimEnd())
                appendLine("--- served")
                appendLine(f.served.trimEnd())
                appendLine("---")
            }
        }
    }

    /**
     * A short log for a report: what each stretch of refreshes ended in, runs of the same outcome
     * folded into one line, with no channel and no playlist, so it is small and has nothing to
     * redact. The full capture (the playlists themselves) is [render]; this is its table of contents.
     */
    @Synchronized
    fun summary(maxLines: Int = 40): String {
        if (refreshes.isEmpty() && events.isEmpty()) return "nothing captured yet"
        val lines = ArrayList<Pair<Long, String>>()
        var runStart: Refresh? = null
        var runCount = 0
        var runHeld = 0L
        fun flush() {
            val first = runStart ?: return
            lines += first.atMs to "${runCount}x ${first.outcome} verdict=${first.verdict} stripped=${first.adSegmentsRemoved} served=${first.servedSegments}" +
                (if (runHeld > 0) " held=${runHeld}ms" else "")
            runStart = null; runCount = 0; runHeld = 0
        }
        for (r in refreshes) {
            val same = runStart?.let { it.outcome == r.outcome && it.verdict == r.verdict } == true
            if (!same) { flush(); runStart = r }
            runCount++
            runHeld += r.heldMs
        }
        flush()
        events.forEach { lines += it.atMs to "event ${it.kind} ${it.detail}".trimEnd() }
        val origin = lines.minOf { it.first }
        return lines.sortedBy { it.first }.takeLast(maxLines)
            .joinToString("\n") { (at, text) -> "+${(at - origin) / 1000}s $text" }
    }

    private fun label(result: MediaPlaylistCleaner.Result): String = when (result.strategy) {
        MediaPlaylistCleaner.Strategy.BACKUP -> "BACKUP:${result.backupPlayerType.orEmpty()}"
        else -> result.strategy.name
    }

    private fun trim(now: Long) {
        while (refreshes.size > maxEntries || (refreshes.isNotEmpty() && now - refreshes.first().atMs > windowMs)) {
            refreshes.removeFirst()
        }
        while (events.size > maxEntries || (events.isNotEmpty() && now - events.first().atMs > windowMs)) {
            events.removeFirst()
        }
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 3 * 60_000L
        const val DEFAULT_MAX_ENTRIES = 400

        /** A hold this long is what a viewer calls a black screen. */
        const val LONG_HOLD_MS = 15_000L

        private val URL = Regex("""https?://[^\s"',<>]+""")

        // Signed query strings can hide in places a URL regex misses (a bare
        // `token=...` in free text); these key names are removed wherever they appear.
        private val SECRET = Regex("""(?i)\b(token|sig|oauth|authorization|bearer|client-id|api_key)\b\s*[=:]\s*[^\s&"',]+""")

        // Playlist attributes carry their values in quotes (`X-TV-TWITCH-AD-RADS-TOKEN="..."`),
        // which the plain pattern above does not reach: any quoted value of an attribute whose
        // name says token, session, user or device is blanked.
        private val QUOTED_SECRET = Regex("""(?i)([A-Z0-9-]*(?:TOKEN|SESSION|USER|DEVICE|SIGNATURE)[A-Z0-9-]*)="[^"]*"""")

        // Any other long opaque quoted value is cut like a long path segment.
        // Anchored on `="` so a stretch between two quoted values is never mistaken for one.
        private val LONG_QUOTED = Regex("""="([^"\s]{40,})"""")

        /**
         * [text] with every URL cut to scheme, host and path (the query and
         * fragment, where Twitch puts its signatures, are dropped), any
         * `token=`-style value blanked, quoted token/session/user/device
         * attributes blanked, and other long opaque quoted values shortened.
         */
        fun redact(text: String): String {
            val urlsCut = URL.replace(text) { m -> shortenPath(m.value.substringBefore('?').substringBefore('#')) }
            val quoted = QUOTED_SECRET.replace(urlsCut) { "${it.groupValues[1]}=\"<redacted>\"" }
            val opaque = LONG_QUOTED.replace(quoted) { m -> "=\"" + shortenPath(m.groupValues[1]) + "\"" }
            return SECRET.replace(opaque) { "${it.groupValues[1]}=<redacted>" }
        }

        /**
         * Twitch signs playlist and segment URLs inside the path as well as in the
         * query: a long base64 blob names the session. Path segments of
         * [LONG_SEGMENT] characters or more keep their first six characters, their
         * length and their extension, which is all a reader needs to compare URL shapes.
         */
        private const val LONG_SEGMENT = 40

        private fun shortenPath(url: String): String =
            url.split('/').joinToString("/") { part ->
                if (part.length < LONG_SEGMENT) part
                else {
                    val ext = part.substringAfterLast('.', "").takeIf { it.length in 1..5 }?.let { ".$it" }.orEmpty()
                    "${part.take(6)}~${part.length}$ext"
                }
            }

        /** A short label for [variantUrl]'s last path segment, never the signed URL itself. */
        fun variantLabel(variantUrl: String): String =
            shortenPath(variantUrl.substringBefore('?')).substringAfterLast('/').ifBlank { "variant" }
    }
}
