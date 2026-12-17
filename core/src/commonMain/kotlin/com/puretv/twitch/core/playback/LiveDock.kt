package com.puretv.twitch.core.playback

/** Which screen shows the live stream's video right now. */
enum class SurfaceOwner {
    /** No live stream is open. */
    NONE,

    /** The stream screen, full size. */
    STREAM_SCREEN,

    /** The mini player docked over the other pages while the viewer looks around. */
    MINI_CARD,
}

/** Where the viewer went when the stream screen closed. */
enum class LeftFor {
    /** Another page of the app: Home, a channel, a category, Search, History, Settings. */
    BROWSING,

    /**
     * Another player (a past broadcast, a clip, multi-stream). They play on the same player
     * (or, for multi-stream, want every stream in its grid), so the live stream cannot carry
     * on beside them.
     */
    ANOTHER_PLAYER,

    /** Playback was asked to stop: the sleep timer, the tray, a close button, the window closing. */
    STOP,
}

/** The live stream that is open ([login], null for none) and who shows its video. */
data class LiveDockState(val login: String? = null, val owner: SurfaceOwner = SurfaceOwner.NONE) {
    val docked: Boolean get() = owner == SurfaceOwner.MINI_CARD
}

/**
 * The state after a step, and what the host must do to match it: [start] a session for that
 * channel, and [end] the session for that one. A replaced stream has both: the new one is
 * started before the old one ends, so the old one's stop can never reach the new stream.
 */
data class LiveDockStep(val state: LiveDockState, val start: String? = null, val end: String? = null)

/**
 * The rules of the in-app mini player, shared by the desktop and phone apps and kept apart
 * from their UI and players so they can be tested: when a live stream keeps playing in the
 * mini player, when it comes back to the stream screen as the same session (no reload, chat
 * still there), and when it ends.
 *
 * With the setting off nothing ever docks: leaving the stream screen ends the stream, as it
 * always did.
 */
object LiveDock {
    /** The stream screen shows [login]: the docked session comes back, anything else is replaced. */
    fun showStream(state: LiveDockState, login: String): LiveDockStep {
        val shown = LiveDockState(login, SurfaceOwner.STREAM_SCREEN)
        return when {
            state.login.equals(login, ignoreCase = true) -> LiveDockStep(shown.copy(login = state.login))
            state.login == null -> LiveDockStep(shown, start = login)
            else -> LiveDockStep(shown, start = login, end = state.login)
        }
    }

    /**
     * The stream screen showing [login] closed because the viewer went to [leftFor]. It docks
     * when the setting is [enabled], the viewer is only browsing, and the stream is [playable]
     * (one that is offline or failed has nothing to keep playing); otherwise it ends. A screen
     * that was already replaced by another stream, or already docked, changes nothing.
     */
    fun leaveStream(
        state: LiveDockState,
        login: String,
        leftFor: LeftFor,
        enabled: Boolean,
        playable: Boolean,
    ): LiveDockStep {
        if (state.login == null || !state.login.equals(login, ignoreCase = true) || state.owner != SurfaceOwner.STREAM_SCREEN) {
            return LiveDockStep(state)
        }
        return if (enabled && playable && leftFor == LeftFor.BROWSING) {
            LiveDockStep(state.copy(owner = SurfaceOwner.MINI_CARD))
        } else {
            end(state)
        }
    }

    /** The mini player's close: the stream stops. */
    fun close(state: LiveDockState): LiveDockStep = if (state.docked) end(state) else LiveDockStep(state)

    /**
     * Another player opened while the mini player was up (a past broadcast from a channel page,
     * multi-stream from a notification): the docked stream gives way to it.
     */
    fun anotherPlayerOpened(state: LiveDockState): LiveDockStep = close(state)

    /** The setting was switched; turning it off closes a mini player that is up. */
    fun settingChanged(state: LiveDockState, enabled: Boolean): LiveDockStep =
        if (enabled) LiveDockStep(state) else close(state)

    /** The channel to open full size again from the mini player, or null when nothing is docked. */
    fun expandTarget(state: LiveDockState): String? = state.login.takeIf { state.docked }

    private fun end(state: LiveDockState) = LiveDockStep(LiveDockState(), end = state.login)
}
