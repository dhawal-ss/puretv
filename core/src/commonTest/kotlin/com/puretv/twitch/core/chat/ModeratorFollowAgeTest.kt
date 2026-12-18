package com.puretv.twitch.core.chat

import com.puretv.twitch.core.api.ChannelFollower
import com.puretv.twitch.core.model.ChannelInfo
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModeratorFollowAgeTest {
    private val ids = mapOf("chan" to "10", "bob" to "20")

    private fun source(
        scope: Boolean = true,
        calls: MutableList<Pair<String, String>> = mutableListOf(),
        answer: suspend (String, String) -> FollowerLookup,
    ) = ModeratorFollowAge(
        hasScope = { scope },
        idOf = { ids[it] },
        lookup = { b, u -> calls += b to u; answer(b, u) },
    )

    @Test fun aFollowerGetsTheirDate() = runTest {
        val got = source { _, _ -> FollowerLookup.Following("2021-02-03T04:05:06Z") }.load("Bob", "Chan")
        assertEquals("2021-02-03T04:05:06Z", got?.followedAt)
        assertEquals(false, got?.definitelyNotFollowing)
    }

    @Test fun noEntryFromHelixReallyMeansNotFollowing() = runTest {
        val got = source { _, _ -> FollowerLookup.NotFollowing }.load("bob", "chan")
        assertNull(got?.followedAt)
        assertEquals(true, got?.definitelyNotFollowing)
    }

    @Test fun askedWithTheIdsOfTheChannelAndTheUser() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        source(calls = calls) { _, _ -> FollowerLookup.NotFollowing }.load("bob", "chan")
        assertEquals(listOf("10" to "20"), calls)
    }

    @Test fun withoutTheScopeNothingIsAsked() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        assertNull(source(scope = false, calls = calls) { _, _ -> FollowerLookup.NotFollowing }.load("bob", "chan"))
        assertTrue(calls.isEmpty())
    }

    @Test fun anUnknownUserIsLeftToTheOtherLookup() = runTest {
        assertNull(source { _, _ -> FollowerLookup.NotFollowing }.load("nobody", "chan"))
    }

    @Test fun aRefusalIsRememberedPerChannel() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val s = source(calls = calls) { _, _ -> FollowerLookup.Refused }
        assertNull(s.load("bob", "chan"))
        assertNull(s.load("bob", "chan"))
        assertEquals(1, calls.size, "not a moderator there: do not ask for every card")
    }

    @Test fun aNetworkErrorIsNotRememberedAsARefusal() = runTest {
        var fail = true
        val s = source { _, _ -> if (fail) error("offline") else FollowerLookup.NotFollowing }
        assertNull(s.load("bob", "chan"))
        fail = false
        assertEquals(true, s.load("bob", "chan")?.definitelyNotFollowing)
    }

    @Test fun theCardSaysNotFollowingOnlyWhenTwitchDid() = runTest {
        val loader = ChatUserCardLoader(
            profile = { ChannelInfo(id = "20", login = "bob", displayName = "Bob") },
            followAge = { _, _ -> FollowAgeClient.FollowAge(followedAt = null, definitelyNotFollowing = true) },
        )
        var card: ChatUserCard? = ChatUserCard("bob", "bob", "")
        loader.fill(card!!, "chan") { change -> card = card.updatedFor("bob", change) }
        assertEquals(true, card!!.followKnown)
        assertNull(card!!.followedAt)
    }

    // Helix lists followers only to the broadcaster and moderators; a regular viewer with the
    // scope gets 200 and an empty list. That must never read as "not following".
    @Test fun anEmptyListForARegularViewerIsUnknown() = runTest {
        assertEquals(FollowerLookup.Withheld, followerLookupOf(emptyList(), viewerId = "99", broadcasterId = "10"))
        assertNull(source { _, _ -> FollowerLookup.Withheld }.load("bob", "chan"))
    }

    @Test fun anEmptyListForTheBroadcasterIsNotFollowing() {
        assertEquals(FollowerLookup.NotFollowing, followerLookupOf(emptyList(), viewerId = "10", broadcasterId = "10"))
    }

    @Test fun anEmptyListWithoutAKnownViewerIsUnknown() {
        assertEquals(FollowerLookup.Withheld, followerLookupOf(emptyList(), viewerId = null, broadcasterId = "10"))
        assertEquals(FollowerLookup.Withheld, followerLookupOf(emptyList(), viewerId = "", broadcasterId = ""))
    }

    @Test fun anEntryIsAFollowDate() {
        assertEquals(
            FollowerLookup.Following("2020-01-01T00:00:00Z"),
            followerLookupOf(listOf(ChannelFollower("20", "bob", "2020-01-01T00:00:00Z")), viewerId = "99", broadcasterId = "10"),
        )
    }

    @Test fun aWithheldListIsAskedAgainNextTime() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val s = source(calls = calls) { _, _ -> FollowerLookup.Withheld }
        s.load("bob", "chan")
        s.load("bob", "chan")
        assertEquals(2, calls.size, "a moderator still gets dates for the people who follow")
    }
}
