package com.puretv.twitch.core.follows

import com.puretv.twitch.core.model.StreamInfo
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalFollowsTest {
    private fun f(id: String, login: String, at: Long = 0) = LocalFollow(id, login, login.uppercase(), followedAt = at)
    private fun s(id: String, login: String) = StreamInfo(id = "s$id", userId = id, userLogin = login, userName = login)

    // ---- file format ----------------------------------------------------------

    @Test fun exportRoundTrips() {
        val list = listOf(
            LocalFollow("1", "alpha", "Alpha", "https://static-cdn.jtvnw.net/jtv_user_pictures/a.png", 1_700_000_000_000),
            LocalFollow("2", "beta", "Beta"),
        )
        val text = LocalFollowsFile.encode(list, exportedAtMs = 42)
        assertTrue("\"format\": \"puretv-follows\"" in text)
        val back = LocalFollowsFile.decode(text)
        assertEquals(list, back.follows)
        assertEquals(0, back.skipped)
    }

    @Test fun desktopFollowingJsonImports() {
        val desktop = """[{"id":"7","login":"Gamma","displayName":"Gamma","profileImageUrl":"https://static-cdn.jtvnw.net/x.png"},
            {"id":"","login":"legacy","displayName":"Legacy"}]"""
        val result = LocalFollowsFile.decode(desktop)
        assertEquals(listOf("gamma", "legacy"), result.follows.map { it.login })
        assertEquals("https://static-cdn.jtvnw.net/x.png", result.follows[0].avatarUrl)
        assertEquals("", result.follows[1].id, "a legacy entry keeps its blank id for the caller to resolve")
    }

    @Test fun badEntriesAreSkippedNotStored() {
        val text = """{"format":"puretv-follows","version":1,"follows":[
            {"id":"1","login":"ok_one","displayName":"Ok"},
            {"id":"2","login":"has space"},
            {"id":"3","login":"way_too_long_for_a_twitch_login"},
            {"id":"4"},
            "not an object",
            {"id":"12x","login":"bad_id"},
            {"id":"5","login":"ok_one","displayName":"duplicate login"}
        ]}"""
        val result = LocalFollowsFile.decode(text)
        assertEquals(listOf("ok_one", "bad_id"), result.follows.map { it.login })
        assertEquals("", result.follows[1].id, "a malformed id is dropped, not trusted")
        assertEquals(5, result.skipped)
    }

    @Test fun avatarsOnlyFromTwitchsImageHost() {
        val text = """[{"id":"1","login":"a","avatarUrl":"https://evil.example/pixel.png"},
            {"id":"2","login":"b","avatarUrl":"http://static-cdn.jtvnw.net/x.png"},
            {"id":"3","login":"c","avatarUrl":"https://static-cdn.jtvnw.net/ok.png"}]"""
        assertEquals(listOf("", "", "https://static-cdn.jtvnw.net/ok.png"), LocalFollowsFile.decode(text).follows.map { it.avatarUrl })
    }

    @Test fun displayNamesAreCleanedAndCapped() {
        val name = "Bad\u0000Name‮" + "x".repeat(100)
        val text = """[{"id":"1","login":"a","displayName":"${name.replace("\u0000", "\\u0000")}"}]"""
        val cleaned = LocalFollowsFile.decode(text).follows.single().displayName
        assertFalse(cleaned.any { it.isISOControl() || it == '‮' })
        assertEquals(64, cleaned.length)
        assertEquals("a", LocalFollowsFile.decode("""[{"id":"1","login":"a","displayName":"  "}]""").follows.single().displayName)
    }

    @Test fun everyTextDirectionCharacterIsStripped() {
        val text = """[{"id":"1","login":"a","displayName":"A\u202Ab\u2066c\u2069d\u200Fe\u061C"}]"""
        assertEquals("Abcde", LocalFollowsFile.decode(text).follows.single().displayName)
    }

    @Test fun aDuplicateWithAnIdWinsOverOneWithout() {
        val text = """[{"login":"a"},{"id":"7","login":"A"}]"""
        val follows = LocalFollowsFile.decode(text).follows
        assertEquals(listOf("7"), follows.map { it.id })
        assertEquals(1, LocalFollowsFile.decode(text).skipped)
    }

    @Test fun negativeOrTextTimestampsBecomeUnknown() {
        val text = """[{"id":"1","login":"a","followedAt":-5},{"id":"2","login":"b","followedAt":"123"}]"""
        assertEquals(listOf(0L, 0L), LocalFollowsFile.decode(text).follows.map { it.followedAt })
    }

    @Test fun somethingElseEntirelyIsRefused() {
        assertFailsWith<IllegalArgumentException> { LocalFollowsFile.decode("not json") }
        assertFailsWith<IllegalArgumentException> { LocalFollowsFile.decode("""{"hello":"world"}""") }
        assertFailsWith<IllegalArgumentException> { LocalFollowsFile.decode("""{"format":"other-app","follows":[]}""") }
        assertFailsWith<IllegalArgumentException> { LocalFollowsFile.decode("42") }
        assertFailsWith<IllegalArgumentException> { LocalFollowsFile.decode(" ".repeat(LocalFollowsFile.MAX_BYTES + 1)) }
    }

    @Test fun entriesPastTheCapAreIgnored() {
        val many = (0 until LocalFollowsFile.MAX_ENTRIES + 5).joinToString(",", "[", "]") { """{"id":"$it","login":"u$it"}""" }
        val result = LocalFollowsFile.decode(many)
        assertEquals(LocalFollowsFile.MAX_ENTRIES, result.follows.size)
        assertEquals(5, result.skipped)
    }

    // ---- matching and dedupe -------------------------------------------------------

    @Test fun matchByIdWhenBothHaveOneElseByLogin() {
        assertTrue(f("1", "a").matches("1", "renamed"))
        assertFalse(f("1", "a").matches("2", "a"), "two ids that differ are different channels")
        assertTrue(f("", "Legacy").matches("9", "legacy"))
        assertTrue(f("9", "x").matches("", "X"))
        assertFalse(f("", "").matches("", ""))
    }

    @Test fun distinctByIdThenLogin() {
        val list = listOf(f("1", "a"), f("1", "a_renamed"), f("", "A"), f("2", "b"), f("", "c"), f("3", "C"))
        assertEquals(listOf("a", "b", "c"), list.distinctFollows({ it.id }, { it.login }).map { it.login })
    }

    // ---- live status for PureTV follows ------------------------------------------

    @Test fun liveLocalFollowsAreAskedByIdAndAdded() = runTest {
        val askedIds = mutableListOf<List<String>>()
        val askedLogins = mutableListOf<List<String>>()
        val merged = withLiveLocalFollows(
            alreadyLive = listOf(s("1", "twitchfollow")),
            local = listOf(f("1", "twitchfollow"), f("2", "puretv"), f("3", "offline"), f("", "Legacy")),
            byIds = { ids -> askedIds += ids; listOf(s("2", "puretv")) },
            byLogins = { logins -> askedLogins += logins; listOf(s("4", "legacy")) },
        )
        assertEquals(listOf(listOf("2", "3")), askedIds, "only follows not already live, by id")
        assertEquals(listOf(listOf("legacy")), askedLogins, "by login only for entries without an id")
        assertEquals(listOf("twitchfollow", "puretv", "legacy"), merged.map { it.userLogin })
    }

    @Test fun nothingToAskWhenEveryLocalFollowIsAlreadyLive() = runTest {
        var calls = 0
        val merged = withLiveLocalFollows(listOf(s("1", "a")), listOf(f("1", "a")), { calls++; emptyList() }, { calls++; emptyList() })
        assertEquals(0, calls)
        assertEquals(1, merged.size)
    }

    @Test fun batchesOfAHundredAndAFailedBatchOnlyLosesItself() = runTest {
        val local = (1..150).map { f("$it", "u$it") }
        val batches = mutableListOf<Int>()
        val merged = withLiveLocalFollows(
            alreadyLive = listOf(s("999", "twitch")),
            local = local,
            byIds = { ids ->
                batches += ids.size
                if ("1" in ids) error("boom") else ids.map { s(it, "u$it") }
            },
            byLogins = { emptyList() },
        )
        assertEquals(listOf(50, 100), batches.sorted())
        assertEquals(51, merged.size, "the Twitch follow and the 50 from the good batch")
    }
}
