package com.puretv.twitch.desktop.platform

import com.puretv.twitch.core.link.TwitchLink
import com.puretv.twitch.core.link.TwitchLinkParser

/**
 * Command-line options. `--channel <login>` (or `--channel=<login>`) opens that channel's
 * stream once the window is up, which lets a desktop launcher, a script or a smoke test
 * start straight on a stream. A twitch.tv or puretv:// link works too, either as the
 * `--channel` value or as a bare argument (what a browser or a file association hands
 * over). Links are read by core's [TwitchLinkParser], the same one the phone and TV use.
 * Anything that is not a valid Twitch login or link is ignored.
 */
object LaunchArgs {
    const val SHOW = "show"
    private const val CHANNEL_PREFIX = "channel:"
    private const val LINK_PREFIX = "link:"

    /**
     * What a second launch hands the running copy (see SingleInstance): the channel to open,
     * a link to anything else (a video), or just "show", so `--channel` and links work
     * whether or not PureTV is already open.
     */
    fun request(args: Array<String>): String {
        channel(args)?.let { return CHANNEL_PREFIX + it }
        return when (val l = link(args)) {
            is TwitchLink.Video -> LINK_PREFIX + TwitchLinkParser.videoLink(l.id, l.startSeconds)
            else -> SHOW
        }
    }

    /** The channel in a request from [request], validated again since the file is outside the app. */
    fun channelFromRequest(request: String): String? =
        request.trim().removePrefix(CHANNEL_PREFIX)
            .takeIf { request.trim().startsWith(CHANNEL_PREFIX) && TwitchLinkParser.isValidLogin(it) }
            ?.lowercase()

    /** The link in a request from [request] (a video, for now), parsed again for the same reason. */
    fun linkFromRequest(request: String): TwitchLink? =
        request.trim().takeIf { it.startsWith(LINK_PREFIX) }?.removePrefix(LINK_PREFIX)?.let(TwitchLinkParser::parse)

    /**
     * The channel to open: from `--channel` (a login or a link), else from the first bare
     * argument that is a channel link. A clip link opens its channel, since clips don't
     * play in PureTV yet.
     */
    fun channel(args: Array<String>): String? {
        val i = args.indexOfFirst { it == "--channel" || it.startsWith("--channel=") }
        if (i >= 0) {
            val value = (if (args[i].startsWith("--channel=")) args[i].substringAfter('=') else args.getOrNull(i + 1))
                ?.trim() ?: return null
            if (TwitchLinkParser.isValidLogin(value)) return value.lowercase()
            return channelOf(TwitchLinkParser.parse(value))
        }
        return channelOf(link(args))
    }

    /**
     * The first bare argument that is a twitch.tv or puretv:// link. Desktop opens channel
     * links today (through [channel]); a [TwitchLink.Video] is here for the VOD screen to
     * pick up.
     */
    fun link(args: Array<String>): TwitchLink? =
        args.asSequence()
            .filterIndexed { index, arg -> !arg.startsWith("--") && args.getOrNull(index - 1) != "--channel" }
            .firstNotNullOfOrNull(TwitchLinkParser::parse)

    private fun channelOf(link: TwitchLink?): String? = when (link) {
        is TwitchLink.Channel -> link.login
        is TwitchLink.Clip -> link.login
        else -> null
    }
}
