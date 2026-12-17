package com.puretv.twitch.core

import kotlinx.coroutines.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RunCatchingCancellableTest {
    @Test fun aValueAndAFailureAreCaughtLikeRunCatching() {
        assertEquals(3, runCatchingCancellable { 3 }.getOrNull())
        assertTrue(runCatchingCancellable<Int> { error("boom") }.isFailure)
    }

    @Test fun cancellationGoesThrough() {
        assertFailsWith<CancellationException> { runCatchingCancellable<Int> { throw CancellationException("cleared") } }
    }
}
