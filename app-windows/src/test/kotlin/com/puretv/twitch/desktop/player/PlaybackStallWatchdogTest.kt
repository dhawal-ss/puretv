package com.puretv.twitch.desktop.player

import com.puretv.twitch.core.adblock.MediaPlaylistCleaner
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackStallWatchdogTest {
    @Test
    fun requestsRecoveryAfterPlayingClockStopsForThreshold() {
        val watchdog = PlaybackStallWatchdog(stallThresholdMs = 15_000)
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = 9_000), nowMs = 0))
        val playing = PlayerStatus(isPlaying = true, positionMs = 10_000)
        assertFalse(watchdog.sample(playing, nowMs = 1_000))
        assertFalse(watchdog.sample(playing, nowMs = 15_999))
        assertTrue(watchdog.sample(playing, nowMs = 16_000))
        assertFalse(watchdog.sample(playing, nowMs = 16_001))
    }

    @Test
    fun clockProgressResetsTheStallWindow() {
        val watchdog = PlaybackStallWatchdog(stallThresholdMs = 15_000)

        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = 1_000), 0))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = 2_000), 14_000))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = 2_000), 28_999))
        assertTrue(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = 2_000), 29_000))
    }

    @Test
    fun pausedPlaybackNeverAutoRestarts() {
        val watchdog = PlaybackStallWatchdog(stallThresholdMs = 15_000)

        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = 1_000), 0))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = false, positionMs = 1_000), 30_000))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = 1_000), 60_000))
    }

    @Test
    fun aBackendWithoutAClockDoesNotFalsePositive() {
        val watchdog = PlaybackStallWatchdog(stallThresholdMs = 15_000)
        val playingWithoutClock = PlayerStatus(isPlaying = true, positionMs = 0)

        assertFalse(watchdog.sample(playingWithoutClock, 0))
        assertFalse(watchdog.sample(playingWithoutClock, 60_000))
    }

    @Test
    fun aStreamThatNeverStartsIsRecovered() {
        val watchdog = PlaybackStallWatchdog(startupThresholdMs = 45_000)
        val starting = PlayerStatus(isPlaying = false, isBuffering = true, positionMs = 0)

        assertFalse(watchdog.sample(starting, 0))
        assertFalse(watchdog.sample(starting, 44_999))
        assertTrue(watchdog.sample(starting, 45_000))
        // The restart gets a whole startup window of its own.
        assertFalse(watchdog.sample(starting, 47_000))
        assertTrue(watchdog.sample(starting, 90_000))
    }

    @Test
    fun aPrerollBeingWaitedOutIsNotRestarted() {
        val watchdog = PlaybackStallWatchdog(startupThresholdMs = 45_000)
        // The proxy holds an all-ad window for up to 40 s; then the picture starts.
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = false, isBuffering = true), 0))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = false, isBuffering = true), 40_000))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = 1_000), 42_000))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = 3_000), 44_000))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, isBuffering = true, positionMs = 5_000), 50_000))
    }

    @Test
    fun theDefaultStartupWindowOutlastsTheProxysLongestFirstPlaylist() {
        // A pre-roll the proxy holds for the full 40 s, after slow variant
        // fetches and backup waits, must still not be restarted: a restart
        // mints a new session that can open on another pre-roll.
        val worst = LocalStreamProxy.MAX_FIRST_PLAYLIST_MS
        assertTrue(worst >= MediaPlaylistCleaner.DEFAULT_HOLD_MAX_MS + MediaPlaylistCleaner.DEFAULT_FULL_WINDOW_BUDGET_MS)
        val watchdog = PlaybackStallWatchdog()
        val starting = PlayerStatus(isPlaying = false, isBuffering = true, positionMs = 0)
        assertFalse(watchdog.sample(starting, 0))
        assertFalse(watchdog.sample(starting, worst))
        assertTrue(watchdog.sample(starting, PlaybackStallWatchdog.DEFAULT_STARTUP_THRESHOLD_MS))
    }

    @Test
    fun aBreakInBufferingStartsTheStartupWindowOver() {
        val watchdog = PlaybackStallWatchdog(startupThresholdMs = 45_000)
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, isBuffering = true), 0))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, isBuffering = false), 30_000))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, isBuffering = true), 32_000))
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, isBuffering = true), 76_999))
        assertTrue(watchdog.sample(PlayerStatus(isPlaying = true, isBuffering = true), 77_000))
    }
}
