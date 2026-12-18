package com.puretv.twitch.core.api

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.parameters
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Response from POST /oauth2/device. */
data class DeviceCodeResponse(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Long,
    val intervalSeconds: Long,
)

/** Outcome of a single poll of POST /oauth2/token. */
sealed interface DevicePollResult {
    data class Success(val token: TokenResponse) : DevicePollResult
    data object Pending : DevicePollResult            // authorization_pending — keep polling
    data object SlowDown : DevicePollResult           // defensive: widen the interval
    data class Expired(val reason: String) : DevicePollResult  // invalid/expired — restart
    /** The viewer pressed Cancel (or Deny) on twitch.tv/activate. */
    data object Denied : DevicePollResult
    /** Twitch refused the request itself (bad client, bad scope, ...): not worth polling on. */
    data class Rejected(val status: Int?, val message: String) : DevicePollResult
    /** A 5xx or a reply that is not Twitch's JSON at all (an error page): worth a few more tries. */
    data class ServerError(val status: Int?, val message: String) : DevicePollResult
    /** The request never got an answer (offline, DNS, timeout): worth a few more tries. */
    data object NetworkError : DevicePollResult
}

/**
 * Twitch Device Code Grant flow (public client — no client_secret). Used by the
 * desktop app instead of the authorization_code + loopback flow. Pure helpers
 * (form builders + parsers) are unit-tested; the suspend wrappers are thin.
 */
object DeviceAuth {

    private const val DEVICE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Serializable
    private data class DeviceCodeDto(
        @SerialName("device_code") val deviceCode: String,
        @SerialName("user_code") val userCode: String,
        @SerialName("verification_uri") val verificationUri: String,
        @SerialName("expires_in") val expiresIn: Long = 0,
        val interval: Long = 5,
    )

    fun parseDeviceCode(body: String): DeviceCodeResponse {
        val dto = json.decodeFromString(DeviceCodeDto.serializer(), body)
        return DeviceCodeResponse(dto.deviceCode, dto.userCode, dto.verificationUri, dto.expiresIn, dto.interval)
    }

    fun parsePollResult(body: String, httpStatus: Int? = null): DevicePollResult {
        // Success bodies carry a token (access_token is required on TokenResponse,
        // so decoding a {status,message} envelope throws and falls through).
        runCatching { json.decodeFromString(TokenResponse.serializer(), body) }
            .getOrNull()
            ?.takeIf { it.accessToken.isNotBlank() }
            ?.let { return DevicePollResult.Success(it) }

        val envelope = parseEnvelope(body)
        // Not Twitch's JSON at all (an error page from a proxy or an outage), or a 5xx.
        if (envelope == null || (httpStatus ?: envelope.status ?: 0) >= 500) {
            return DevicePollResult.ServerError(httpStatus ?: envelope?.status, envelope?.message.orEmpty())
        }
        val message = envelope.message.lowercase()
        return when {
            message.contains("authorization_pending") -> DevicePollResult.Pending
            message.contains("slow") -> DevicePollResult.SlowDown
            message.contains("access_denied") || message.contains("denied") -> DevicePollResult.Denied
            // Twitch words these "invalid device code" / "expired_token" (and the RFC's expired_token).
            message.contains("expired") || message.contains("invalid device code") || message.contains("invalid_grant") ->
                DevicePollResult.Expired(message.ifBlank { "device authorization expired" })
            else -> DevicePollResult.Rejected(httpStatus ?: envelope.status, envelope.message.ifBlank { "request refused" })
        }
    }

    /** Twitch's `{"status":400,"message":"..."}` error body, or null when [body] is not that. */
    internal fun parseEnvelope(body: String): TwitchErrorEnvelope? = runCatching {
        val obj = json.parseToJsonElement(body).jsonObject
        TwitchErrorEnvelope(
            status = obj["status"]?.jsonPrimitive?.content?.toIntOrNull(),
            message = obj["message"]?.jsonPrimitive?.content.orEmpty(),
        )
    }.getOrNull()

    internal data class TwitchErrorEnvelope(val status: Int?, val message: String)

    fun deviceCodeForm(clientId: String, scopes: String): List<Pair<String, String>> =
        listOf("client_id" to clientId, "scopes" to scopes)

    fun pollForm(clientId: String, deviceCode: String, scopes: String): List<Pair<String, String>> =
        listOf(
            "client_id" to clientId,
            "device_code" to deviceCode,
            "grant_type" to DEVICE_GRANT_TYPE,
            "scopes" to scopes,
        )

    /**
     * Refresh form. Unlike the device-code REQUEST and POLL (which are genuine
     * public-client calls and must NOT carry a secret), Twitch's /oauth2/token
     * refresh endpoint requires `client_secret` for a *confidential* client —
     * which this app is (it ships and uses a secret for the PKCE/auth-code flow,
     * see [TwitchConfig.CLIENT_SECRET] and [PkceAuth.refreshToken]). Omitting it
     * here made every refresh fail with a `{status,message}` envelope ->
     * [TokenRefreshException] -> the desktop store cleared the session, forcing a
     * re-login on (essentially) every launch once the ~4h access token went stale.
     * Twitch ignores the secret for a public client, so sending it is safe either
     * way.
     */
    fun refreshForm(clientId: String, refreshToken: String, clientSecret: String): List<Pair<String, String>> =
        listOf(
            "client_id" to clientId,
            "client_secret" to clientSecret,
            "grant_type" to "refresh_token",
            "refresh_token" to refreshToken,
        )

    /**
     * Asks Twitch for a device code. A failure is a [DeviceAuthException] naming what
     * went wrong ([SignInProblem]) with Twitch's own words, never a serialization error.
     */
    suspend fun requestDeviceCode(
        http: HttpClient,
        clientId: String = TwitchConfig.CLIENT_ID,
        scopes: String = TwitchConfig.SCOPES,
    ): DeviceCodeResponse {
        val response = try {
            http.submitForm(
                url = "${TwitchConfig.AUTH_BASE}/device",
                formParameters = parameters { deviceCodeForm(clientId, scopes).forEach { (k, v) -> append(k, v) } },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw DeviceAuthException(SignInProblem.NETWORK, null, e.message)
        }
        return parseDeviceCodeResponse(response.bodyAsText(), response.status.value)
    }

    /** [parseDeviceCode] for a whole reply: a readable [DeviceAuthException] instead of a decoding error. */
    internal fun parseDeviceCodeResponse(body: String, httpStatus: Int): DeviceCodeResponse {
        runCatching { parseDeviceCode(body) }.getOrNull()?.takeIf { it.deviceCode.isNotBlank() }?.let { return it }
        val envelope = parseEnvelope(body)
        val status = envelope?.status ?: httpStatus
        val problem = if (envelope == null || status >= 500) SignInProblem.SERVER else SignInProblem.REJECTED
        throw DeviceAuthException(problem, status, envelope?.message)
    }

    /** One poll. Never throws: a reply that cannot be read or sent comes back as a [DevicePollResult]. */
    suspend fun pollOnce(
        http: HttpClient,
        deviceCode: String,
        clientId: String = TwitchConfig.CLIENT_ID,
        scopes: String = TwitchConfig.SCOPES,
    ): DevicePollResult {
        val response = try {
            http.submitForm(
                url = "${TwitchConfig.AUTH_BASE}/token",
                formParameters = parameters { pollForm(clientId, deviceCode, scopes).forEach { (k, v) -> append(k, v) } },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return DevicePollResult.NetworkError
        }
        return parsePollResult(response.bodyAsText(), response.status.value)
    }

    suspend fun refreshToken(
        http: HttpClient,
        refreshToken: String,
        clientId: String = TwitchConfig.CLIENT_ID,
        clientSecret: String = TwitchConfig.CLIENT_SECRET,
    ): TokenResponse {
        val response = http.submitForm(
            url = "${TwitchConfig.AUTH_BASE}/token",
            formParameters = parameters { refreshForm(clientId, refreshToken, clientSecret).forEach { (k, v) -> append(k, v) } },
        )
        return parseRefreshResponse(response.bodyAsText())
    }

    /**
     * Decode a /oauth2/token refresh response. Twitch returns a `{status,message}`
     * envelope (no `access_token`) when the refresh token is invalid/expired/
     * revoked; decoding that as a [TokenResponse] throws an opaque
     * `MissingFieldException`. Read the body once and surface a clean, typed
     * [TokenRefreshException] so callers can route to a re-login prompt
     * (audit F4).
     */
    internal fun parseRefreshResponse(body: String): TokenResponse {
        runCatching { json.decodeFromString(TokenResponse.serializer(), body) }
            .getOrNull()
            ?.takeIf { it.accessToken.isNotBlank() }
            ?.let { return it }

        val message = runCatching {
            json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content
        }.getOrNull().orEmpty()
        throw TokenRefreshException(
            message = message.ifBlank { "refresh token rejected" },
            revoked = isRevokedRefreshMessage(message),
        )
    }

    /**
     * True only when Twitch is saying the refresh token itself is dead (revoked,
     * expired, already rotated away): `{"status":400,"message":"Invalid refresh token"}`.
     * Every other refusal is about the request, not the session. The one that
     * mattered in practice is `{"status":403,"message":"invalid client secret"}`
     * from a build that shipped without the real secret: treating that as a
     * revoked session signed every Windows user out about four hours after they
     * signed in, even though their refresh token was perfectly good.
     */
    internal fun isRevokedRefreshMessage(message: String): Boolean =
        message.contains("invalid refresh token", ignoreCase = true)
}

/**
 * Thrown when a token refresh fails. [revoked] separates a dead refresh token
 * (the user has to sign in again) from a refusal of the request itself, such as
 * a bad client secret, where the stored session is still valid and must be kept.
 */
class TokenRefreshException(message: String, val revoked: Boolean = false) : Exception(message)
