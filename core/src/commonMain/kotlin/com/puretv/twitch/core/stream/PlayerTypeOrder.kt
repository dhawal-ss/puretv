package com.puretv.twitch.core.stream

/**
 * The GQL `playerType`s every app asks Twitch for, in order: one for the
 * primary stream and the ones the ad blocker swaps to when the primary shows
 * an ad. Twitch targets ads by player type, so this order is most of what
 * decides how often a viewer meets one; it lives here, with its evidence,
 * rather than as constants spread over the resolver, the cache and the swap.
 *
 * The evidence (anonymous sessions, `platform=web`, `playerBackend=mediaplayer`):
 *  - A probe of 1,005 stream entries across nine player types: a pre-roll at
 *    entry on 42.5% of `site` entries, against 1.8% `embed`, 1.1% `frontpage`
 *    and 1.9% `popout`. Over long sessions, mid-roll pods per hour: `site`
 *    2.38, `embed` 0.03, `frontpage` 0.33, `popout` 0.38; `frontpage` and
 *    `popout` mostly share their pods (33 of 38), while `embed` was clean
 *    through 35 of `popout`'s 38. All four offered 1080p on ~97% of channels.
 *  - A re-check on 18 live channels (2026-12-13), minting exactly as the apps
 *    do: `embed`, `frontpage` and `popout` all served 1080p with no ad at
 *    entry; `site` served 1080p with an ad at entry on 5 of 18.
 *  - The live soak (`LiveSoakTest`, 2026-12-18): 57 entries per type across the
 *    top channels, ad in the first window on 0 `embed`, 0 `frontpage`, 1 `popout`,
 *    27 `site`. Over about 160 channel-minutes on `embed` no break appeared at all,
 *    and in 41 `site` breaks a cached `frontpage` backup was clean every time.
 *
 * Hence `embed` first, then `frontpage` (it shares fewer of `embed`'s rare
 * pods than `popout` does), then `popout`. `site` is left out: when the others
 * had an ad, it never did not. The [CAPPED] types also come back ad-free more
 * often than `site`, but at 480p or 360p, which is not a swap a viewer wants.
 */
object PlayerTypeOrder {
    /** The primary stream's player type. */
    const val PRIMARY = "embed"

    /** Tried in order when the primary's playlist shows an ad. */
    val BACKUPS: List<String> = listOf("frontpage", "popout")

    /** Player types Twitch caps at 480p (`thunderdome`) or 360p: never used. */
    val CAPPED: Set<String> = setOf("thunderdome", "autoplay", "picture-by-picture")
}
