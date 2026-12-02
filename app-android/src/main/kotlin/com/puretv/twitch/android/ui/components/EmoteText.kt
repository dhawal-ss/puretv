package com.puretv.twitch.android.ui.components

/**
 * Twitch first-party emote CDN URL (dark, 2x), built from the emote id. The
 * `default` format serves the animated GIF for animated emotes and the still
 * PNG for the rest, so chat needs no per-emote format lookup.
 */
fun twitchEmoteUrl(id: String): String =
    "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/2.0"
