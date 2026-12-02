package com.puretv.twitch.core.api

import kotlinx.serialization.json.Json

/**
 * How every Twitch response is read (the shared Ktor client uses this).
 *
 * Twitch sometimes sends null where its docs promise a value, like `"tags": null`
 * on some streams. Without [Json.coerceInputValues] one such entry fails the whole
 * page, which is how the Grand Theft Auto VI category came to never load: with that
 * many streams, one of them always had null tags.
 */
val TwitchJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}
