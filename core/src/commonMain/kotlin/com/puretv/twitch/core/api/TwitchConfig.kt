package com.puretv.twitch.core.api

/**
 * PureTV for Twitch — central Twitch endpoint & credential configuration.
 *
 * To run your own build:
 *   1. Register an application at https://dev.twitch.tv/console
 *   2. Set the OAuth Redirect URI to http://localhost:3000 (desktop) and
 *      puretv-twitch://auth (Android/TV)
 *   3. Generate a Client Secret (Twitch's authorization_code flow requires
 *      one even with PKCE — unlike most OAuth providers). Put it in a
 *      gitignored `secrets.properties` at the repo root as
 *      `twitch.client.secret=...` (or set the `TWITCH_CLIENT_SECRET` env var
 *      for CI). It is injected at build time via [TwitchSecrets] and is never
 *      committed — see `core/build.gradle.kts`.
 */
object TwitchConfig {
    const val CLIENT_ID = "0d3t2yyq8nxwbspxvxms81jcgq46l0"
    const val PLACEHOLDER_CLIENT_ID = "YOUR_CLIENT_ID_HERE"
    /**
     * Required by Twitch's /oauth2/token endpoint. Injected at build time from
     * `secrets.properties` / `TWITCH_CLIENT_SECRET` (never hardcoded here).
     */
    val CLIENT_SECRET = TwitchSecrets.CLIENT_SECRET
    const val PLACEHOLDER_CLIENT_SECRET = "PASTE_YOUR_CLIENT_SECRET_HERE"
    const val REDIRECT_URI_DESKTOP = "http://localhost:3000"
    const val REDIRECT_URI_MOBILE = "puretv-twitch://auth"
    /**
     * What a sign-in asks Twitch for. The first three are all PureTV asked for up
     * to 1.17 (desktop) and 1.5 (phone and TV); the rest back the chat commands and
     * the viewer's own emotes.
     *
     * Adding a scope here never signs anyone out. A token keeps the scopes it was
     * granted with: refreshing it sends no `scope` (see [DeviceAuth.refreshForm]),
     * so Twitch renews it as it was, nothing compares the stored token's scopes with
     * this list, and a session is only dropped when Twitch says the refresh token
     * itself is dead ([DeviceAuth.isRevokedRefreshMessage]). Older tokens simply
     * lack the new scopes: each feature that needs one checks
     * [TwitchApiClient.tokenInfo] or handles Helix's 401 "Missing scope" itself and
     * asks the viewer to sign out and back in.
     */
    /** What chat and the follow list need and nothing else: the sign-in falls back to this when Twitch refuses the full list. */
    const val BASE_SCOPES = "user:read:follows chat:read chat:edit user:read:emotes"

    const val SCOPES = "user:read:follows chat:read chat:edit " +
        "user:manage:whispers user:manage:blocked_users user:read:emotes " +
        "moderator:manage:banned_users moderator:manage:chat_messages moderator:manage:chat_settings " +
        "user:manage:chat_color moderator:manage:announcements moderator:read:followers " +
        "user:read:blocked_users"

    /**
     * Where a viewer types the device-flow code. Deliberately bare.
     *
     * The device-code response carries a `verification_uri` that already has the
     * code hung off it, and Twitch's pre-filled activate page frequently fails to
     * load. Opening it, or encoding it into the TV's QR, is what made sign-in
     * flaky. Every client points at this plain page instead and shows the code
     * separately for the viewer to type. Being a constant also means the TV can
     * draw its QR before Twitch has answered.
     */
    const val ACTIVATE_URL = "https://www.twitch.tv/activate"

    const val API_BASE = "https://api.twitch.tv/helix"
    const val AUTH_BASE = "https://id.twitch.tv/oauth2"
    const val IRC_ENDPOINT = "wss://irc-ws.chat.twitch.tv:443"
    const val GQL_ENDPOINT = "https://gql.twitch.tv/gql"

    /**
     * GQL client ID used by Twitch's own web client. It is not a secret —
     * it is sent by every browser session that loads twitch.tv — but it IS
     * the identifier Twitch uses to fingerprint non-browser clients, so it
     * is the first thing that may need rotating if requests start failing.
     */
    const val GQL_CLIENT_ID = "kimne78kx3ncx6brgo4mv6wki5h1ko"

    // NOTE: the PlaybackAccessToken operation is sent as a FULL INLINE GraphQL
    // query (see com.puretv.twitch.core.stream.PLAYBACK_ACCESS_TOKEN_QUERY), not
    // a persisted-query sha256Hash. Twitch rotates persisted hashes without
    // notice — a stale hash returns PersistedQueryNotFound and breaks all stream
    // resolution (GOTCHA #1). The inline query has no hash to invalidate.

    const val USHER_BASE = "https://usher.ttvnw.net/api/channel/hls"
    const val USHER_VOD_BASE = "https://usher.ttvnw.net/vod"

    fun authorizeUrl(redirectUri: String, codeChallenge: String, state: String): String {
        // Fail at OAuth-start time rather than letting Twitch reject the request
        // with a generic "invalid client" the user can't act on. Both placeholders
        // are shipped intentionally so the project builds out of the box — but
        // neither must ever reach a real authorize URL.
        check(CLIENT_ID != PLACEHOLDER_CLIENT_ID) {
            "TwitchConfig.CLIENT_ID is still the placeholder \"$PLACEHOLDER_CLIENT_ID\". " +
                "Register an app at https://dev.twitch.tv/console and replace the constant in " +
                "core/src/commonMain/kotlin/com/puretv/twitch/core/api/TwitchConfig.kt before signing in."
        }
        check(CLIENT_SECRET != PLACEHOLDER_CLIENT_SECRET) {
            "TwitchConfig.CLIENT_SECRET is still the placeholder. Generate a secret at " +
                "https://dev.twitch.tv/console/apps → Manage → New Secret, then paste it into " +
                "core/src/commonMain/kotlin/com/puretv/twitch/core/api/TwitchConfig.kt. " +
                "Twitch requires client_secret for the authorization_code flow even with PKCE."
        }
        return "$AUTH_BASE/authorize" +
            "?client_id=$CLIENT_ID" +
            "&redirect_uri=$redirectUri" +
            "&response_type=code" +
            "&scope=${SCOPES.replace(" ", "+")}" +
            "&code_challenge=$codeChallenge" +
            "&code_challenge_method=S256" +
            "&state=$state"
    }
}
