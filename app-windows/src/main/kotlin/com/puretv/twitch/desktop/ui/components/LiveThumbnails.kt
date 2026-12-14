package com.puretv.twitch.desktop.ui.components

/**
 * A live stream's preview image at [width] x [height], from Twitch's `{width}x{height}`
 * template. Null when the template is blank (an offline channel).
 *
 * The preview URL of a channel never changes (live_user_name-440x248.jpg), and Coil's disk
 * cache serves a hit without revalidating, so a thumbnail could be hours or days old. Twitch
 * refreshes these about every five minutes; the URL carries the current five-minute bucket
 * so each new preview is a new cache entry. Avatars, box art and emotes keep their plain,
 * long-cached URLs.
 */
fun liveThumbnailUrl(template: String, width: Int, height: Int, nowMs: Long = System.currentTimeMillis()): String? {
    if (template.isBlank()) return null
    val url = template.replace("{width}", width.toString()).replace("{height}", height.toString())
    val separator = if ('?' in url) '&' else '?'
    return "$url${separator}t=${thumbnailBucket(nowMs)}"
}

/** The five-minute window [nowMs] falls in. */
internal fun thumbnailBucket(nowMs: Long): Long = nowMs / LIVE_THUMBNAIL_REFRESH_MS

/** How often Twitch renders a new live preview. */
const val LIVE_THUMBNAIL_REFRESH_MS = 5 * 60_000L
