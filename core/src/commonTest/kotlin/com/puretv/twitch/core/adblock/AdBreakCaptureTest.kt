package com.puretv.twitch.core.adblock

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdBreakCaptureTest {

    private var now = 1_000L

    private fun capture(window: Long = 180_000, max: Int = 400) =
        AdBreakCapture(nowMs = { now }, windowMs = window, maxEntries = max).also { it.enabled = true }

    private fun result(content: String, strategy: MediaPlaylistCleaner.Strategy = MediaPlaylistCleaner.Strategy.CLEAN, heldMs: Long = 0) =
        MediaPlaylistCleaner.Result(content, strategy, heldMs = heldMs)

    private val playlist = """
        #EXTM3U
        #EXT-X-TARGETDURATION:2
        #EXT-X-MEDIA-SEQUENCE:5
        #EXT-X-DATERANGE:ID="stitched-ad-1",CLASS="twitch-stitched-ad",X-TV-TWITCH-AD-URL="https://ads.example.com/click?sig=abc123&uid=9"
        #EXTINF:2.000,Amazon|123
        https://video-edge-0a1b2c.example.ttvnw.net/v1/segment/CsEBeyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9eyJzdWIiOiJhYmMifQ.ts?token=SECRETVALUE&p=1
        #EXTINF:2.000,live
        https://video-edge-0a1b2c.example.ttvnw.net/v1/segment/short.ts
    """.trimIndent()

    @Test
    fun redactCutsUrlsToHostAndPathAndKeepsTheShape() {
        val out = AdBreakCapture.redact(playlist)

        assertFalse("SECRETVALUE" in out, out)
        assertFalse("abc123" in out, out)
        assertFalse("?" in out.lines().first { it.startsWith("https") }, "no query string survives")
        assertTrue("https://ads.example.com/click" in out, "host and path stay for comparing ad URL families")
        assertTrue("https://video-edge-0a1b2c.example.ttvnw.net/v1/segment/short.ts" in out)
        // The long signed blob in the path is shortened to a prefix, a length and the extension.
        assertFalse("eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9" in out, out)
        assertTrue(Regex("""segment/CsEBey~\d+\.ts""").containsMatchIn(out), out)
        // Markers and titles are exactly what detection reads, so they are untouched.
        assertTrue("twitch-stitched-ad" in out && "Amazon|123" in out)
    }

    @Test
    fun redactBlanksBareTokensInFreeText() {
        val out = AdBreakCapture.redact("watchdog restart oauth: abcdef123 token=xyz789, ok")
        assertFalse("abcdef123" in out || "xyz789" in out, out)
        assertTrue("restart" in out)
    }

    @Test
    fun aRedactedPlaylistStillReadsAsTheSameKindOfAd() {
        val before = AdMarkers.containsAds(playlist)
        val after = AdMarkers.containsAds(AdBreakCapture.redact(playlist))
        assertTrue(before && after)
        assertEquals(AdMarkers.segmentTitles(playlist), AdMarkers.segmentTitles(AdBreakCapture.redact(playlist)))
    }

    @Test
    fun theVariantLabelNeverCarriesTheSignature() {
        val url = "https://video-weaver.example.ttvnw.net/v1/playlist/CtkDeyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9abcdefghijklmnop.m3u8?sig=zzz"
        val label = AdBreakCapture.variantLabel(url)
        assertFalse("sig" in label || "abcdefghijklmnop" in label, label)
        assertTrue(label.endsWith(".m3u8"))
    }

    @Test
    fun offByDefaultAndKeepsNothingWhileOff() {
        val capture = AdBreakCapture(nowMs = { now })
        capture.record("c", "https://x.example/v/1.m3u8", playlist, result(playlist))
        capture.event("c", "restart")
        val (refreshes, events) = capture.snapshot()
        assertEquals(0, refreshes.size + events.size)
    }

    @Test
    fun theWindowIsRolling() {
        val capture = capture(window = 10_000)
        capture.record("c", "https://x.example/v/1.m3u8", playlist, result(playlist))
        now += 11_000
        capture.record("c", "https://x.example/v/1.m3u8", playlist, result(playlist))
        assertEquals(1, capture.snapshot().first.size, "the first refresh aged out")
    }

    @Test
    fun theEntryCountIsBounded() {
        val capture = capture(max = 5)
        repeat(20) { capture.record("c", "https://x.example/v/1.m3u8", playlist, result(playlist)) }
        assertEquals(5, capture.snapshot().first.size)
    }

    @Test
    fun anEmptyHeldWindowIsRecordedAsAHoldNotAsAStrip() {
        val capture = capture()
        capture.record("c", "https://x.example/v/1.m3u8", playlist, result("#EXTM3U\n#EXT-X-TARGETDURATION:2\n", MediaPlaylistCleaner.Strategy.STRIP, heldMs = 40_000))
        val entry = capture.snapshot().first.single()
        assertEquals("HOLD", entry.outcome)
        assertEquals(0, entry.servedSegments)
    }

    @Test
    fun aLongHoldAsksTheHostToSaveAndAShortOneDoesNot() {
        val capture = capture()
        val reasons = mutableListOf<String>()
        capture.onTrigger = { reasons += it }
        capture.record("c", "https://x.example/v/1.m3u8", playlist, result(playlist, heldMs = 4_000))
        assertEquals(emptyList(), reasons)
        capture.record("c", "https://x.example/v/1.m3u8", playlist, result(playlist, heldMs = 20_000))
        assertEquals(1, reasons.size)
    }

    @Test
    fun aTriggeredEventIsKeptAndAsksTheHostToSave() {
        val capture = capture()
        val reasons = mutableListOf<String>()
        capture.onTrigger = { reasons += it }
        capture.trigger("c", "watchdog-restart", "no progress for 15 s")
        assertEquals(listOf("watchdog-restart"), reasons)
        assertEquals("watchdog-restart", capture.snapshot().second.single().kind)
    }

    @Test
    fun renderInterleavesRefreshesAndEventsByTime() {
        val capture = capture()
        capture.record("c", "https://x.example/v/1.m3u8", playlist, result(playlist))
        now += 1_000
        capture.event("c", "watchdog-restart")
        now += 1_000
        capture.record("c", "https://x.example/v/1.m3u8", playlist, result(playlist))

        val text = capture.render(header = listOf("app 1.2.3"))
        val order = Regex("REFRESH|EVENT").findAll(text).map { it.value }.toList()
        assertEquals(listOf("REFRESH", "EVENT", "REFRESH"), order)
        assertTrue(text.contains("app 1.2.3"))
        assertFalse("SECRETVALUE" in text)
    }

    @Test
    fun redactBlanksQuotedTokenSessionAndUserAttributes() {
        val line = "#EXT-X-DATERANGE:ID=\"stitched-ad-1\",CLASS=\"twitch-stitched-ad\",START-DATE=\"2026-01-01T00:00:00Z\"," +
            "X-TV-TWITCH-AD-RADS-TOKEN=\"eyJhbGciOiJIUzI1NiJ9.payload.secretpart\",X-TV-TWITCH-SESSIONID=\"sess123\"," +
            "X-TV-TWITCH-AD-ROLL-TYPE=\"MIDROLL\",X-TV-TWITCH-AD-POD-LENGTH=\"3\"\n#EXT-X-TWITCH-INFO:USER-IP=\"203.0.113.7\""
        val out = AdBreakCapture.redact(line)
        for (secret in listOf("eyJhbGci", "secretpart", "sess123", "203.0.113.7")) {
            assertFalse(secret in out, "$secret leaked: $out")
        }
        assertTrue("X-TV-TWITCH-AD-ROLL-TYPE=\"MIDROLL\"" in out, "harmless attributes stay readable")
        assertTrue("X-TV-TWITCH-AD-POD-LENGTH=\"3\"" in out)
        assertTrue(AdMarkers.isAdDateRange(out.lineSequence().first()), "still reads as an ad marker")
    }

    @Test
    fun redactShortensLongOpaqueQuotedValues() {
        val blob = "A".repeat(60)
        val out = AdBreakCapture.redact("X-TV-TWITCH-AD-COMMERCIAL-ID=\"$blob\"")
        assertFalse(blob in out)
        assertTrue("AAAAAA~60" in out, out)
    }

    @Test
    fun redactLeavesAttributeNamesBetweenShortValuesAlone() {
        val line = "#EXT-X-DATERANGE:ID=\"a\",X-TV-TWITCH-AD-CLICK-TRACKING-ID-LONGER-THAN-FORTY=\"b\""
        assertEquals(line, AdBreakCapture.redact(line))
    }

    @Test
    fun theSummaryFoldsRunsAndNamesNeitherChannelNorLinks() {
        val c = capture()
        repeat(3) { now += 2_000; c.record("secretchannel", "https://v.example/x.m3u8?token=T", playlist, result("#EXTM3U\n", MediaPlaylistCleaner.Strategy.BACKUP)) }
        now += 2_000
        c.record("secretchannel", "https://v.example/x.m3u8?token=T", playlist, result("#EXTM3U\n", MediaPlaylistCleaner.Strategy.STRIP, heldMs = 9_000))
        c.event("secretchannel", "watchdog-restart", "same session")
        val text = c.summary()
        assertTrue("3x " in text, text)
        assertTrue("held=9000ms" in text && "event watchdog-restart same session" in text, text)
        assertFalse("secretchannel" in text || "token" in text.lowercase() || "http" in text, text)
        assertEquals("nothing captured yet", capture().summary())
    }
}
