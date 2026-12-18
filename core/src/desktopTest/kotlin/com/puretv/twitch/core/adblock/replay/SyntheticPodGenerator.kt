package com.puretv.twitch.core.adblock.replay

import kotlin.math.ceil
import kotlin.math.min

/**
 * A deterministic model of one live broadcast as Twitch serves it to several
 * player-type sessions at once, for the replay benchmark.
 *
 * The numbers come from a probe of anonymous Twitch sessions per player type:
 * a pre-roll is one 30.235 s spot whose window stays all-ad for about fifteen
 * 2 s reads, mid-roll pods hold one to six spots, ad segments are titled
 * `Amazon|<id>`, a bare id or an unrelated numeric id while content is `live`,
 * and two sessions of the same broadcast can sit up to about 4 s apart at the
 * live edge. Nothing here is a capture: it is generated, so it can be committed
 * and replayed bit-for-bit.
 *
 * Time is a 2 s slot grid on the broadcast clock. Slot `k` covers
 * `[k * 2000, (k + 1) * 2000)` ms and is content unless one of the session's
 * pods covers it. Segment URIs carry what the harness needs to score playback
 * (`/c/<slot>` for content, `/a/<slot>` for an ad) and which session served
 * them; the code under test never looks at URIs, so this does not leak the
 * answer to it.
 */
class SyntheticPodGenerator(
    private val sessions: Map<String, SessionSpec>,
    /** Segments in a settled live window. */
    private val windowSize: Int = 5,
) {
    enum class TitleStyle(val title: (Long) -> String) {
        AMAZON({ "Amazon|${2_474_283_100_000 + it}" }),
        BARE_ID({ "${2_474_283_100_000 + it}" }),
        UNKNOWN_ID({ "${3_232_306_441 + it}" }),
    }

    /** How the stitched-ad DATERANGE travels with the pod. */
    enum class DateRangeStyle {
        /** Repeated at the top of every window that still holds a segment of the spot. */
        REPEATED,

        /** Listed only while the spot's first segment is in the window, then gone. */
        SCROLLS_OUT,

        /** Never listed: the segment titles are the only signal. */
        NONE,
    }

    /** One ad pod: spots back to back from the first slot at or after [startMs]. */
    data class Pod(
        val startMs: Long,
        val spotSeconds: List<Double> = listOf(PREROLL_SPOT_SECONDS),
        val titles: TitleStyle = TitleStyle.AMAZON,
        val dateRange: DateRangeStyle = DateRangeStyle.REPEATED,
        /** The class Twitch puts on the pod's DATERANGE; anything but the stitched one also drops `stitched` from the id. */
        val dateRangeClass: String = STITCHED_CLASS,
    )

    /** One player type's session and how its requests behave. */
    data class SessionSpec(
        val playerType: String,
        val pods: List<Pod> = emptyList(),
        /** This session's live edge trails the broadcast by this much. */
        val edgeLagMs: Long = 0,
        /** Added to Twitch's elapsed-seconds label (sessions disagree by a fraction of a segment). */
        val labelSkewSeconds: Double = 0.0,
        val mintDelayMs: Long = 300,
        val masterDelayMs: Long = 150,
        val mediaDelayMs: Long = 100,
        /** The token mint answers with an error. */
        val mintFails: Boolean = false,
        /** HTTP status for a media playlist request at a given time (200 = serve it). */
        val mediaStatus: (Long) -> Int = { 200 },
        /** Extra delay for a media playlist request at a given time (a hung edge). */
        val mediaStallMs: (Long) -> Long = { 0 },
        /** Highest rendition this player type is offered (some types cap at 480p or 360p). */
        val maxHeight: Int = 1080,
    )

    private data class AdSlot(val spotIndex: Int, val firstOfSpot: Boolean, val seconds: Double, val spotSeconds: Double, val pod: Pod)

    // slot -> ad slot, per session, computed once.
    private val adSlots: Map<String, Map<Long, AdSlot>> = sessions.mapValues { (_, spec) -> layOut(spec.pods) }

    // When each session was opened (its first request), so its own MEDIA-SEQUENCE starts at 0.
    private val openedAtSlot = HashMap<String, Long>()

    fun spec(playerType: String): SessionSpec? = sessions[playerType]

    fun isAdSlot(playerType: String, slot: Long): Boolean = adSlots[playerType]?.containsKey(slot) == true

    /** The media playlist [playerType]'s session serves at broadcast time [nowMs]. */
    fun mediaPlaylist(playerType: String, nowMs: Long): String {
        val spec = sessions.getValue(playerType)
        val ads = adSlots.getValue(playerType)
        val edgeSlot = (nowMs - spec.edgeLagMs) / SLOT_MS - 1
        // A fresh session already lists a few back-dated segments (the captured
        // pre-roll window opened with four), then grows to a full window.
        val opened = openedAtSlot.getOrPut(playerType) { edgeSlot - (windowSize - 2) }
        val first = maxOf(opened, edgeSlot - windowSize + 1)
        val slots = (first..edgeSlot).toList()
        val windowHasAd = slots.any { it in ads }

        val out = StringBuilder()
        out.appendLine("#EXTM3U")
        out.appendLine("#EXT-X-VERSION:3")
        out.appendLine("#EXT-X-TARGETDURATION:6")
        out.appendLine("#EXT-X-MEDIA-SEQUENCE:${first - opened}")
        out.appendLine("#EXT-X-TWITCH-ELAPSED-SECS:${fmt(first * 2.0 + spec.labelSkewSeconds)}")
        out.appendLine("#EXT-X-TWITCH-TOTAL-SECS:${fmt((edgeSlot + 1) * 2.0 + spec.labelSkewSeconds)}")
        // Seen on live pre-roll windows: the player is told to start at the
        // top of the window, i.e. at the first ad segment.
        if (windowHasAd) out.appendLine("#EXT-X-START:TIME-OFFSET=0.000")
        out.appendLine("#EXT-X-DATERANGE:ID=\"playlist-session-${opened}\",CLASS=\"twitch-session\",START-DATE=\"${pdt(opened)}\",END-ON-NEXT=YES")

        // Repeated DATERANGEs sit at the top of the window, as Twitch lists them.
        val repeated = slots.mapNotNull { ads[it] }
            .filter { it.pod.dateRange == DateRangeStyle.REPEATED }
            .distinctBy { it.pod to it.spotIndex }
        for (ad in repeated) out.appendLine(stitchedDateRange(spotStartSlot(playerType, ad), ad))

        var previousWasAd: Boolean? = null
        for (slot in slots) {
            val ad = ads[slot]
            val isAd = ad != null
            if (ad != null && ad.firstOfSpot && ad.pod.dateRange == DateRangeStyle.SCROLLS_OUT) {
                out.appendLine(stitchedDateRange(slot, ad))
            }
            if (ad != null && ad.firstOfSpot) {
                out.appendLine("#EXT-X-DATERANGE:ID=\"source-$slot\",CLASS=\"twitch-stream-source\",START-DATE=\"${pdt(slot)}\",END-ON-NEXT=YES,X-TV-TWITCH-STREAM-SOURCE=\"${ad.pod.titles.title(slot)}\"")
            }
            // A boundary between content and ad, or between two spots.
            val boundary = previousWasAd != null && (previousWasAd != isAd || (ad != null && ad.firstOfSpot))
            if (boundary) out.appendLine("#EXT-X-DISCONTINUITY")
            out.appendLine("#EXT-X-PROGRAM-DATE-TIME:${pdt(slot)}")
            if (ad != null) {
                out.appendLine("#EXTINF:${fmt(ad.seconds)},${ad.pod.titles.title(slot - (slot % 7))}")
                out.appendLine(segmentUri(playerType, slot, ad = true))
            } else {
                out.appendLine("#EXTINF:2.000,live")
                out.appendLine(segmentUri(playerType, slot, ad = false))
            }
            previousWasAd = isAd
        }
        // Low-latency hints for the next two segments, ad or not: before an
        // ad's markers reach the window, its first segment can already be here.
        for (next in edgeSlot + 1..edgeSlot + 2) {
            out.appendLine("#EXT-X-TWITCH-PREFETCH:${segmentUri(playerType, next, ad = next in ads)}")
        }
        return out.toString()
    }

    /** A master playlist for [playerType], with media playlists at [mediaUrl]. */
    fun masterPlaylist(playerType: String, mediaUrl: (String) -> String): String {
        val cap = sessions[playerType]?.maxHeight ?: 1080
        val ladder = listOf(
            Triple(1080, "1920x1080", "chunked") to 8_000_000,
            Triple(720, "1280x720", "720p60") to 3_000_000,
            Triple(480, "852x480", "480p30") to 1_400_000,
            Triple(360, "640x360", "360p30") to 700_000,
        ).filter { it.first.first <= cap }
        return buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-TWITCH-INFO:NODE=\"video-edge-synthetic\",SERVING-ID=\"synthetic\"")
            for ((info, bandwidth) in ladder) {
                val (height, resolution, name) = info
                val fps = if (height >= 720) "60.000" else "30.000"
                appendLine("#EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID=\"$name\",NAME=\"${height}p\",AUTOSELECT=YES,DEFAULT=YES")
                appendLine("#EXT-X-STREAM-INF:BANDWIDTH=$bandwidth,RESOLUTION=$resolution,CODECS=\"avc1.64002A,mp4a.40.2\",VIDEO=\"$name\",FRAME-RATE=$fps")
                appendLine(mediaUrl(resolution))
            }
        }
    }

    private fun layOut(pods: List<Pod>): Map<Long, AdSlot> {
        val map = HashMap<Long, AdSlot>()
        for (pod in pods) {
            var slot = ceil(pod.startMs / SLOT_MS.toDouble()).toLong()
            pod.spotSeconds.forEachIndexed { spotIndex, spot ->
                var remaining = spot
                var first = true
                while (remaining > 0.0005) {
                    val seconds = min(2.0, remaining)
                    map[slot] = AdSlot(spotIndex, first, seconds, spot, pod)
                    remaining -= seconds
                    first = false
                    slot++
                }
            }
        }
        return map
    }

    private fun spotStartSlot(playerType: String, ad: AdSlot): Long =
        adSlots.getValue(playerType).entries
            .first { it.value.pod == ad.pod && it.value.spotIndex == ad.spotIndex && it.value.firstOfSpot }.key

    private fun stitchedDateRange(slot: Long, ad: AdSlot): String {
        val renamed = ad.pod.dateRangeClass != STITCHED_CLASS
        val id = (if (renamed) "break-" else "stitched-ad-") + "$slot-${ad.spotIndex}"
        return "#EXT-X-DATERANGE:ID=\"$id\",CLASS=\"${ad.pod.dateRangeClass}\"," +
            "START-DATE=\"${pdt(slot)}\",DURATION=${fmt(ad.spotSeconds)},X-TV-TWITCH-AD-POD-POSITION=\"${ad.spotIndex}\""
    }

    companion object {
        const val SLOT_MS = 2_000L
        const val STITCHED_CLASS = "twitch-stitched-ad"
        const val PREROLL_SPOT_SECONDS = 30.235

        fun segmentUri(playerType: String, slot: Long, ad: Boolean): String =
            "https://video-edge-$playerType.abs.hls.ttvnw.net/v1/segment/$playerType/${if (ad) "a" else "c"}/$slot.ts"

        /** Parses a URI made by [segmentUri]: (session, isAd, slot), or null for anything else. */
        fun parseSegmentUri(uri: String): Triple<String, Boolean, Long>? {
            val parts = uri.substringAfter("/v1/segment/", "").removeSuffix(".ts").split('/')
            if (parts.size != 3) return null
            val slot = parts[2].toLongOrNull() ?: return null
            return Triple(parts[0], parts[1] == "a", slot)
        }

        /** A pre-roll as captured: back-dated about 5.5 s before the session opened. */
        fun preroll(openMs: Long, titles: TitleStyle = TitleStyle.AMAZON, dateRange: DateRangeStyle = DateRangeStyle.REPEATED) =
            Pod(openMs - 5_500, listOf(PREROLL_SPOT_SECONDS), titles, dateRange)

        private fun fmt(value: Double): String {
            val millis = kotlin.math.round(value * 1000).toLong()
            val whole = millis / 1000
            val frac = (millis % 1000).toString().padStart(3, '0')
            return "$whole.$frac"
        }

        private fun pdt(slot: Long): String {
            val totalMs = slot * SLOT_MS
            val h = (totalMs / 3_600_000) % 24
            val m = (totalMs / 60_000) % 60
            val s = (totalMs / 1000) % 60
            val ms = totalMs % 1000
            fun two(n: Long) = n.toString().padStart(2, '0')
            return "2026-12-01T${two(h)}:${two(m)}:${two(s)}.${ms.toString().padStart(3, '0')}Z"
        }
    }
}
