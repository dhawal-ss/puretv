package com.puretv.twitch.core.clips

import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.model.ClipPage
import com.puretv.twitch.core.model.ClipPeriod
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClipListControllerTest {
    private fun clip(slug: String) = ClipInfo(slug, slug, "1", "a", "A", "", "", 0, 10.0, "", "")

    @Test fun loadsThenPagesAndDropsRepeats() = runTest {
        val calls = mutableListOf<Pair<ClipPeriod, String?>>()
        val c = ClipListController(this, { p, after ->
            calls += p to after
            if (after == null) ClipPage(listOf(clip("a"), clip("b")), "next") else ClipPage(listOf(clip("b"), clip("c")), null)
        })
        c.start()
        advanceUntilIdle()
        c.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("a", "b", "c"), c.state.value.clips.map { it.slug })
        assertEquals(listOf(ClipPeriod.LAST_7_DAYS to null, ClipPeriod.LAST_7_DAYS to "next"), calls)
        // No cursor left: nothing more is asked for.
        c.loadMore()
        advanceUntilIdle()
        assertEquals(2, calls.size)
    }

    @Test fun aLatePageForAnOldPeriodIsDropped() {
        val scope = TestScope(StandardTestDispatcher())
        val week = CompletableDeferred<ClipPage>()
        val c = ClipListController(scope, { p, _ ->
            if (p == ClipPeriod.LAST_7_DAYS) week.await() else ClipPage(listOf(clip("ever")), null)
        })
        c.start()
        scope.advanceUntilIdle()
        c.setPeriod(ClipPeriod.ALL_TIME)
        week.complete(ClipPage(listOf(clip("week")), null))
        scope.advanceUntilIdle()
        assertEquals(ClipPeriod.ALL_TIME, c.state.value.period)
        assertEquals(listOf("ever"), c.state.value.clips.map { it.slug })
    }

    @Test fun aFailureKeepsWhatIsShownAndRetryAsksAgain() = runTest {
        var fail = false
        val c = ClipListController(this, { _, after ->
            if (fail) error("net")
            ClipPage(listOf(clip(after ?: "first")), "more")
        })
        c.start()
        advanceUntilIdle()
        fail = true
        c.loadMore()
        advanceUntilIdle()
        assertTrue(c.state.value.failed)
        assertEquals(listOf("first"), c.state.value.clips.map { it.slug })
        fail = false
        c.retry()
        advanceUntilIdle()
        assertFalse(c.state.value.failed)
        assertEquals(listOf("first", "more"), c.state.value.clips.map { it.slug })
    }

    @Test fun anEmptyWindowSaysSo() = runTest {
        val c = ClipListController(this, { _, _ -> ClipPage(emptyList(), null) })
        c.start()
        advanceUntilIdle()
        assertTrue(c.state.value.isEmpty)
    }
}
