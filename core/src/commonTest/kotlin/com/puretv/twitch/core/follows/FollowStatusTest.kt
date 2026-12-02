package com.puretv.twitch.core.follows

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class FollowStatusTest {
    private class Harness {
        /** What Twitch says right now, by broadcaster id. */
        val twitch = mutableMapOf<String, Boolean>()

        /** What the cached follow list says (may lag [twitch]). */
        var cachedList = setOf<String>()

        /** Answers still to come from single checks before [twitch] is consulted (Helix lag). */
        val lagged = ArrayDeque<Boolean>()
        var failChecks = false
        var failList = false
        var singleChecks = 0
        var listReads = 0
        var invalidations = 0
        var localInvalidations = 0
        val local = InMemoryLocalFollowStore()

        val status = FollowStatus(
            checkOne = { _, id ->
                singleChecks++
                if (failChecks) error("network down")
                lagged.removeFirstOrNull() ?: (twitch[id] ?: false)
            },
            followedIds = {
                listReads++
                if (failList) error("network down")
                cachedList
            },
            onFollowsChanged = { invalidations++ },
            recheckDelay = 3.seconds,
            local = local,
            onLocalFollowsChanged = { localInvalidations++ },
        )
    }

    private fun lf(id: String, login: String) = LocalFollow(id, login, login)

    @Test fun singleCheckRecordsTheAnswer() = runTest {
        val h = Harness()
        h.twitch["42"] = true
        assertEquals(true, h.status.check("me", "42"))
        assertEquals(true, h.status.state.value.following("42"))
        assertEquals(0, h.status.changes.value, "a first answer is not a change")
        assertEquals(0, h.invalidations)
    }

    @Test fun failedCheckIsUnknownNotUnfollowed() = runTest {
        val h = Harness()
        h.twitch["42"] = true
        h.status.check("me", "42")
        h.failChecks = true
        assertNull(h.status.check("me", "42"))
        assertEquals(true, h.status.state.value.following("42"), "the previous answer stays")
        assertEquals(0, h.invalidations)
    }

    @Test fun aChangedAnswerInvalidatesCachesAndBumpsChanges() = runTest {
        val h = Harness()
        h.status.check("me", "42")
        h.twitch["42"] = true
        h.status.check("me", "42")
        assertEquals(1, h.status.changes.value)
        assertEquals(1, h.invalidations)
        h.status.check("me", "42")
        assertEquals(1, h.status.changes.value, "the same answer again is not another change")
    }

    @Test fun listFillsUnknownRowsWithOneRead() = runTest {
        val h = Harness()
        h.cachedList = setOf("1", "3")
        h.status.checkAll("me", listOf("1", "2", "3"))
        assertEquals(1, h.listReads)
        assertEquals(0, h.singleChecks, "search rows never cost a request each")
        val snap = h.status.state.value
        assertEquals(true, snap.following("1"))
        assertEquals(false, snap.following("2"))
        assertEquals(true, snap.following("3"))
    }

    @Test fun staleListNeverOverwritesASingleChannelAnswer() = runTest {
        val h = Harness()
        h.twitch["1"] = true
        h.status.check("me", "1")
        h.cachedList = emptySet() // cached before the follow
        h.status.checkAll("me", listOf("1"))
        assertEquals(true, h.status.state.value.following("1"))
        assertEquals(0, h.status.changes.value, "the list is never trusted to detect a change")
    }

    @Test fun failedListLeavesRowsUnknown() = runTest {
        val h = Harness()
        h.failList = true
        h.status.checkAll("me", listOf("1"))
        assertNull(h.status.state.value.following("1"))
    }

    @Test fun recheckAfterVisitSeesAFollowRightAway() = runTest {
        val h = Harness()
        h.status.check("me", "42")
        h.twitch["42"] = true
        val result = h.status.recheckAfterVisit("me", "42")
        assertEquals(FollowRecheck(before = false, after = true), result)
        assertTrue(result.changed)
        assertEquals(2, h.singleChecks, "no second try once the change shows")
        assertEquals(1, h.invalidations)
    }

    @Test fun recheckAfterVisitWaitsOutHelixLagOnce() = runTest {
        val h = Harness()
        h.status.check("me", "42")
        h.twitch["42"] = true
        h.lagged.addLast(false) // Helix still says "not following" on the first ask
        val started = testScheduler.currentTime
        val result = h.status.recheckAfterVisit("me", "42")
        assertTrue(result.changed)
        assertEquals(3_000, testScheduler.currentTime - started)
        assertEquals(3, h.singleChecks)
        assertEquals(1, h.status.changes.value)
    }

    @Test fun recheckAfterVisitWithNoChangeAsksTwiceAndReportsNoChange() = runTest {
        val h = Harness()
        h.status.check("me", "42")
        val result = h.status.recheckAfterVisit("me", "42")
        assertFalse(result.changed)
        assertEquals(3, h.singleChecks)
        assertEquals(0, h.invalidations)
    }

    @Test fun anotherAccountStartsFresh() = runTest {
        val h = Harness()
        h.twitch["42"] = true
        h.status.check("me", "42")
        h.twitch["42"] = false
        h.status.check("someone-else", "42")
        assertEquals(0, h.status.changes.value, "a different viewer's answer is not a change")
        assertEquals("someone-else", h.status.state.value.userId)
    }

    @Test fun clearForgetsEverything() = runTest {
        val h = Harness()
        h.twitch["42"] = true
        h.status.check("me", "42")
        h.status.clear()
        assertNull(h.status.state.value.following("42"))
    }

    @Test fun blankIdsAskNothing() = runTest {
        val h = Harness()
        assertNull(h.status.check("", "42"))
        assertNull(h.status.check("me", ""))
        h.status.checkAll("me", emptyList())
        assertEquals(0, h.singleChecks)
        assertEquals(0, h.listReads)
    }

    @Test fun followingInPureTvSavesAtOnceAndTellsListeners() = runTest {
        val h = Harness()
        h.status.followLocally(lf("42", "chan"))
        assertEquals(listOf("chan"), h.local.follows.value.map { it.login })
        assertEquals(1, h.status.changes.value)
        assertEquals(1, h.localInvalidations, "the live feed is dropped so Home picks it up")
        assertEquals(0, h.invalidations, "the Twitch list is not refetched for a PureTV follow")
        assertEquals(0, h.singleChecks, "no Twitch request at all")
        h.status.unfollowLocally("42", "chan")
        assertTrue(h.local.follows.value.isEmpty())
        assertEquals(2, h.status.changes.value)
    }

    @Test fun kindsCombineTwitchAndPureTv() = runTest {
        val h = Harness()
        h.local.add(lf("2", "local"))
        h.local.add(lf("3", "both"))
        h.twitch["3"] = true
        h.twitch["4"] = true
        listOf("1", "2", "3", "4").forEach { h.status.check("me", it) }
        val local = h.local.follows.value
        val snap = h.status.state.value
        assertEquals(FollowKind.NONE, snap.channel("1", "none", local).kind)
        assertEquals(FollowKind.PURETV, snap.channel("2", "local", local).kind)
        assertEquals(FollowKind.TWITCH, snap.channel("3", "both", local).kind)
        assertEquals(FollowKind.TWITCH, snap.channel("4", "twitch", local).kind)
        assertFalse(snap.channel("9", "unasked", local).known)
        assertTrue(snap.channel("9", "local", listOf(lf("9", "x"))).known, "a PureTV follow is known without Twitch")
    }

    @Test fun unfollowingOnTwitchAlsoDropsThePureTvCopy() = runTest {
        val h = Harness()
        h.local.add(lf("42", "chan"))
        h.twitch["42"] = true
        h.status.check("me", "42")
        h.twitch["42"] = false
        val result = h.status.recheckAfterVisit("me", "42", "chan")
        assertTrue(result.changed)
        assertTrue(h.local.follows.value.isEmpty(), "otherwise the channel would still look followed")
        assertEquals(1, h.localInvalidations)
    }

    @Test fun aPureTvFollowSurvivesATripThatChangedNothing() = runTest {
        val h = Harness()
        h.local.add(lf("42", "chan"))
        h.status.check("me", "42") // not on Twitch
        h.status.recheckAfterVisit("me", "42", "chan") // looked at Twitch, did not follow
        assertEquals(1, h.local.follows.value.size)
    }

    @Test fun aFailedRecheckNeverDropsThePureTvCopy() = runTest {
        val h = Harness()
        h.local.add(lf("42", "chan"))
        h.twitch["42"] = true
        h.status.check("me", "42")
        h.failChecks = true
        h.status.recheckAfterVisit("me", "42", "chan")
        assertEquals(1, h.local.follows.value.size)
    }

    @Test fun followingOnTwitchKeepsThePureTvCopy() = runTest {
        val h = Harness()
        h.local.add(lf("42", "chan"))
        h.status.check("me", "42")
        h.twitch["42"] = true
        h.status.recheckAfterVisit("me", "42", "chan")
        assertEquals(1, h.local.follows.value.size)
    }

    @Test fun importCountsOnlyNewFollows() = runTest {
        val h = Harness()
        h.local.add(lf("1", "a"))
        assertEquals(1, h.status.importLocal(listOf(lf("1", "a"), lf("2", "b"))))
        assertEquals(1, h.status.changes.value)
        assertEquals(0, h.status.importLocal(listOf(lf("2", "b"))))
        assertEquals(1, h.status.changes.value, "importing nothing new changes nothing")
    }

    @Test fun signOutKeepsPureTvFollows() = runTest {
        val h = Harness()
        h.status.followLocally(lf("1", "a"))
        h.status.clear()
        assertEquals(1, h.local.follows.value.size)
    }

    @Test fun channelUrlKeepsOnlyLoginCharacters() {
        assertEquals("https://www.twitch.tv/some_streamer42", FollowStatus.channelUrl("Some_Streamer42"))
        assertEquals("https://www.twitch.tv/evilx", FollowStatus.channelUrl("evil/?x"))
    }
}
