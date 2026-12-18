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
    /**
     * A channel emote the viewer cannot use (not subscribed, not enough bits, and so on):
     * Twitch lists it in the channel's set, but a message with it renders as plain text.
     * Only set when the viewer's own emotes are known, so it never hides a usable one.
     */
    val locked: Boolean = false,
)

private fun sourceFor(e: ChannelEmote, twitchSource: EmoteSource): EmoteSource = when (e.provider) {
    EmoteProvider.TWITCH -> twitchSource
    EmoteProvider.BTTV -> EmoteSource.BTTV
    EmoteProvider.FFZ -> EmoteSource.FFZ
    EmoteProvider.SEVENTV -> EmoteSource.SEVENTV
}

/**
 * Stable order: channel Twitch (the ones the viewer can use first, then the locked ones), the viewer's own Twitch emotes ([twitchUser], see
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
    // Known only once the viewer's own emotes have loaded; before that nothing is called locked.
    val ownedIds = twitchUser.takeIf { it.isNotEmpty() }?.mapTo(HashSet()) { it.id }
    val seen = HashSet<String>()
    val out = ArrayList<PickableEmote>()
    for ((e, twitchSource) in ordered) {
        if (e.name.isBlank() || !seen.add(e.name.lowercase())) continue
        val locked = twitchSource == EmoteSource.TWITCH_CHANNEL && e.provider == EmoteProvider.TWITCH &&
            ownedIds != null && e.id !in ownedIds
        out += PickableEmote(e.name, e.url, e.animated, sourceFor(e, twitchSource), e.staticUrl, locked)
    }
    // The channel's emotes the viewer can use come before the ones locked to them.
    val (channel, rest) = out.partition { it.source == EmoteSource.TWITCH_CHANNEL }
    return channel.filter { !it.locked } + channel.filter { it.locked } + rest
}
