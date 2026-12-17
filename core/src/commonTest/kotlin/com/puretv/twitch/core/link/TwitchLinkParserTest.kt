package com.puretv.twitch.core.link

import com.puretv.twitch.core.link.TwitchLink.Channel
import com.puretv.twitch.core.link.TwitchLink.Clip
import com.puretv.twitch.core.link.TwitchLink.Video
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TwitchLinkParserTest {
    private fun p(s: String) = TwitchLinkParser.parse(s)

    @Test fun channelLinksOnEveryHost() {
        assertEquals(Channel("forsen"), p("https://www.twitch.tv/Forsen"))
        assertEquals(Channel("forsen"), p("https://twitch.tv/forsen/"))
        assertEquals(Channel("forsen"), p("https://m.twitch.tv/forsen?sr=a"))
        assertEquals(Channel("forsen"), p("http://twitch.tv/forsen#chat"))
        assertEquals(Channel("forsen"), p("twitch.tv/forsen"))
        assertEquals(Channel("forsen"), p("https://www.twitch.tv/forsen/videos?filter=archives"))
        assertEquals(Channel("forsen"), p("https://www.twitch.tv/forsen/about"))
    }

    @Test fun videosWithAndWithoutATimestamp() {
        assertEquals(Video("123456789", 3723), p("https://www.twitch.tv/videos/123456789?t=1h2m3s"))
        assertEquals(Video("123456789", 0), p("https://m.twitch.tv/videos/123456789"))
        assertEquals(Video("123", 90), p("https://twitch.tv/videos/123?foo=bar&t=90s"))
        assertEquals(Video("123", 0), p("https://twitch.tv/videos/123?t=garbage"))
        assertEquals(Video("123", 0), p("https://twitch.tv/videos/v123"))
        assertEquals(Video("123", 60), p("https://twitch.tv/forsen/v/123?t=1m"))
    }

    @Test fun clips() {
        assertEquals(Clip("FunnyClipSlug-abc_12", "forsen"), p("https://www.twitch.tv/forsen/clip/FunnyClipSlug-abc_12?filter=clips"))
        assertEquals(Clip("FunnyClipSlug", null), p("https://clips.twitch.tv/FunnyClipSlug"))
        assertEquals(Clip("FunnyClipSlug", null), p("https://clips.twitch.tv/embed?clip=FunnyClipSlug&parent=x"))
        assertEquals(Channel("forsen"), p("https://www.twitch.tv/forsen/clip/"))
        assertEquals(Clip("FunnyClipSlug", null), p("puretv://clip/FunnyClipSlug"))
        assertEquals(null, p("puretv://clip/bad%20slug"))
        assertEquals(Clip("FunnyClipSlug-x", null), p(TwitchLinkParser.clipLink("FunnyClipSlug-x")))
    }

    @Test fun mobileClipLinksAreClipsNotAChannelCalledClip() {
        assertEquals(Clip("FunnyClipSlug-abc_12", null), p("https://m.twitch.tv/clip/FunnyClipSlug-abc_12?sr=a"))
        assertEquals(Clip("FunnyClipSlug", null), p("https://www.twitch.tv/clip/FunnyClipSlug"))
        assertNull(p("https://m.twitch.tv/clip"))
        assertNull(p("https://m.twitch.tv/Clip/"))
        assertNull(p("https://m.twitch.tv/clip/bad%20slug"))
    }

    @Test fun pureTvScheme() {
        assertEquals(Channel("forsen"), p("puretv://channel/Forsen"))
        assertEquals(Video("42", 3600), p("puretv://video/42?t=1h"))
        assertEquals(Video("42", 75), p("puretv://video/42?t=75"))
        assertNull(p("puretv://channel/"))
        assertNull(p("puretv://settings/x"))
    }

    @Test fun rejectsEverythingElse() {
        assertNull(p(""))
        assertNull(p("https://example.com/forsen"))
        assertNull(p("https://twitch.tv.evil.com/forsen"))
        assertNull(p("https://www.twitch.tv/"))
        assertNull(p("https://www.twitch.tv/directory/category/just-chatting"))
        assertNull(p("https://www.twitch.tv/settings/profile"))
        assertNull(p("https://www.twitch.tv/videos/abc"))
        assertNull(p("https://www.twitch.tv/" + "x".repeat(26)))
        assertNull(p("https://www.twitch.tv/../etc"))
        assertNull(p("javascript://twitch.tv/forsen"))
        assertNull(p("forsen"))
        assertNull(p("twitch.tv/for sen"))
    }

    @Test fun timestamps() {
        assertEquals(3723, TwitchLinkParser.parseTimestamp("1h2m3s"))
        assertEquals(900, TwitchLinkParser.parseTimestamp("15m"))
        assertEquals(42, TwitchLinkParser.parseTimestamp("42"))
        assertNull(TwitchLinkParser.parseTimestamp("1x"))
        assertNull(TwitchLinkParser.parseTimestamp(null))
        assertEquals("1h2m3s", TwitchLinkParser.formatTimestamp(3723))
        assertEquals("5s", TwitchLinkParser.formatTimestamp(5))
        assertEquals("puretv://video/7?t=1m0s", TwitchLinkParser.videoLink("7", 60))
        assertEquals("puretv://channel/forsen", TwitchLinkParser.channelLink("Forsen"))
    }

    @Test fun theHostIsReadAfterAnyUserInfo() {
        assertNull(p("https://twitch.tv:x@evil.com/forsen"))
        assertNull(p("https://twitch.tv@evil.com/forsen"))
        assertNull(p("https://evil.com\\@twitch.tv/forsen"))
        assertEquals(Channel("forsen"), p("https://user@twitch.tv/forsen"))
        assertEquals(Channel("forsen"), p("https://twitch.tv:443/forsen"))
    }

    @Test fun onlyAsciiDigitsMakeAVideoIdOrATimestamp() {
        // Arabic-Indic digits: \d and toLong accept them on some platforms.
        assertNull(p("https://www.twitch.tv/videos/\u0661\u0662\u0663"))
        assertNull(TwitchLinkParser.parseTimestamp("\u0661\u0662"))
        assertNull(TwitchLinkParser.parseTimestamp("\u0661h"))
    }

    @Test fun hugeTimestampsAreCappedInsteadOfWrappingNegative() {
        val huge = TwitchLinkParser.parseTimestamp("99999999999999999h")!!
        assertEquals(true, huge > 0, "$huge")
        assertEquals(true, TwitchLinkParser.parseTimestamp("99999999999999999999999")!! > 0)
        assertEquals(true, TwitchLinkParser.parseTimestamp("9999999999999999999h9999999999999999999m9999999999999999999s")!! > 0)
    }
}
