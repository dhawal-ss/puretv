package com.puretv.twitch.desktop.player

/**
 * Which channels the local proxy is holding an all-ad playlist window for (see
 * MediaPlaylistCleaner's hold), so the stall watchdog can tell a pre-roll being
 * waited out from a stream that is simply stuck.
 *
 * Holds are counted, not flagged: two renditions of one channel, or a held refresh
 * and the player's retry of it, can be held at the same time, and the first to end
 * must not clear the other.
 */
internal class AdHoldTracker(private val nowMs: () -> Long = System::currentTimeMillis) {
    private class Holds(var active: Int, var lastActivityMs: Long)

    private val byChannel = HashMap<String, Holds>()

    @Synchronized
    fun started(channelLogin: String) {
        val holds = byChannel.getOrPut(channelLogin.lowercase()) { Holds(0, 0L) }
        holds.active++
        holds.lastActivityMs = nowMs()
    }

    @Synchronized
    fun ended(channelLogin: String) {
        val holds = byChannel[channelLogin.lowercase()] ?: return
        holds.active = (holds.active - 1).coerceAtLeast(0)
        holds.lastActivityMs = nowMs()
        // Bounded by what is playing: a channel's entry goes once nothing holds it and
        // it was quiet long enough that no watchdog still cares.
        trimQuiet()
    }

    /**
     * Now while [channelLogin] is being held, otherwise when its last hold ended, or
     * null when it has not been held recently.
     */
    @Synchronized
    fun lastActivityMs(channelLogin: String): Long? {
        val holds = byChannel[channelLogin.lowercase()] ?: return null
        return if (holds.active > 0) nowMs() else holds.lastActivityMs
    }

    private fun trimQuiet() {
        val now = nowMs()
        byChannel.entries.removeAll { (_, h) -> h.active == 0 && now - h.lastActivityMs > FORGET_AFTER_MS }
    }

    private companion object {
        /** Far past any watchdog allowance that a hold's end could still extend. */
        const val FORGET_AFTER_MS = 5 * 60_000L
    }
}
