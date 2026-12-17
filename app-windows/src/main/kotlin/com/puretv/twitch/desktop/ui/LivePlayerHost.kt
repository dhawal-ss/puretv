package com.puretv.twitch.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.puretv.twitch.core.playback.LeftFor
import com.puretv.twitch.core.playback.LiveDock
import com.puretv.twitch.core.playback.LiveDockState
import com.puretv.twitch.core.playback.LiveDockStep
import com.puretv.twitch.core.playback.SurfaceOwner
import com.puretv.twitch.desktop.player.MpvPlayer
import com.puretv.twitch.desktop.player.SharedVideoSurface
import com.puretv.twitch.desktop.player.WindowPlayback

/**
 * What a [LivePlayerHost] needs to know of a session. [StreamViewModel] in the app; the
 * tests use a stand-in.
 */
internal class LiveSessionOps<S : Any>(
    val start: (login: String) -> S,
    val end: (S) -> Unit,
    /** True while there is a stream worth keeping in the mini player (not offline, not failed). */
    val playable: (S) -> Boolean,
    /** The video surface was made again: start the stream again on it (see [SharedVideoSurface.onReplaced]). */
    val restartOnNewSurface: (S) -> Unit = {},
)

/**
 * Owns a window's live stream, so it can outlive the stream screen.
 *
 * The stream (its [StreamViewModel]: the player session, chat, watch history) used to belong
 * to the stream screen and ended the moment the viewer left it. It belongs here now, one per
 * window, and both the stream screen and the mini player docked in the corner show the same
 * session: going back to the stream from the mini player picks up the very same stream and
 * chat, with no reload. The video surface is shared the same way (see [SharedVideoSurface]):
 * one Canvas moves between the two places.
 *
 * What happens on each move is decided by [LiveDock]; this class only carries it out. With
 * Settings > Playback > mini player off ([enabled] false) nothing docks, and the session ends
 * when the stream screen closes, as it always did.
 *
 * [leftFor] says where the window is going when the stream screen closes. UI thread only.
 */
@Stable
internal class LivePlayerHost<S : Any>(
    private val ops: LiveSessionOps<S>,
    private val newSurface: () -> SharedVideoSurface,
    private val leftFor: () -> LeftFor,
    private val enabled: () -> Boolean,
) {
    // The source of truth, changed during composition too (a stream screen taking a session).
    private var dock = LiveDockState()
    private var session: S? = null
    private var surface: SharedVideoSurface? = null

    // Set before a move that must stop the stream rather than dock it (see [stopOnLeave]).
    private var stopNext = false

    /**
     * The docked session for the mini player to show, or null. Snapshot state for composition,
     * written only outside it (in effects and event handlers), so a screen taking the session
     * during composition never writes back into a screen already composed.
     */
    var docked: S? by mutableStateOf(null)
        private set

    /** Who shows the live stream's video now. */
    val owner: SurfaceOwner get() = dock.owner

    /** The session for the stream screen showing [login]: the docked one if it is that channel, else a new one. */
    fun acquire(login: String): S {
        apply(LiveDock.showStream(dock, login), publishNow = false)
        stopNext = false
        return checkNotNull(session)
    }

    /** The stream screen is up with [session]: the mini player, if it was showing it, is gone. */
    fun shown(session: S) {
        if (session === this.session) publish()
    }

    /** The stream screen showing [session] closed: dock it or end it (see [LiveDock.leaveStream]). */
    fun screenLeft(session: S) {
        val login = dock.login
        if (session !== this.session || login == null) return
        val why = if (stopNext) LeftFor.STOP else leftFor()
        stopNext = false
        apply(LiveDock.leaveStream(dock, login, why, enabled(), ops.playable(session)))
    }

    /** The next time the stream screen closes, the stream stops instead of docking. */
    fun stopOnLeave() {
        stopNext = true
    }

    /** The mini player's close button: the stream stops. */
    fun close() = apply(LiveDock.close(dock))

    /** Another player opened (a past broadcast, multi-stream): a docked stream gives way. */
    fun anotherPlayerOpened() = apply(LiveDock.anotherPlayerOpened(dock))

    fun settingChanged(enabled: Boolean) = apply(LiveDock.settingChanged(dock, enabled))

    /** The channel the mini player returns to full size, or null when nothing is docked. */
    fun expandTarget(): String? = LiveDock.expandTarget(dock)

    /** The video surface this window's live streams play on, made the first time it is needed. */
    fun surface(): SharedVideoSurface = surface ?: newSurface().also { s ->
        // Parked between places only while a stream still plays.
        s.keepWhenFree = { dock.login != null }
        s.onReplaced = { session?.let(ops.restartOnNewSurface) }
        surface = s
    }

    /** The window is closing: the stream ends and the surface goes with it. */
    fun dispose() {
        dock = LiveDockState()
        val old = session
        session = null
        docked = null
        old?.let(ops.end)
        surface?.dispose()
        surface = null
    }

    private fun apply(step: LiveDockStep, publishNow: Boolean = true) {
        val old = session
        // Started before the old one ends, so the old one's stop cannot reach the new stream.
        step.start?.let { session = ops.start(it) }
        dock = step.state
        if (step.end != null) {
            if (step.start == null) session = null
            if (old != null && old !== session) ops.end(old)
            // Nothing plays any more: a surface waiting off screen for the mini player goes.
            if (session == null) surface?.discardIfFree()
        }
        // A screen taking a session in composition publishes from its effect instead (see [shown]).
        if (publishNow) publish()
    }

    private fun publish() {
        val next = session.takeIf { dock.docked }
        if (docked !== next) docked = next
    }
}

/** A window's [LivePlayerHost] for its [StreamViewModel]s on [playback], ended with the window. */
@Composable
internal fun rememberLivePlayerHost(
    playback: WindowPlayback,
    newSession: (String) -> StreamViewModel,
    leftFor: () -> LeftFor,
    enabled: () -> Boolean,
): LivePlayerHost<StreamViewModel> {
    val host = remember(playback) {
        LivePlayerHost(
            ops = LiveSessionOps(
                start = newSession,
                end = { it.dispose() },
                playable = { it.isPlayable },
                // libVLC only binds a window when a stream starts, so a stream whose surface was
                // made again starts again on it. mpv starts again by itself when given a window.
                restartOnNewSurface = { if (playback.player !is MpvPlayer) it.restartOnNewSurface() },
            ),
            // Read only from a stream screen or the mini player, after the player is built (PlayerGate).
            newSurface = { SharedVideoSurface(playback.player) },
            leftFor = leftFor,
            enabled = enabled,
        )
    }
    DisposableEffect(host) { onDispose { host.dispose() } }
    return host
}
