package com.puretv.twitch.desktop.ui

/** Which screen of a window shows its live stream's video right now. */
internal enum class SurfaceOwner {
    /** No live stream is open. */
    NONE,

    /** The stream screen, full size. */
    STREAM_SCREEN,

    /** The mini player docked in the corner while the viewer looks at another page. */
    MINI_CARD,
}

/** Where the viewer went when the stream screen closed. */
internal enum class LeftFor {
    /** Another page of the app: Home, a channel, a category, Search, History, Settings. */
    BROWSING,

    /**
     * Another player (a past broadcast, a clip, multi-stream). A past broadcast plays on the
     * window's one player and multi-stream wants every stream in its grid, so the live stream
     * cannot carry on beside either.
     */
    ANOTHER_PLAYER,

    /** Playback was asked to stop: the sleep timer, the tray, the mini window's close, the window closing. */
    STOP,
}

/** The live stream a window has open ([login], null for none) and who shows its video. */
internal data class LiveDockState(val login: String? = null, val owner: SurfaceOwner = SurfaceOwner.NONE) {
    val docked: Boolean get() = owner == SurfaceOwner.MINI_CARD
}

/**
 * The state after a step, and what the host must do to match it: [start] a session for that
 * channel, and [end] the session for that one. A replaced stream has both: the new one is
 * started before the old one ends, so the old one's stop can never reach the new stream
 * (see PlayTicket).
 */
internal data class LiveDockStep(val state: LiveDockState, val start: String? = null, val end: String? = null)

/**
 * The rules of the in-app mini player, apart from Compose and the players so they can be
 * tested: when a live stream keeps playing in the corner, when it comes back to the stream
 * screen as the same session (no rebuffering, chat still there), and when it ends.
 *
 * With the setting off nothing ever docks: leaving the stream screen ends the stream, as it
 * always did.
 */
internal object LiveDock {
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
     * when the setting is [enabled], the viewer is only browsing, and the stream [playable]
     * (a stream that is offline or failed has nothing to keep playing); otherwise it ends.
     * A screen that was already replaced by another stream changes nothing.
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

/** The mini player's one key. */
internal object MiniPlayerKeys {
    /**
     * Space plays and pauses the mini player: a plain press (no modifier, not a key held
     * down), in this window, while no text field has the keyboard (Space is a space there).
     * Esc and every other key stay with the page under it.
     */
    fun togglesPlay(keyCode: Int, modifiers: Boolean, isRepeat: Boolean, typing: Boolean, windowHasKeys: Boolean): Boolean =
        keyCode == java.awt.event.KeyEvent.VK_SPACE && !modifiers && !isRepeat && !typing && windowHasKeys
}
