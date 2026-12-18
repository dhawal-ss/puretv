package com.puretv.twitch.core.support

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProblemReportTest {
    private fun report(vararg sections: Pair<String, String>, engine: String? = "VLC") =
        ProblemReport("Desktop", "1.19.0", "Windows 11 (amd64)", engine, sections.toList())

    @Test fun theTextLeadsWithAppPlatformAndPlayer() {
        val lines = report("Proxy" to "variant fetches 3").text().lines()
        assertEquals("PureTV problem report", lines[0])
        assertEquals("App: Desktop 1.19.0", lines[1])
        assertEquals("Platform: Windows 11 (amd64)", lines[2])
        assertEquals("Player: VLC", lines[3])
        assertTrue("== Proxy" in lines && "variant fetches 3" in lines)
    }

    @Test fun noPlayerLineWithoutAnEngine() {
        assertFalse("Player:" in report(engine = null).text())
    }

    @Test fun tokensAndSignedUrlsNeverReachTheText() {
        val text = report(
            "Log" to "GET https://usher.ttvnw.net/api/channel/hls/x.m3u8?sig=abc123&token=%7B%22a%22%3A1%7D&p=9 " +
                "and https://video-edge-1.abs.hls.ttvnw.net/v1/segment/seg.ts?token=zzz done " +
                "Authorization: Bearer abcdefghijklmnop12345 device_code=DEV123 user_code=ABCD-EFGH",
        ).text()
        for (secret in listOf("abc123", "%7B", "zzz", "abcdefghijklmnop12345", "DEV123", "ABCD-EFGH")) {
            assertFalse(secret in text, "$secret leaked: $text")
        }
        assertTrue("https://usher.ttvnw.net/api/channel/hls/x.m3u8?<removed>" in text)
    }

    @Test fun theLinkOpensTheFormWithShortFieldsFilled() {
        val url = report().issueUrl()
        assertTrue(url.startsWith("https://github.com/dhawal-ss/puretv/issues/new?template=bug_report.yml"))
        assertTrue("&app=Desktop" in url)
        assertTrue("&version=1.19.0" in url)
        assertTrue("&platform=Windows%2011%20%28amd64%29" in url || "&platform=Windows%2011%20(amd64)" in url, url)
        assertTrue("&engine=VLC" in url)
    }

    @Test fun theLinkStaysShortAndCarriesNoReportBody() {
        val long = ProblemReport("Android", "1.7.0", "x".repeat(5_000), "y".repeat(5_000), listOf("Log" to "body-text-here"))
        val url = long.issueUrl()
        assertTrue(url.length < 1_000, "was ${url.length}")
        assertFalse("body-text-here" in url)
    }

    @Test fun aHugeReportKeepsBothEndsAndFitsAnIssue() {
        val body = "START" + "a".repeat(100_000) + "END"
        val text = report("Log" to body).text()
        assertTrue(text.length <= ProblemReport.MAX_TEXT + 100)
        assertTrue("left out" in text)
        assertTrue(text.trimEnd().endsWith("END"))
        assertTrue("PureTV problem report" in text)
    }

    @Test fun quotedAndJsonTokensAreRemovedToo() {
        val text = Redaction.scrub(
            """{"access_token":"tok123secret","refresh_token": "ref456secret","expires_in":3600} """ +
                """X-TV-TWITCH-AD-RADS-TOKEN="rads789secret" X-TV-TWITCH-SESSIONID="sess000secret"""",
        )
        for (secret in listOf("tok123secret", "ref456secret", "rads789secret", "sess000secret")) {
            assertFalse(secret in text, "$secret leaked: $text")
        }
        assertTrue("\"expires_in\":3600" in text, "harmless values stay")
    }
}
