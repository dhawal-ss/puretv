package com.puretv.twitch.desktop.ui

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.ClipInfo

/** Everything the VOD player needs at launch: the id to play, plus display
 *  metadata so a resume entry can be stored without an extra API call. */
data class VodLaunch(
    val vodId: String,
    val channelLogin: String,
    val title: String,
    val thumbnailUrl: String,
    /**
     * Where to start, in ms, when something asked for a place (a link's `t`, a
     * history entry); the resume offer is skipped then. Null opens as usual,
     * offering to resume from the saved position.
     */
    val startMs: Long? = null,
    /**
     * Set for a clip: the player runs in clip mode (an mp4, no chat replay, no
     * resume or history, an end card). Clips ride the VOD route so they get the
     * same player, shortcuts and immersive modes without a second screen to keep
     * in step with it.
     */
    val clip: ClipInfo? = null,
) {
    /** The key the player's view models are kept under; a clip's slug can't collide with a video id. */
    val playerKey: String get() = if (clip != null) "clip:${clip.slug}" else vodId

    companion object {
        fun forClip(clip: ClipInfo) = VodLaunch(
            vodId = clip.slug,
            channelLogin = clip.broadcasterLogin,
            title = clip.title,
            thumbnailUrl = clip.thumbnailUrl,
            clip = clip,
        )
    }
}

/**
 * A clip's broadcast from the moment the clip starts, for "Watch full video at this
 * moment"; null when the broadcast is gone or Twitch doesn't know where the clip is
 * in it. Opened at a set place, so the player skips its resume offer.
 */
fun ClipInfo.fullVideoLaunch(): VodLaunch? {
    val offset = vodOffsetSeconds ?: return null
    if (vodId.isBlank()) return null
    // The title is looked up by the player; the clip's own title is not the broadcast's.
    return VodLaunch(vodId = vodId, channelLogin = broadcasterLogin, title = "", thumbnailUrl = "", startMs = offset.coerceAtLeast(0) * 1000)
}

/** "xQc · clipped by someone", the line under a clip's title. */
fun clipByline(clip: ClipInfo): String = listOfNotNull(
    clip.broadcasterName.ifBlank { clip.broadcasterLogin }.takeIf { it.isNotBlank() },
    clip.creatorName.takeIf { it.isNotBlank() }?.let { tr(Str.ClippedBy, "name" to it) },
).joinToString("  ·  ")
