package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.EmoteProvider

/** How a provider is named on screen: brand names, the same in every language. */
fun EmoteProvider.brandName(): String = when (this) {
    EmoteProvider.BTTV -> "BetterTTV"
    EmoteProvider.FFZ -> "FrankerFaceZ"
    EmoteProvider.SEVENTV -> "7TV"
    EmoteProvider.TWITCH -> "Twitch"
}

/**
 * The providers to tell the viewer about: those [down] that are switched on in
 * [enabled] (a provider the viewer turned off is not a problem), in a fixed order.
 */
fun visibleDownProviders(down: Set<EmoteProvider>, enabled: Set<EmoteProvider>): Set<EmoteProvider> =
    down.filterTo(LinkedHashSet()) { it in enabled && it != EmoteProvider.TWITCH }

/** "7TV emotes are not loading right now", or null when nothing is down. */
fun emoteHealthNotice(down: Set<EmoteProvider>): String? {
    val names = down.filter { it != EmoteProvider.TWITCH }.sortedBy { it.ordinal }.map { it.brandName() }
    if (names.isEmpty()) return null
    return tr(Str.EmotesProviderDown, "provider" to names.joinToString(", "))
}

