package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.model.ChannelEmote
import com.puretv.twitch.core.model.EmoteProvider

/** [TWITCH_USER] is the viewer's own Twitch emotes from other channels (subs, bits, follows). */
enum class EmoteSource { TWITCH_CHANNEL, TWITCH_USER, TWITCH_GLOBAL, BTTV, FFZ, SEVENTV }

/** [staticUrl]: a still of an animated emote for when animation is off (see [ChannelEmote.staticUrl]). */
data class PickableEmote(
    val code: String,
    val imageUrl: String,
    val animated: Boolean,
    val source: EmoteSource,
    val staticUrl: String? = null,
)

private fun sourceFor(e: ChannelEmote, twitchSource: EmoteSource): EmoteSource = when (e.provider) {
    EmoteProvider.TWITCH -> twitchSource
    EmoteProvider.BTTV -> EmoteSource.BTTV
    EmoteProvider.FFZ -> EmoteSource.FFZ
    EmoteProvider.SEVENTV -> EmoteSource.SEVENTV
}

/**
 * Stable order: channel Twitch, the viewer's own Twitch emotes ([twitchUser], see
 * [UserEmoteRepository]), channel third-party, Twitch globals, global third-party.
 * De-dupe by code (first wins, case-insensitive). Blank codes skipped.
 */
fun buildPickableEmotes(
    twitchChannel: List<ChannelEmote>,
    thirdPartyChannel: List<ChannelEmote>,
    twitchGlobal: List<ChannelEmote>,
    thirdPartyGlobal: List<ChannelEmote>,
    twitchUser: List<ChannelEmote> = emptyList(),
): List<PickableEmote> {
    val ordered =
        twitchChannel.map { it to EmoteSource.TWITCH_CHANNEL } +
        twitchUser.map { it to EmoteSource.TWITCH_USER } +
        thirdPartyChannel.map { it to EmoteSource.TWITCH_GLOBAL } +
        twitchGlobal.map { it to EmoteSource.TWITCH_GLOBAL } +
        thirdPartyGlobal.map { it to EmoteSource.TWITCH_GLOBAL }
    val seen = HashSet<String>()
    val out = ArrayList<PickableEmote>()
    for ((e, twitchSource) in ordered) {
        if (e.name.isBlank() || !seen.add(e.name.lowercase())) continue
        out += PickableEmote(e.name, e.url, e.animated, sourceFor(e, twitchSource), e.staticUrl)
    }
    return out
}
