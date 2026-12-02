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
        )
    }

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

    @Test fun channelUrlKeepsOnlyLoginCharacters() {
        assertEquals("https://www.twitch.tv/some_streamer42", FollowStatus.channelUrl("Some_Streamer42"))
        assertEquals("https://www.twitch.tv/evilx", FollowStatus.channelUrl("evil/?x"))
    }
}
