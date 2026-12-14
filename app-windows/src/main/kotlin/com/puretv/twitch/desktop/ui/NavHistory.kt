package com.puretv.twitch.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Where a window is: the screen ([route]) and the rail tab under it. */
internal data class NavEntry(val route: Route, val tab: Destination)

/**
 * A window's back and forward history, as in a browser.
 *
 * Navigation used to be one `route` with fixed Back targets: Back from a stream always
 * went to its channel page and Back from a channel or category always went Home, so a
 * stream opened from Home took two Backs and Category, Channel, Back lost the category.
 * Now [navigate] records where the viewer was and [back] returns there; [forward] undoes
 * a Back until the viewer goes somewhere new.
 *
 * [replace] changes the current place without a history entry, for moves that swap what
 * is on screen rather than go somewhere: flipping channels in the player, switching to
 * another live follow from the rail while watching, or the window resuming after the tray.
 *
 * Snapshot state, so composition follows [current]. Used on the UI thread only.
 */
internal class NavHistory<T : Any>(initial: T, private val limit: Int = DEFAULT_LIMIT) {
    var current: T by mutableStateOf(initial)
        private set

    private val back = ArrayDeque<T>()
    private val forward = ArrayDeque<T>()

    // Bumped on every change, so canGoBack and canGoForward are observable.
    private var version by mutableIntStateOf(0)

    val canGoBack: Boolean get() = version.let { back.isNotEmpty() }
    val canGoForward: Boolean get() = version.let { forward.isNotEmpty() }

    /** Goes to [to], remembering the current place for [back]. Going where you are does nothing. */
    fun navigate(to: T) {
        if (to == current) return
        back.addLast(current)
        if (back.size > limit) back.removeFirst()
        forward.clear()
        current = to
        version++
    }

    /** Shows [to] in place of the current place, leaving the history as it is. */
    fun replace(to: T) {
        if (to == current) return
        current = to
        version++
    }

    /** Returns to the previous place; false when there is none. */
    fun back(): Boolean {
        val previous = back.removeLastOrNull() ?: return false
        forward.addLast(current)
        current = previous
        version++
        return true
    }

    /** Undoes a [back]; false when there is nothing to go forward to. */
    fun forward(): Boolean {
        val next = forward.removeLastOrNull() ?: return false
        back.addLast(current)
        current = next
        version++
        return true
    }

    companion object {
        /** Enough for any real session; the oldest places drop off past it. */
        const val DEFAULT_LIMIT = 50
    }
}
