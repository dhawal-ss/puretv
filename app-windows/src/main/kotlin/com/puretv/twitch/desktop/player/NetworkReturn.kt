package com.puretv.twitch.desktop.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * Notices the network coming back while a live stream is down, so it can be
 * reloaded at once instead of after the player's own retries have run out (they
 * end on an error the viewer has to clear by leaving the stream).
 *
 * The JVM has no network-change callback, so this looks, and only while a stream
 * is in trouble: the machine's interfaces every few seconds (a local read, nothing
 * leaves the machine), and whether Twitch can be reached at all, by opening and
 * closing a TCP connection to [PROBE_HOST], which every stream already talks to.
 * Nothing is sent over that connection.
 *
 * The decisions are here, apart from the I/O, so they can be tested: feed each
 * look at the interfaces to [shouldProbe], each probe result to [onProbe], and
 * wait [nextDelayMs] between looks.
 */
internal class NetworkReturnDetector {
    private var firstFingerprint: String? = null
    private var lastFingerprint: String? = null
    private var probedFingerprint: String? = null
    private var sawDown = false
    private var quietLooks = 0

    /**
     * Records a look at the interfaces ([fingerprint] is "" when none is usable) and
     * says whether to probe Twitch now. A probe is worth it while the network has
     * been seen down, or when the interfaces changed since the last probe; a network
     * that looked fine and has not changed is not probed again.
     */
    fun shouldProbe(fingerprint: String): Boolean {
        if (firstFingerprint == null) firstFingerprint = fingerprint
        if (fingerprint != lastFingerprint) quietLooks = 0 else quietLooks++
        lastFingerprint = fingerprint
        if (fingerprint.isEmpty()) {
            sawDown = true
            return false
        }
        return sawDown || fingerprint != probedFingerprint
    }

    /**
     * The probe's answer for the last fingerprint. True, once, when the network is
     * back: Twitch answers after the network was seen down, or after the machine
     * moved to other interfaces (a Wi-Fi to Ethernet switch can leave the player on
     * a dead connection without anything ever looking down).
     */
    fun onProbe(reachable: Boolean): Boolean {
        val fingerprint = lastFingerprint ?: return false
        probedFingerprint = fingerprint
        if (!reachable) {
            sawDown = true
            return false
        }
        val back = sawDown || fingerprint != firstFingerprint
        sawDown = false
        return back
    }

    /** Quick right after a change, slower the longer nothing changes. */
    fun nextDelayMs(): Long = BACKOFF_MS[quietLooks.coerceAtMost(BACKOFF_MS.lastIndex)]

    companion object {
        private val BACKOFF_MS = longArrayOf(2_000, 2_000, 3_000, 5_000, 8_000, 12_000)

        /** A host every live stream already contacts (playback tokens come from it). */
        const val PROBE_HOST = "gql.twitch.tv"
        private const val PROBE_PORT = 443
        private const val PROBE_TIMEOUT_MS = 3_000

        /**
         * The usable interfaces and their addresses, as one comparable string, or ""
         * when there is none. Loopback, down and link-local-only interfaces do not
         * count: Windows keeps several of those up with no network at all. IPv6
         * addresses count only as being there, since temporary ones rotate on their
         * own and would read as a change of network.
         */
        fun localFingerprint(): String = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .mapNotNull { nic ->
                    val usable = nic.inetAddresses.toList().filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                    val v4 = usable.filterNot { it is Inet6Address }.map { it.hostAddress }.sorted()
                    val v6 = if (usable.any { it is Inet6Address }) listOf("v6") else emptyList()
                    val addresses = v4 + v6
                    if (addresses.isEmpty()) null else "${nic.name}=${addresses.joinToString(",")}"
                }
                .sorted()
                .joinToString(";")
        }.getOrDefault("")

        /** Whether a TCP connection to [PROBE_HOST] opens (name lookup included). */
        suspend fun twitchReachable(): Boolean = withContext(Dispatchers.IO) {
            runCatching {
                Socket().use { it.connect(InetSocketAddress(PROBE_HOST, PROBE_PORT), PROBE_TIMEOUT_MS) }
                true
            }.getOrDefault(false)
        }

        /**
         * Looks until the network is back (true) or [stillNeeded] says the stream no
         * longer needs it (false). The I/O is passed in so tests can fake it.
         */
        suspend fun awaitReturn(
            stillNeeded: () -> Boolean,
            fingerprint: suspend () -> String = { withContext(Dispatchers.IO) { localFingerprint() } },
            reachable: suspend () -> Boolean = { twitchReachable() },
            pause: suspend (Long) -> Unit = { delay(it) },
        ): Boolean {
            val detector = NetworkReturnDetector()
            while (stillNeeded()) {
                if (detector.shouldProbe(fingerprint()) && detector.onProbe(reachable())) return stillNeeded()
                pause(detector.nextDelayMs())
            }
            return false
        }
    }
}

/**
 * Whether a live stream is in the kind of trouble a lost network causes: a player
 * error, or buffering, or an error screen ([failureShown]) that a retry could clear
 * ([recoverable]). One no retry can fix (offline, restricted, the proxy could not
 * start) is not, nor are paused, stopped and playing streams. Short rebuffers count
 * too; the caller waits a few seconds before looking at the network at all.
 */
internal fun liveStreamTroubled(hasUrl: Boolean, failureShown: Boolean, recoverable: Boolean, status: PlayerStatus): Boolean = when {
    !hasUrl -> false
    failureShown -> recoverable
    status.error != null && !status.isPlaying -> true
    else -> status.isBuffering
}

/** How long trouble lasts before the network is looked at: a normal start or rebuffer is over by then. */
internal const val NETWORK_TROUBLE_GRACE_MS = 5_000L
