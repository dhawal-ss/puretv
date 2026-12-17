package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.link.OpenTarget

/**
 * The screen an opened history entry (or link) lands on; null when there is nothing
 * to open. A video starts exactly where the target says, so its resume offer is skipped.
 */
internal fun OpenTarget.toRoute(): Route? = when (this) {
    is OpenTarget.Stream -> Route.Stream(login)
    is OpenTarget.Channel -> Route.Channel(login)
    is OpenTarget.Vod -> Route.Vod(
        VodLaunch(
            vodId = video.id,
            channelLogin = video.userLogin.lowercase(),
            title = video.title,
            thumbnailUrl = video.thumbnailUrl,
            startMs = startSeconds.coerceAtLeast(0) * 1000,
        ),
    )
    // Clips play in the VOD player, in its clip mode.
    is OpenTarget.Clip -> Route.Vod(VodLaunch.forClip(clip))
    is OpenTarget.Unavailable -> null
}

/**
 * The same, as a destination any window can be sent to (an opened link goes to the
 * window used last, like a go-live toast). Null when there is nothing to open.
 */
fun OpenTarget.toWindowDestination(): WindowDestination? = when (this) {
    is OpenTarget.Stream -> WindowDestination.Stream(login)
    is OpenTarget.Channel -> WindowDestination.Channel(login)
    is OpenTarget.Vod -> WindowDestination.Vod(
        videoId = video.id,
        channelLogin = video.userLogin.lowercase(),
        title = video.title,
        thumbnailUrl = video.thumbnailUrl,
        startMs = startSeconds.coerceAtLeast(0) * 1000,
    )
    is OpenTarget.Clip -> WindowDestination.Clip(clip)
    is OpenTarget.Unavailable -> null
}
