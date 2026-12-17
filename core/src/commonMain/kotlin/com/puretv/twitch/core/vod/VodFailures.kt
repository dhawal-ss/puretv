package com.puretv.twitch.core.vod

import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.stream.FailureKind
import com.puretv.twitch.core.stream.GqlPlaybackTokenException
import com.puretv.twitch.core.stream.GqlVideoMissingException
import com.puretv.twitch.core.stream.StreamFailures

/**
 * What a VOD player says when a video will not open. Built on [StreamFailures],
 * but worded for a video rather than a channel: usher's "not found" means the
 * video was deleted, not that a channel is offline, and a restricted VOD is a
 * subscriber-only one, which the anonymous playback token can never open.
 */
object VodFailures {
    // Read in the current UI language each time.
    val GONE: String get() = tr(Str.VodGone)
    val COULD_NOT_LOAD: String get() = tr(Str.VodCouldNotLoad)
    val SUBSCRIBERS_ONLY: String get() = tr(Str.VodSubscribersOnly)

    /**
     * What went wrong, independent of wording. The checks below compare these rather than
     * translated text: two catalogue reads a moment apart can straddle a language change,
     * and "gone" in one language never equals "gone" in another.
     */
    private enum class Kind { GONE, COULD_NOT_LOAD, SUBSCRIBERS_ONLY, OTHER }

    private fun kind(error: Throwable?): Kind {
        val failure = StreamFailures.classify(error)
        return when {
            failure.kind == FailureKind.RESTRICTED -> Kind.SUBSCRIBERS_ONLY
            failure.kind == FailureKind.OFFLINE -> Kind.GONE
            // GQL mints no token at all for a video that does not exist (any more), and says so
            // cleanly. A missing token WITH errors (integrity check, rate limit) is only a blip.
            failure.kind == FailureKind.UNKNOWN && error.hasCause<GqlVideoMissingException>() -> Kind.GONE
            failure.kind == FailureKind.UNKNOWN && error.hasCause<GqlPlaybackTokenException>() -> Kind.COULD_NOT_LOAD
            else -> Kind.OTHER
        }
    }

    fun message(error: Throwable?): String = when (kind(error)) {
        Kind.GONE -> GONE
        Kind.COULD_NOT_LOAD -> COULD_NOT_LOAD
        Kind.SUBSCRIBERS_ONLY -> SUBSCRIBERS_ONLY
        Kind.OTHER -> StreamFailures.classify(error).message()
    }

    /**
     * True only when Twitch has said the video does not exist (usher 404 / not found, or a clean
     * GQL answer with no video). Safe to forget the viewer's saved place for it; a transient
     * failure never counts, so nothing is deleted on a blip.
     */
    fun isConfirmedGone(error: Throwable?): Boolean = kind(error) == Kind.GONE

    /** True when trying again cannot help, so the screen offers Back instead of Retry. */
    fun isPermanent(error: Throwable?): Boolean = kind(error).let { it == Kind.GONE || it == Kind.SUBSCRIBERS_ONLY }

    private inline fun <reified T : Throwable> Throwable?.hasCause(): Boolean {
        var current = this
        var depth = 0
        while (current != null && depth < 8) {
            if (current is T) return true
            current = current.cause
            depth++
        }
        return false
    }
}
