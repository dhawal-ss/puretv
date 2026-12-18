package com.puretv.twitch.core.chat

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
}
