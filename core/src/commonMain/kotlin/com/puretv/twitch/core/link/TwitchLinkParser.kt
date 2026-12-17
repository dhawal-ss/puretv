package com.puretv.twitch.core.link

import com.puretv.twitch.core.model.MAX_DURATION_PART
import com.puretv.twitch.core.model.parseTwitchDuration

/** Something a link asks PureTV to open. */
sealed interface TwitchLink {
    /** A channel (twitch.tv/<login>, or one of its tabs). */
    data class Channel(val login: String) : TwitchLink

    /** A past broadcast, optionally from [startSeconds] in (the `t` parameter). */
    data class Video(val id: String, val startSeconds: Long = 0) : TwitchLink

    /**
     * A clip, by its [slug]. [login] is the channel when the link names it
     * (clips.twitch.tv links don't); the clip lookup fills it in either way.
     */
    data class Clip(val slug: String, val login: String?) : TwitchLink
}

/**
 * Reads twitch.tv links and PureTV's own `puretv://` links. Pure, so the phone,
 * TV and desktop all agree on what a link means.
 *
 *   https://(www.|m.)twitch.tv/<login>[/videos|/about|/schedule|...]
 *   https://(www.|m.)twitch.tv/videos/<id>?t=1h2m3s
 *   https://(www.|m.)twitch.tv/<login>/clip/<slug>
 *   https://m.twitch.tv/clip/<slug>
 *   https://clips.twitch.tv/<slug>
 *   puretv://channel/<login>
 *   puretv://video/<id>?t=1h2m3s
 *   puretv://clip/<slug>
 *
 * The scheme may be left off (`twitch.tv/forsen`), which is how people paste
 * links into a command line. Anything else is null: an unknown link is ignored,
 * never guessed at.
 */
object TwitchLinkParser {
    const val SCHEME = "puretv"

    private val LOGIN = Regex("^[A-Za-z0-9_]{1,25}$")
    // [0-9], not \d: on some platforms \d also matches other scripts' digits.
    private val VIDEO_ID = Regex("^v?([0-9]{1,20})$")
    private val SLUG = Regex("^[A-Za-z0-9_-]{1,100}$")
    private val TWITCH_HOSTS = setOf("twitch.tv", "www.twitch.tv", "m.twitch.tv")
    private const val CLIPS_HOST = "clips.twitch.tv"

    // First path segments on twitch.tv that are site pages, not channels.
    private val RESERVED = setOf(
        "directory", "search", "settings", "subscriptions", "inventory", "wallet", "drops",
        "downloads", "jobs", "p", "turbo", "prime", "friends", "messages", "login", "signup",
        "logout", "user", "popout", "moderator", "embed", "store", "products", "broadcast",
        "dashboard", "following", "videos", "team", "event", "bits", "redeem", "creatorcamp",
    )

    fun isValidLogin(login: String): Boolean = LOGIN.matches(login)

    fun parse(raw: String): TwitchLink? {
        val text = raw.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val schemeEnd = text.indexOf("://")
        val scheme = if (schemeEnd >= 0) text.substring(0, schemeEnd).lowercase() else ""
        val rest = if (schemeEnd >= 0) text.substring(schemeEnd + 3) else text
        val withoutFragment = rest.substringBefore('#')
        val query = parseQuery(withoutFragment.substringAfter('?', ""))
        val hostAndPath = withoutFragment.substringBefore('?')
        // The host is what follows any user info (`user:pass@`): read up to the first
        // colon, `https://twitch.tv:x@evil.com/forsen` passed for a twitch.tv link. A
        // backslash is a path separator to browsers, so an authority with one is refused.
        val authority = hostAndPath.substringBefore('/')
        if ('\\' in authority) return null
        val host = authority.substringAfterLast('@').substringBefore(':').lowercase()
        val path = hostAndPath.substringAfter('/', "").split('/').filter { it.isNotEmpty() }

        return when (scheme) {
            SCHEME -> parsePureTv(host, path, query)
            "https", "http", "" -> when (host) {
                in TWITCH_HOSTS -> parseTwitch(path, query)
                CLIPS_HOST -> parseClipsHost(path, query)
                else -> null
            }
            else -> null
        }
    }

    /**
     * Seconds from a `t` value: "1h2m3s", "90s", "15m" or plain seconds "3723".
     * Null when it isn't one of those.
     */
    fun parseTimestamp(raw: String?): Long? {
        val t = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        // ASCII digits only (toLong takes other scripts' digits too), capped like the parts below.
        if (t.all { it in '0'..'9' }) return (t.toLongOrNull() ?: MAX_DURATION_PART).coerceAtMost(MAX_DURATION_PART)
        if (!Regex("^([0-9]+h)?([0-9]+m)?([0-9]+s)?$").matches(t)) return null
        return parseTwitchDuration(t)
    }

    private fun parsePureTv(host: String, path: List<String>, query: Map<String, String>): TwitchLink? {
        val value = path.firstOrNull() ?: return null
        return when (host) {
            "channel" -> login(value)?.let(TwitchLink::Channel)
            "video" -> video(value, query)
            "clip" -> value.takeIf(SLUG::matches)?.let { TwitchLink.Clip(it, null) }
            else -> null
        }
    }

    private fun parseTwitch(path: List<String>, query: Map<String, String>): TwitchLink? {
        val first = path.firstOrNull() ?: return null
        if (first.lowercase() == "videos") return path.getOrNull(1)?.let { video(it, query) }
        // The mobile site shares clips as m.twitch.tv/clip/<slug>, without the channel.
        // "clip" is never a channel there, so a bare /clip is nothing rather than a channel.
        if (first.lowercase() == "clip") {
            return path.getOrNull(1)?.takeIf(SLUG::matches)?.let { TwitchLink.Clip(it, null) }
        }
        if (first.lowercase() in RESERVED) return null
        val login = login(first) ?: return null
        return when (path.getOrNull(1)?.lowercase()) {
            "clip" -> path.getOrNull(2)?.takeIf(SLUG::matches)?.let { TwitchLink.Clip(it, login) }
                ?: TwitchLink.Channel(login)
            // The old /<login>/v/<id> and /<login>/video/<id> forms still turn up in chat logs.
            "v", "video" -> path.getOrNull(2)?.let { video(it, query) } ?: TwitchLink.Channel(login)
            else -> TwitchLink.Channel(login)
        }
    }

    private fun parseClipsHost(path: List<String>, query: Map<String, String>): TwitchLink? {
        val slug = when (path.firstOrNull()) {
            null -> null
            "embed" -> query["clip"]
            else -> path.first()
        }
        return slug?.takeIf(SLUG::matches)?.let { TwitchLink.Clip(it, null) }
    }

    private fun login(value: String): String? = value.takeIf(LOGIN::matches)?.lowercase()

    private fun video(value: String, query: Map<String, String>): TwitchLink.Video? {
        val id = VIDEO_ID.find(value)?.groupValues?.get(1) ?: return null
        return TwitchLink.Video(id, parseTimestamp(query["t"]) ?: 0)
    }

    private fun parseQuery(query: String): Map<String, String> =
        query.split('&').filter { it.isNotEmpty() }.associate { pair ->
            pair.substringBefore('=') to pair.substringAfter('=', "")
        }

    /** A PureTV link to [login]'s channel, for sharing or a desktop shortcut. */
    fun channelLink(login: String): String = "$SCHEME://channel/${login.lowercase()}"

    /** A PureTV link to video [id], from [startSeconds] in when that is past the start. */
    fun videoLink(id: String, startSeconds: Long = 0): String =
        "$SCHEME://video/$id" + if (startSeconds > 0) "?t=${formatTimestamp(startSeconds)}" else ""

    /** A PureTV link to clip [slug], so a second desktop launch can hand a clip to the running copy. */
    fun clipLink(slug: String): String = "$SCHEME://clip/$slug"

    /** "1h2m3s" style, as twitch.tv writes it. */
    fun formatTimestamp(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return buildString {
            if (h > 0) append(h).append('h')
            if (h > 0 || m > 0) append(m).append('m')
            append(sec).append('s')
        }
    }
}
