package com.puretv.twitch.android.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import android.util.Log

/** What the player does when the device's network comes back or changes. */
internal enum class PlayerOnNetworkBack {
    /** Playing, buffering or idle: ExoPlayer carries on by itself. */
    NOTHING,

    /** A VOD that failed: its URL does not expire, so preparing again is enough. */
    PREPARE,

    /** A live stream that failed: its signed URL may have expired, so ask for a fresh session. */
    NEW_SESSION,
}

/**
 * The decision, apart from Android so it can be tested. [failed] is a player
 * holding an error (including one waiting out a retry pause); [firstReport] is the
 * report Android sends as soon as the watch starts, which is not a return at all.
 */
internal data class NetworkBack(val player: PlayerOnNetworkBack, val redialChat: Boolean)

internal fun networkBackAction(firstReport: Boolean, hasMedia: Boolean, failed: Boolean, isVod: Boolean): NetworkBack {
    val player = when {
        !hasMedia || !failed -> PlayerOnNetworkBack.NOTHING
        isVod -> PlayerOnNetworkBack.PREPARE
        else -> PlayerOnNetworkBack.NEW_SESSION
    }
    // Chat redials on a real return only; a live socket is left alone by the client.
    return NetworkBack(player, redialChat = !firstReport)
}

/**
 * Watches the default network and calls [onAvailable] on the main thread each time
 * one becomes available, with whether it is the report Android sends right after
 * [start]. Without this a stream that failed during a drop stayed on its error,
 * and chat sat out its reconnect backoff, after the network was long back.
 */
internal class NetworkReturnWatcher(
    private val context: Context,
    private val onAvailable: (firstReport: Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var callback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        if (callback != null) return
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        val watch = object : ConnectivityManager.NetworkCallback() {
            private var reported = false
            override fun onAvailable(network: Network) {
                main.post {
                    if (callback !== this) return@post
                    val first = !reported
                    reported = true
                    onAvailable(first)
                }
            }
        }
        runCatching { manager.registerDefaultNetworkCallback(watch) }
            .onSuccess { callback = watch }
            .onFailure { Log.w(TAG, "Could not watch the network", it) }
    }

    fun stop() {
        val watch = callback ?: return
        callback = null
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(watch) }
    }

    private companion object {
        const val TAG = "NetworkReturnWatcher"
    }
}
