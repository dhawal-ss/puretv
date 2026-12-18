package com.puretv.twitch.core.api

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DeviceSignInTest {
    private val code = DeviceCodeResponse("DEV", "ABCD-EFGH", "https://www.twitch.tv/activate?device-code=ABCD", 1800, 5)
    private val token = TokenResponse(accessToken = "AT", refreshToken = "RT", expiresInSeconds = 3600)

    private suspend fun run(
        polls: List<DevicePollResult>,
        request: suspend () -> DeviceCodeResponse = { code },
        shown: MutableList<DeviceCodeResponse> = mutableListOf(),
    ): SignInOutcome {
        val queue = ArrayDeque(polls)
        return runDeviceSignIn(
            onCode = { shown += it },
            requestCode = request,
            poll = { queue.removeFirstOrNull() ?: DevicePollResult.Pending },
        )
    }

    // ---- parsePollResult ----

    @Test fun pendingSlowDownAndSuccessAreRecognised() {
        assertEquals(DevicePollResult.Pending, DeviceAuth.parsePollResult("""{"status":400,"message":"authorization_pending"}""", 400))
        assertEquals(DevicePollResult.SlowDown, DeviceAuth.parsePollResult("""{"status":400,"message":"slow_down"}""", 400))
        val ok = DeviceAuth.parsePollResult("""{"access_token":"AT","refresh_token":"RT","expires_in":3600,"scope":[],"token_type":"bearer"}""", 200)
        assertIs<DevicePollResult.Success>(ok)
    }

    @Test fun cancellingOnTwitchIsDeniedNotExpired() {
        assertEquals(DevicePollResult.Denied, DeviceAuth.parsePollResult("""{"status":400,"message":"access_denied"}""", 400))
    }

    @Test fun anExpiredOrUnknownDeviceCodeIsExpired() {
        assertIs<DevicePollResult.Expired>(DeviceAuth.parsePollResult("""{"status":400,"message":"expired_token"}""", 400))
        assertIs<DevicePollResult.Expired>(DeviceAuth.parsePollResult("""{"status":400,"message":"invalid device code"}""", 400))
    }

    @Test fun aRefusalOfTheRequestKeepsTwitchsWordsInsteadOfBeingCalledExpired() {
        val r = DeviceAuth.parsePollResult("""{"status":400,"message":"invalid scope"}""", 400)
        assertEquals(DevicePollResult.Rejected(400, "invalid scope"), r)
    }

    @Test fun anErrorPageOrA5xxIsAServerErrorNotACrash() {
        assertIs<DevicePollResult.ServerError>(DeviceAuth.parsePollResult("<html>Bad gateway</html>", 502))
        assertIs<DevicePollResult.ServerError>(DeviceAuth.parsePollResult("""{"status":503,"message":"unavailable"}""", 503))
        assertIs<DevicePollResult.ServerError>(DeviceAuth.parsePollResult("", 200))
    }

    // ---- the device code request ----

    @Test fun aGoodCodeReplyParses() {
        val c = DeviceAuth.parseDeviceCodeResponse(
            """{"device_code":"D","user_code":"U","verification_uri":"https://www.twitch.tv/activate?device-code=U","expires_in":1800,"interval":5}""",
            200,
        )
        assertEquals("U", c.userCode)
    }

    @Test fun aRefusedCodeRequestIsReadableNotASerializationError() {
        val e = assertFailsWith<DeviceAuthException> {
            DeviceAuth.parseDeviceCodeResponse("""{"status":400,"message":"invalid client"}""", 400)
        }
        assertEquals(SignInProblem.REJECTED, e.problem)
        assertEquals(400, e.status)
        assertEquals("invalid client", e.twitchMessage)
    }

    @Test fun anErrorPageForTheCodeRequestIsAServerProblem() {
        val e = assertFailsWith<DeviceAuthException> { DeviceAuth.parseDeviceCodeResponse("<html>oops</html>", 502) }
        assertEquals(SignInProblem.SERVER, e.problem)
    }

    // ---- the whole run ----

    @Test fun signsInAfterAFewPendingPolls() = runTest {
        val shown = mutableListOf<DeviceCodeResponse>()
        val out = run(listOf(DevicePollResult.Pending, DevicePollResult.SlowDown, DevicePollResult.Success(token)), shown = shown)
        assertEquals(SignInOutcome.Signed(token), out)
        assertEquals(listOf(code), shown, "the screen is given the code before polling starts")
    }

    @Test fun cancellingOnTwitchEndsWithAccessDenied() = runTest {
        assertEquals(SignInOutcome.Failed(SignInProblem.ACCESS_DENIED), run(listOf(DevicePollResult.Pending, DevicePollResult.Denied)))
    }

    @Test fun anExpiredCodeEndsWithCodeExpired() = runTest {
        val out = run(listOf(DevicePollResult.Expired("expired_token")))
        assertEquals(SignInProblem.CODE_EXPIRED, (out as SignInOutcome.Failed).problem)
    }

    @Test fun aRefusalEndsAtOnceWithTwitchsMessage() = runTest {
        val out = run(listOf(DevicePollResult.Rejected(400, "invalid scope"))) as SignInOutcome.Failed
        assertEquals(SignInProblem.REJECTED, out.problem)
        assertEquals("invalid scope", out.twitchMessage)
    }

    @Test fun oneOrTwoBlipsAreForgiven() = runTest {
        val out = run(listOf(DevicePollResult.NetworkError, DevicePollResult.ServerError(502, ""), DevicePollResult.Success(token)))
        assertEquals(SignInOutcome.Signed(token), out)
    }

    @Test fun aRunOfNetworkFailuresEndsWithNetwork() = runTest {
        val out = run(List(10) { DevicePollResult.NetworkError })
        assertEquals(SignInProblem.NETWORK, (out as SignInOutcome.Failed).problem)
    }

    @Test fun aRunOfServerErrorsEndsWithServerAndItsStatus() = runTest {
        val out = run(List(10) { DevicePollResult.ServerError(503, "unavailable") }) as SignInOutcome.Failed
        assertEquals(SignInProblem.SERVER, out.problem)
        assertEquals(503, out.status)
    }

    @Test fun aFailedRequestForTheCodeEndsBeforeAnyPolling() = runTest {
        val shown = mutableListOf<DeviceCodeResponse>()
        val out = run(emptyList(), request = { throw DeviceAuthException(SignInProblem.NETWORK, null, "offline") }, shown = shown)
        assertEquals(SignInProblem.NETWORK, (out as SignInOutcome.Failed).problem)
        assertTrue(shown.isEmpty())
    }

    @Test fun neverGettingAnAnswerTimesOut() = runTest {
        val out = runDeviceSignIn(
            onCode = {},
            requestCode = { code.copy(expiresInSeconds = 30, intervalSeconds = 5) },
            poll = { DevicePollResult.Pending },
        )
        assertEquals(SignInProblem.TIMED_OUT, (out as SignInOutcome.Failed).problem)
    }

    // ---- sign-in details ----

    @Test fun theDetailsNameTheOutcomeAndScopesButNoSecrets() {
        val text = signInDetails(
            SignInOutcome.Failed(SignInProblem.REJECTED, 400, "invalid scope"),
            appVersion = "1.2.3", platform = "Android 14", scopes = "chat:read chat:edit",
        )
        assertTrue("Result: REJECTED" in text && "Twitch status: 400" in text && "Twitch message: invalid scope" in text)
        assertTrue("chat:read, chat:edit" in text && "1.2.3" in text && "Android 14" in text)
        assertFalse("token" in text.lowercase().replace("tokens", ""), text)
    }

    @Test fun aScopeRefusalFallsBackToTheBaseScopesAndRemembersThem() = runTest {
        val asked = mutableListOf<String>()
        var used = ""
        val got = requestCodeWithScopeFallback(
            request = { scopes ->
                asked += scopes
                if (scopes == TwitchConfig.SCOPES) throw DeviceAuthException(SignInProblem.REJECTED, 400, "invalid scope requested: moderator:read:followers")
                code
            },
            onScopes = { used = it },
        )
        assertEquals(code, got)
        assertEquals(listOf(TwitchConfig.SCOPES, TwitchConfig.BASE_SCOPES), asked)
        assertEquals(TwitchConfig.BASE_SCOPES, used, "the polls must name the scopes that were requested")
    }

    @Test fun anyOtherRefusalIsNotRetried() = runTest {
        var calls = 0
        val e = kotlin.test.assertFailsWith<DeviceAuthException> {
            requestCodeWithScopeFallback(
                request = { calls++; throw DeviceAuthException(SignInProblem.REJECTED, 400, "invalid client") },
                onScopes = {},
            )
        }
        assertEquals(1, calls)
        assertEquals(SignInProblem.REJECTED, e.problem)
        var networkCalls = 0
        kotlin.test.assertFailsWith<DeviceAuthException> {
            requestCodeWithScopeFallback(request = { networkCalls++; throw DeviceAuthException(SignInProblem.NETWORK, null, "scope timeout") }, onScopes = {})
        }
        assertEquals(1, networkCalls)
    }

    @Test fun theBaseScopesAreASubsetOfTheFullList() {
        val all = TwitchConfig.SCOPES.split(' ').toSet()
        assertTrue(TwitchConfig.BASE_SCOPES.split(' ').all { it in all })
    }
}

class RetryLookupTest {
    @Test fun aBlipIsRetriedAndTheAnswerUsed() = kotlinx.coroutines.test.runTest {
        var calls = 0
        val got = retryLookup(times = 3, waitMs = 10) { if (++calls < 3) null else "me" }
        assertEquals("me", got)
        assertEquals(3, calls)
    }

    @Test fun givingUpAfterTheLastTryIsNull() = kotlinx.coroutines.test.runTest {
        var calls = 0
        assertEquals(null, retryLookup<String>(times = 3, waitMs = 10) { calls++; null })
        assertEquals(3, calls)
    }

    @Test fun anImmediateAnswerDoesNotWait() = kotlinx.coroutines.test.runTest {
        var calls = 0
        retryLookup(times = 3, waitMs = 10_000) { calls++; "me" }
        assertEquals(1, calls)
    }
}
