package com.puretv.twitch.core.repository

import com.puretv.twitch.core.api.HelixClip
import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.model.ClipInfo
import com.puretv.twitch.core.model.ClipPage
import com.puretv.twitch.core.model.ClipPeriod
import com.puretv.twitch.core.model.PlayableClip
import com.puretv.twitch.core.model.formatRfc3339Utc
import com.puretv.twitch.core.stream.TwitchClipClient
import io.ktor.util.date.getTimeMillis
import kotlin.coroutines.cancellation.CancellationException

/**
 * A channel's clips and playing one. The same split as [VodRepository]: signed
 * in, the list comes from Helix with real paging; signed out it comes from the
 * anonymous GQL directory, one page, because Helix refuses calls without a user
 * token. Playback is always the anonymous clip token, whoever is signed in.
 */
class ClipRepository(
    private val apiClient: TwitchApiClient,
    private val clipClient: TwitchClipClient,
    private val nowMs: () -> Long = { getTimeMillis() },
) {
    /**
     * Most viewed first, as Twitch ranks them. [broadcasterLogin] and
     * [broadcasterName] fill in what Helix leaves out of each clip (it only
     * carries ids), so a card can link back to its channel.
     */
    suspend fun clipsFor(
        broadcasterId: String,
        broadcasterLogin: String,
        period: ClipPeriod,
        first: Int = 20,
        after: String? = null,
    ): ClipPage {
        if (broadcasterId.isBlank()) return ClipPage(emptyList(), null)
        if (!apiClient.hasUserToken()) {
            // Anonymous cursors are refused, so a "next page" can only have come from Helix.
            if (after != null) return ClipPage(emptyList(), null)
            return ClipPage(clipClient.clipsForUser(broadcasterId, period, first), null)
        }
        // A Helix cursor belongs to the window it was issued for; re-reading the clock for
        // each page would slide started_at/ended_at under it and skip or repeat clips. So the
        // first page fixes the window's end and the cursor we hand out carries it along.
        val (windowEnd, helixAfter) = splitCursor(after)
        val now = windowEnd ?: nowMs()
        val start = period.startMs(now)
        val page = apiClient.getClips(
            broadcasterId = broadcasterId,
            startedAt = start?.let(::formatRfc3339Utc),
            endedAt = if (start != null) formatRfc3339Utc(now) else null,
            first = first,
            after = helixAfter,
        )
        val games = gameNames(page.clips)
        val cursor = page.cursor?.let { if (start != null) "$now$WINDOW_SEPARATOR$it" else it }
        return ClipPage(page.clips.map { it.toClipInfo(broadcasterLogin, games) }, cursor)
    }

    /** The window end a cursor of ours carries, if any, and the Helix cursor inside it. */
    private fun splitCursor(after: String?): Pair<Long?, String?> {
        if (after == null) return null to null
        val head = after.substringBefore(WINDOW_SEPARATOR, "")
        val end = head.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toLongOrNull()
        return if (end != null) end to after.substringAfter(WINDOW_SEPARATOR) else null to after
    }

    private companion object {
        // Not in base64 or base64url, so it never collides with a Helix cursor.
        const val WINDOW_SEPARATOR = '~'
    }

    /** The clip with its signed mp4s, or null when Twitch has no such clip. */
    suspend fun playableClip(slug: String): PlayableClip? =
        if (slug.isBlank()) null else clipClient.playableClip(slug)

    // A missing name only leaves a card without its category line, so a failed
    // lookup never takes the list down with it.
    private suspend fun gameNames(clips: List<HelixClip>): Map<String, String> = try {
        apiClient.getGamesByIds(clips.map { it.gameId }).associate { it.id to it.name }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyMap()
    }
}

internal fun HelixClip.toClipInfo(broadcasterLogin: String, gameNames: Map<String, String>): ClipInfo = ClipInfo(
    slug = id,
    title = title,
    broadcasterId = broadcasterId,
    broadcasterLogin = broadcasterLogin.lowercase(),
    broadcasterName = broadcasterName,
    creatorName = creatorName,
    gameName = gameNames[gameId].orEmpty(),
    viewCount = viewCount,
    durationSeconds = duration,
    createdAt = createdAt,
    thumbnailUrl = thumbnailUrl,
    vodId = videoId,
    vodOffsetSeconds = vodOffset?.takeIf { videoId.isNotBlank() && it >= 0 },
)
