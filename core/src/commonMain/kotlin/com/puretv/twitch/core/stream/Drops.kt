package com.puretv.twitch.core.stream

import com.puretv.twitch.core.model.StreamInfo

/** twitch.tv's own page for the campaigns a viewer can earn Drops from. */
const val DROPS_PAGE_URL = "https://www.twitch.tv/drops/campaigns"

/**
 * Whether the broadcaster has Drops switched on for this stream: Twitch lists a
 * `DropsEnabled` tag on it. Compared without case or spacing, since the tag comes
 * from different Twitch endpoints.
 *
 * It says only that the stream is part of a Drops campaign. Twitch credits Drops from
 * its own player and nowhere else, so watching here never earns one.
 */
val StreamInfo.dropsEnabled: Boolean
    get() = tags.any { tag -> tag.filterNot(Char::isWhitespace).equals("DropsEnabled", ignoreCase = true) }
