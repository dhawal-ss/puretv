package com.puretv.twitch.desktop.platform

import com.puretv.twitch.core.link.TwitchLink
import com.puretv.twitch.core.link.TwitchLinkParser

/** What a launch asks PureTV to open. */
sealed interface LaunchOpen {
    /** `--channel`: that channel's stream, straight away. */
    data class Stream(val login: String) : LaunchOpen

    /** A bare twitch.tv or puretv:// link: looked up first (live or not, which video), then opened. */
    data class Link(val link: TwitchLink) : LaunchOpen
}

/**
 * Command-line options. `--channel <login>` (or `--channel=<login>`) opens that channel's
 * stream once the window is up, which lets a desktop launcher, a script or a smoke test
 * start straight on a stream. A twitch.tv or puretv:// link works too, either as the
 * `--channel` value or as a bare argument (what a browser or a file association hands
 * over). Links are read by core's [TwitchLinkParser], the same one the phone and TV use.
 * Anything that is not a valid Twitch login or link is ignored: only a parsed
 * [TwitchLink] is ever acted on, never the text it came from.
 */
object LaunchArgs {
    const val SHOW = "show"
    private const val CHANNEL_PREFIX = "channel:"
    private const val LINK_PREFIX = "link:"

    /** What this launch opens: `--channel` first, else the first bare link; null for neither. */
    fun open(args: Array<String>): LaunchOpen? {
        if (hasChannelFlag(args)) return channel(args)?.let(LaunchOpen::Stream)
        return link(args)?.let(LaunchOpen::Link)
    }

    /**
     * What a second launch hands the running copy (see SingleInstance): the channel to open,
     * a link rewritten in PureTV's own form, or just "show", so `--channel` and links work
     * whether or not PureTV is already open.
     */
    fun request(args: Array<String>): String = when (val o = open(args)) {
        is LaunchOpen.Stream -> CHANNEL_PREFIX + o.login
        is LaunchOpen.Link -> canonical(o.link)?.let { LINK_PREFIX + it } ?: SHOW
        null -> SHOW
    }

    /** The channel in a request from [request], validated again since the file is outside the app. */
    fun channelFromRequest(request: String): String? =
        request.trim().removePrefix(CHANNEL_PREFIX)
            .takeIf { request.trim().startsWith(CHANNEL_PREFIX) && TwitchLinkParser.isValidLogin(it) }
            ?.lowercase()

    /** The link in a request from [request], parsed again for the same reason. */
    fun linkFromRequest(request: String): TwitchLink? =
        request.trim().takeIf { it.startsWith(LINK_PREFIX) }?.removePrefix(LINK_PREFIX)?.let(TwitchLinkParser::parse)

    /**
     * The channel to open: from `--channel` (a login or a link), else from the first bare
     * argument that is a channel link. A clip link gives its channel here, since this
     * answers "which stream"; [open] plays a bare clip link as the clip itself.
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

    /** The first bare argument that is a twitch.tv or puretv:// link. */
    fun link(args: Array<String>): TwitchLink? =
        args.asSequence()
            .filterIndexed { index, arg -> !arg.startsWith("--") && args.getOrNull(index - 1) != "--channel" }
            .firstNotNullOfOrNull(TwitchLinkParser::parse)

    private fun hasChannelFlag(args: Array<String>): Boolean = args.any { it == "--channel" || it.startsWith("--channel=") }

    /** [link] as a puretv:// link the running copy parses again. */
    private fun canonical(link: TwitchLink): String? = when (link) {
        is TwitchLink.Channel -> TwitchLinkParser.channelLink(link.login)
        is TwitchLink.Video -> TwitchLinkParser.videoLink(link.id, link.startSeconds)
        is TwitchLink.Clip -> TwitchLinkParser.clipLink(link.slug)
    }

    private fun channelOf(link: TwitchLink?): String? = when (link) {
        is TwitchLink.Channel -> link.login
        is TwitchLink.Clip -> link.login
        else -> null
    }
}
