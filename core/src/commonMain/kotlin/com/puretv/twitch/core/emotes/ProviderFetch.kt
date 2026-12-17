package com.puretv.twitch.core.emotes

import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

/**
 * An emote provider answered with an error status. The shared client only turns
 * Helix errors into exceptions, so without this a 429 or 5xx JSON body from 7TV,
 * BTTV or FFZ decoded as an empty emote list, got cached and replaced a good one.
 */
class EmoteProviderException(val status: Int, url: String) : Exception("Emote provider answered HTTP $status for $url")

/**
 * The body of a GET to [url] as text. A 404 is null when [notFoundIsEmpty] (the
 * channel simply has no emotes there); any other non-2xx status throws
 * [EmoteProviderException] so the caller keeps what it already had.
 */
internal suspend fun HttpClient.providerText(
    url: String,
    notFoundIsEmpty: Boolean,
    configure: HttpRequestBuilder.() -> Unit = {},
): String? {
    val response = get(url, configure)
    if (notFoundIsEmpty && response.status == HttpStatusCode.NotFound) return null
    if (!response.status.isSuccess()) throw EmoteProviderException(response.status.value, url)
    return response.bodyAsText()
}

/**
 * Timeouts for 7TV's per-user payload. A big channel's runs to megabytes of JSON
 * (about 280 KB gzipped on the wire), and the shared client's 15 s request timeout
 * covers the whole body, so it failed on slow connections every time. A long
 * overall limit plus a socket timeout still catches a connection that stalls.
 */
internal fun HttpRequestBuilder.sevenTvUserTimeouts(request: Duration) {
    timeout {
        requestTimeoutMillis = request.inWholeMilliseconds
        socketTimeoutMillis = SEVENTV_USER_SOCKET_TIMEOUT.inWholeMilliseconds
    }
}

/** How long 7TV's per-user payload may take in all (see [sevenTvUserTimeouts]). */
internal val SEVENTV_USER_REQUEST_TIMEOUT: Duration = 60.seconds
private val SEVENTV_USER_SOCKET_TIMEOUT: Duration = 20.seconds

/**
 * [block]'s outcome as a [Result], like runCatching, except that cancellation is
 * rethrown: a caller that left (channel switched, screen closed) is not a provider
 * failure, and catching it kept cancelled loads running. Anything else, an
 * OutOfMemoryError on a huge payload included, is a failure, which is never cached
 * or persisted, so the next load tries again.
 */
internal inline fun <T> providerResult(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

/** Waits between the attempts of [retryingProvider]; three tries in all. */
internal val PROVIDER_RETRY_DELAYS: List<Duration> = listOf(500.milliseconds, 1500.milliseconds)

/**
 * [block] (one provider request) retried when the failure is probably momentary: a
 * 408, 425, 429 or 5xx answer, a dropped connection, a timeout. Other statuses (a
 * 403, a 400) will not change by asking again and are thrown at once. A timeout
 * is retried once only: it already cost the whole request timeout, and a third
 * try would keep chat waiting for minutes on a provider that is simply down.
 * Cancellation is never retried.
 */
internal suspend fun <T> retryingProvider(
    delays: List<Duration> = PROVIDER_RETRY_DELAYS,
    block: suspend () -> T,
): T {
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val timedOut = e is HttpRequestTimeoutException || e is SocketTimeoutException || e is ConnectTimeoutException
            val retryable = if (e is EmoteProviderException) e.status in RETRYABLE_STATUSES || e.status >= 500 else true
            if (!retryable || attempt >= delays.size || (timedOut && attempt >= 1)) throw e
            delay(delays[attempt++])
        }
    }
}

private val RETRYABLE_STATUSES = setOf(408, 425, 429)
