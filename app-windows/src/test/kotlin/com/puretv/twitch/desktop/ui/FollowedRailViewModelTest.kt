package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.follows.FollowRow
import com.puretv.twitch.core.follows.FollowedChannelsSource
import com.puretv.twitch.core.follows.FollowedList
import com.puretv.twitch.core.follows.FollowedRef
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FakeSource(var result: FollowedList, var fail: Boolean = false) : FollowedChannelsSource {
    var calls = 0
    var clears = 0
    override suspend fun load(userId: String, localPins: List<FollowedRef>, onLive: (FollowedList) -> Unit): FollowedList {
        calls++
        if (fail) throw RuntimeException("boom")
        onLive(result)
        return result
    }
    override fun clear() { clears++ }
}

private fun row(login: String, live: Boolean) = FollowRow(login, login, null, live, if (live) 5 else 0, "")

class FollowedRailViewModelTest {
    private val sample = FollowedList(live = listOf(row("alice", true)), offline = listOf(row("bob", false)))

    @Test fun loadPopulatesLiveAndOffline() = runTest {
        val src = FakeSource(sample)
        val vm = FollowedRailViewModel(src, loggedInUserId = { "u1" }, localPins = { emptyList() })
        vm.loadOnce()
        assertEquals(listOf("alice"), vm.state.value.live.map { it.login })
        assertEquals(listOf("bob"), vm.state.value.offline.map { it.login })
        assertTrue(vm.state.value.isLoggedIn)
        assertFalse(vm.state.value.errored)
    }

    @Test fun loggedOutClearsAndDoesNotCallSource() = runTest {
        val src = FakeSource(sample)
        val vm = FollowedRailViewModel(src, loggedInUserId = { null }, localPins = { emptyList() })
        vm.loadOnce()
        assertFalse(vm.state.value.isLoggedIn)
        assertTrue(vm.state.value.live.isEmpty())
        assertEquals(0, src.calls)
    }

    @Test fun errorKeepsLastKnownListAndFlagsErrored() = runTest {
        val src = FakeSource(sample)
        val vm = FollowedRailViewModel(src, loggedInUserId = { "u1" }, localPins = { emptyList() })
        vm.loadOnce()                 // succeeds, populates
        src.fail = true
        vm.loadOnce()                 // fails
        assertEquals(listOf("alice"), vm.state.value.live.map { it.login }, "keeps last-known live list")
        assertTrue(vm.state.value.errored)
    }

    @Test fun reloadReflectsCategoryChangesAndChannelsGoingLiveOrOffline() = runTest {
        val src = FakeSource(
            sample.copy(live = listOf(row("alice", true).copy(gameName = "Minecraft"), row("carol", true))),
        )
        val vm = FollowedRailViewModel(src, loggedInUserId = { "u1" }, localPins = { emptyList() })
        vm.loadOnce()
        assertEquals("Minecraft", vm.state.value.live.first().gameName)

        src.result = FollowedList(
            live = listOf(row("alice", true).copy(gameName = "Just Chatting"), row("bob", true)),
            offline = listOf(row("carol", false)),
        )
        vm.loadOnce()
        assertEquals(listOf("alice", "bob"), vm.state.value.live.map { it.login })
        assertEquals("Just Chatting", vm.state.value.live.first().gameName)
        assertEquals(listOf("carol"), vm.state.value.offline.map { it.login })
    }

    @Test fun toggleOfflineFlips() = runTest {
        val vm = FollowedRailViewModel(FakeSource(sample), loggedInUserId = { "u1" }, localPins = { emptyList() })
        assertFalse(vm.state.value.offlineExpanded)
        vm.toggleOffline()
        assertTrue(vm.state.value.offlineExpanded)
    }

    @Test fun loggedOutClearsTheSourceCache() = runTest {
        val src = FakeSource(sample)
        val vm = FollowedRailViewModel(src, loggedInUserId = { null }, localPins = { emptyList() })
        vm.loadOnce()
        assertTrue(src.clears >= 1, "a signed-out load must clear the source's profile cache")
        assertEquals(0, src.calls, "and it must not call load() while signed out")
    }
}
