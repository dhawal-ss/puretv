package com.puretv.twitch.core

import kotlin.coroutines.cancellation.CancellationException

/**
 * [runCatching] that lets cancellation through. A coroutine whose scope was cancelled (a
 * view model cleared, a channel flipped away from) must stop where it is; with a plain
 * runCatching it took its cancellation for a failure and carried on, writing an error or
 * a stale answer into state nothing should touch any more.
 */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
