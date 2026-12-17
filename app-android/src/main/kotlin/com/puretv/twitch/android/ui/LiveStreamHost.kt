package com.puretv.twitch.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.puretv.twitch.core.playback.LeftFor
import com.puretv.twitch.core.playback.LiveDock
import com.puretv.twitch.core.playback.LiveDockState
import com.puretv.twitch.core.playback.LiveDockStep
import com.puretv.twitch.core.playback.SurfaceOwner
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * One live stream's session: a [ViewModelStore] of its own for its [StreamViewModel].
 *
 * The stream screen used to keep its view model in its navigation entry, so popping the
 * screen cleared it and the stream stopped. Held here instead, the view model lives until
 * [LiveStreamHost] ends the session, which is what lets the stream carry on in the mini
 * player and come back to the stream screen as it was (same player, same chat).
 */
class StreamSession(val login: String) : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()

    /** The session's view model, once the stream screen has made it. */
    var viewModel: StreamViewModel? = null

    /**
     * True once [end] ran. The store is empty from then on, and anything still composed for
     * a fade-out (the stream screen, the mini player) must not ask it for a view model: Koin
     * would build a fresh one there that connects chat and is never cleared.
     */
    var ended by mutableStateOf(false)
        private set

    /** The view model the session had when it ended, for what is still fading out to show. */
    var endedViewModel: StreamViewModel? = null
        private set

    /** Something worth keeping in the mini player: a stream that started and has not failed. */
    val playable: Boolean
        get() = viewModel?.state?.value?.let { it.playableUrl != null && it.playbackError == null } == true

    /** Clears the view model, which stops the stream it still owns (see StreamViewModel.onCleared). */
    fun end() {
        endedViewModel = viewModel ?: endedViewModel
        ended = true
        viewModelStore.clear()
        viewModel = null
    }
}

/**
 * The view model of [session]: made in its store while it runs, and once it has ended the one
 * it had (null if it never had one), so a screen still fading out never builds a new one in the
 * emptied store.
 */
@Composable
fun sessionViewModel(session: StreamSession): StreamViewModel? =
    if (session.ended) {
        session.endedViewModel
    } else {
        koinViewModel(viewModelStoreOwner = session, parameters = { parametersOf(session.login) })
    }

/** What a [LiveStreamHost] needs of a session; [StreamSession] in the app, a stand-in in the tests. */
class LiveSessionOps<S : Any>(
    val start: (login: String) -> S,
    val end: (S) -> Unit,
    val playable: (S) -> Boolean,
)

/**
 * Owns the phone's live stream so it can outlive the stream screen, carrying out the shared
 * rules in [LiveDock]: leaving the stream for another page docks it in the mini player above
 * the tabs, tapping the mini player brings the same session back, close ends it, opening a
 * past broadcast or clip (which play on the same player) ends it, and with the setting off
 * leaving ends it as it always did.
 *
 * Leaving the app is not handled here: the mini player's video follows the same background
 * play and picture-in-picture rules as the stream screen (see BackgroundPlayback).
 * Main thread only.
 */
@Stable
class LiveStreamHost<S : Any>(
    private val ops: LiveSessionOps<S>,
    private val enabled: () -> Boolean,
) {
    // The source of truth; changed during composition too (a stream screen taking a session).
    private var dock = LiveDockState()
    private var session: S? = null

    // Replaced sessions, ended once the new stream screen is up rather than in composition.
    private val ending = ArrayList<S>()

    /** The docked session for the mini player, or null. Written outside composition only. */
    var docked: S? by mutableStateOf(null)
        private set

    val owner: SurfaceOwner get() = dock.owner

    /** The session for the stream screen showing [login]: the docked one if it is that channel, else a new one. */
    fun acquire(login: String): S {
        val old = session
        val step = LiveDock.showStream(dock, login)
        step.start?.let { session = ops.start(it) }
        dock = step.state
        if (step.end != null && old != null && old !== session) ending += old
        return checkNotNull(session)
    }

    /** The stream screen is up with [session]: sessions it replaced end, and the mini player goes. */
    fun shown(session: S) {
        if (session !== this.session) return
        endReplaced()
        publish()
    }

    /**
     * The window moved to [route] (a navigation route pattern). Leaving the stream screen docks
     * or ends its session; a past broadcast or clip opening closes the mini player.
     */
    fun routeChanged(route: String?) {
        if (route == Routes.STREAM) return
        val leftFor = if (route.isAnotherPlayer()) LeftFor.ANOTHER_PLAYER else LeftFor.BROWSING
        val current = session
        val login = dock.login
        when {
            current != null && login != null && dock.owner == SurfaceOwner.STREAM_SCREEN ->
                apply(LiveDock.leaveStream(dock, login, leftFor, enabled(), ops.playable(current)))
            leftFor == LeftFor.ANOTHER_PLAYER -> apply(LiveDock.anotherPlayerOpened(dock))
        }
    }

    /** The mini player's close button. */
    fun close() = apply(LiveDock.close(dock))

    fun settingChanged(enabled: Boolean) = apply(LiveDock.settingChanged(dock, enabled))

    /** The channel the mini player opens full size, or null when nothing is docked. */
    fun expandTarget(): String? = LiveDock.expandTarget(dock)

    /** The app is closing (or signed out): whatever plays stops. */
    fun endAll() {
        endReplaced()
        val old = session
        session = null
        dock = LiveDockState()
        docked = null
        old?.let(ops.end)
    }

    private fun apply(step: LiveDockStep) {
        val old = session
        dock = step.state
        if (step.end != null) {
            session = null
            old?.let(ops.end)
        }
        publish()
    }

    private fun endReplaced() {
        if (ending.isEmpty()) return
        val gone = ending.toList()
        ending.clear()
        gone.forEach(ops.end)
    }

    private fun publish() {
        val next = session.takeIf { dock.docked }
        if (docked !== next) docked = next
    }
}

/** A past broadcast or a clip: they play on the same shared player as the live stream. */
private fun String?.isAnotherPlayer() = this == Routes.VOD || this == Routes.CLIP

/**
 * Keeps the [LiveStreamHost] in the Activity's view model store, so a recreated Activity
 * (a font size or language change) finds the stream still playing, as the navigation entry's
 * view model used to.
 */
class LiveStreamHostHolder : ViewModel() {
    val host = LiveStreamHost(
        ops = LiveSessionOps(
            start = { login -> StreamSession(login) },
            end = { it.end() },
            playable = { it.playable },
        ),
        enabled = { miniPlayerEnabled },
    )

    /** Mirrors Settings > mini player; fed by the shell. */
    @Volatile var miniPlayerEnabled: Boolean = true

    override fun onCleared() {
        host.endAll()
    }
}

/** The live stream host, for the stream screen to take its session from; null outside the app shell. */
val LocalLiveStreamHost = staticCompositionLocalOf<LiveStreamHost<StreamSession>?> { null }
