package com.puretv.twitch.core.api

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import kotlinx.coroutines.delay

/** Why a sign-in did not finish, in terms the viewer can act on. */
enum class SignInProblem {
    /** They pressed Cancel on twitch.tv/activate. */
    ACCESS_DENIED,
    /** The code ran out, or Twitch no longer knows it. Start again. */
    CODE_EXPIRED,
    /** The code's time was up with no answer. */
    TIMED_OUT,
    /** Twitch refused the request itself; its own words are in the detail. */
    REJECTED,
    /** Twitch is down or answered with something that is not its API. */
    SERVER,
    /** No answer at all: offline, DNS, a blocked connection. */
    NETWORK,
}

/** A sign-in request Twitch would not take, with what Twitch said. Never carries a code or token. */
class DeviceAuthException(val problem: SignInProblem, val status: Int?, val twitchMessage: String?) :
    Exception("sign-in $problem" + (status?.let { " ($it)" } ?: "") + (twitchMessage?.let { ": $it" } ?: ""))

sealed interface SignInOutcome {
    data class Signed(val token: TokenResponse) : SignInOutcome
    data class Failed(val problem: SignInProblem, val status: Int? = null, val twitchMessage: String? = null) : SignInOutcome
}

/**
 * The whole device sign-in, once, for every app: ask for a code, hand it to the
 * screen through [onCode], then poll until Twitch says yes, no, or the code runs
 * out. A few failed polls in a row are shrugged off (a network blip, a Twitch 5xx);
 * a run of them ends the sign-in with the right [SignInProblem] instead of polling
 * until the code expires with the viewer none the wiser.
 *
 * [requestCode] and [poll] are the two Twitch calls, so tests can run it without a network.
 */
suspend fun runDeviceSignIn(
    onCode: suspend (DeviceCodeResponse) -> Unit,
    requestCode: suspend () -> DeviceCodeResponse,
    poll: suspend (deviceCode: String) -> DevicePollResult,
    maxServerErrorsInARow: Int = 4,
    maxNetworkErrorsInARow: Int = 6,
): SignInOutcome {
    val device = try {
        requestCode()
    } catch (e: DeviceAuthException) {
        return SignInOutcome.Failed(e.problem, e.status, e.twitchMessage)
    }
    onCode(device)

    var intervalMs = device.intervalSeconds.coerceAtLeast(1) * 1_000
    val expiresMs = device.expiresInSeconds.coerceAtLeast(1) * 1_000
    var elapsedMs = 0L
    var serverErrors = 0
    var networkErrors = 0
    while (elapsedMs < expiresMs) {
        delay(intervalMs)
        elapsedMs += intervalMs
        when (val result = poll(device.deviceCode)) {
            is DevicePollResult.Success -> return SignInOutcome.Signed(result.token)
            DevicePollResult.Pending -> { serverErrors = 0; networkErrors = 0 }
            DevicePollResult.SlowDown -> { serverErrors = 0; networkErrors = 0; intervalMs += 5_000 }
            DevicePollResult.Denied -> return SignInOutcome.Failed(SignInProblem.ACCESS_DENIED)
            is DevicePollResult.Expired -> return SignInOutcome.Failed(SignInProblem.CODE_EXPIRED, twitchMessage = result.reason)
            is DevicePollResult.Rejected -> return SignInOutcome.Failed(SignInProblem.REJECTED, result.status, result.message)
            is DevicePollResult.ServerError -> {
                networkErrors = 0
                if (++serverErrors >= maxServerErrorsInARow) {
                    return SignInOutcome.Failed(SignInProblem.SERVER, result.status, result.message.ifBlank { null })
                }
            }
            DevicePollResult.NetworkError -> {
                serverErrors = 0
                if (++networkErrors >= maxNetworkErrorsInARow) return SignInOutcome.Failed(SignInProblem.NETWORK)
            }
        }
    }
    return SignInOutcome.Failed(SignInProblem.TIMED_OUT)
}

/**
 * What to paste into a bug report when sign-in fails: the outcome, what Twitch said, the
 * app and platform, and the scopes asked for. No codes, tokens or account names.
 */
fun signInDetails(
    failure: SignInOutcome.Failed?,
    appVersion: String,
    platform: String,
    scopes: String = TwitchConfig.SCOPES,
): String = buildString {
    appendLine("PureTV sign-in details")
    appendLine("App: $appVersion")
    appendLine("Platform: $platform")
    appendLine("Result: " + (failure?.problem?.name ?: "none"))
    failure?.status?.let { appendLine("Twitch status: $it") }
    failure?.twitchMessage?.takeIf { it.isNotBlank() }?.let { appendLine("Twitch message: $it") }
    appendLine("Scopes asked for: " + scopes.split(' ').filter { it.isNotBlank() }.joinToString(", "))
}

/** The line for the screen: what happened and what to do next, in the viewer's language. */
fun SignInOutcome.Failed.viewerMessage(): String = when (problem) {
    SignInProblem.ACCESS_DENIED -> tr(Str.SignInDenied)
    SignInProblem.CODE_EXPIRED -> tr(Str.SignInCodeExpired)
    SignInProblem.TIMED_OUT -> tr(Str.SignInTimedOut)
    SignInProblem.NETWORK -> tr(Str.SignInNetwork)
    SignInProblem.SERVER -> tr(Str.SignInServer)
    SignInProblem.REJECTED -> tr(Str.SignInRejected, "message" to (twitchMessage?.takeIf { it.isNotBlank() } ?: "status ${status ?: "unknown"}"))
}

/**
 * Runs [block] up to [times] times, [waitMs] apart, until it gives an answer. For the
 * "who am I" lookup right after sign-in: a session with no username would chat as an
 * anonymous viewer, so a blip is retried before it is called a failure.
 */
suspend fun <T : Any> retryLookup(times: Int = 3, waitMs: Long = 1_500, block: suspend () -> T?): T? {
    repeat(times) { attempt ->
        block()?.let { return it }
        if (attempt < times - 1) delay(waitMs)
    }
    return null
}

/**
 * Asks for a device code with every scope PureTV uses ([TwitchConfig.SCOPES]); when Twitch
 * refuses the request over a scope (the list is long, and one Twitch no longer offers would
 * otherwise fail every sign-in), asks again with only the ones chat and follows need
 * ([TwitchConfig.BASE_SCOPES]). The scopes that were used go to [onScopes], because the
 * polls that follow must name the same list. A session with fewer scopes still works: each
 * feature that needs another one says so and asks for a new sign-in.
 */
suspend fun requestCodeWithScopeFallback(
    request: suspend (scopes: String) -> DeviceCodeResponse,
    onScopes: (String) -> Unit,
): DeviceCodeResponse {
    onScopes(TwitchConfig.SCOPES)
    try {
        return request(TwitchConfig.SCOPES)
    } catch (e: DeviceAuthException) {
        val aboutScopes = e.problem == SignInProblem.REJECTED && e.twitchMessage?.contains("scope", ignoreCase = true) == true
        if (!aboutScopes) throw e
    }
    onScopes(TwitchConfig.BASE_SCOPES)
    return request(TwitchConfig.BASE_SCOPES)
}
