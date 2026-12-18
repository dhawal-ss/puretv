package com.puretv.twitch.desktop.player

import com.puretv.twitch.core.adblock.MediaPlaylistCleaner
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackStallWatchdogTest {
    @Test
    fun aStreamThatPlaysWhileStillReportingBufferingIsNotRestarted() {
        // Low latency with held prefetch segments keeps libVLC just under its buffer
        // target, so it can say "buffering" for minutes while its clock runs.
        val watchdog = PlaybackStallWatchdog()
        var position = 0L
        var now = 0L
        while (now <= 120_000) {
            val status = PlayerStatus(isPlaying = true, isBuffering = true, positionMs = position)
            assertFalse(watchdog.sample(status, now), "restarted a playing stream at $now ms")
            now += 2_000
            position += 2_000
        }
    }

    @Test
    fun aStreamWhoseClockNeverMovesIsStillRestartedAtStartup() {
        val watchdog = PlaybackStallWatchdog()
        val stuck = PlayerStatus(isPlaying = true, isBuffering = true, positionMs = 0)
        var now = 0L
        while (now < PlaybackStallWatchdog.DEFAULT_STARTUP_THRESHOLD_MS) {
            assertFalse(watchdog.sample(stuck, now))
            now += 2_000
        }
        assertTrue(watchdog.sample(stuck, now))
    }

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
    fun aHeldPrerollOutlastsTheProxysLongestFirstPlaylist() {
        // A pre-roll the proxy holds for the full 40 s, after slow variant
        // fetches and backup waits, must still not be restarted: a restart
        // mints a new session that can open on another pre-roll.
        val worst = LocalStreamProxy.MAX_FIRST_PLAYLIST_MS
        assertTrue(worst >= MediaPlaylistCleaner.DEFAULT_HOLD_MAX_MS + MediaPlaylistCleaner.DEFAULT_FULL_WINDOW_BUDGET_MS)
        val watchdog = PlaybackStallWatchdog()
        val starting = PlayerStatus(isPlaying = false, isBuffering = true, positionMs = 0)
        assertFalse(watchdog.sample(starting, 0))
        // Held from 8 s in (after the first pass's backup waits) until the worst case.
        var now = 8_000L
        while (now <= worst) {
            assertFalse(watchdog.sample(starting, now, holdActivityMs = now), "restarted a held pre-roll at $now ms")
            now += 2_000
        }
        assertTrue(watchdog.sample(starting, PlaybackStallWatchdog.HELD_STARTUP_THRESHOLD_MS, holdActivityMs = worst))
    }

    @Test
    fun aStreamThatIsNotHeldIsRestartedSoon() {
        // The default startup allowance no longer waits for a hold that is not there.
        assertTrue(PlaybackStallWatchdog.DEFAULT_STARTUP_THRESHOLD_MS <= 20_000)
        val watchdog = PlaybackStallWatchdog()
        val starting = PlayerStatus(isPlaying = false, isBuffering = true, positionMs = 0)
        assertFalse(watchdog.sample(starting, 0))
        assertFalse(watchdog.sample(starting, PlaybackStallWatchdog.DEFAULT_STARTUP_THRESHOLD_MS - 1))
        assertTrue(watchdog.sample(starting, PlaybackStallWatchdog.DEFAULT_STARTUP_THRESHOLD_MS))
    }

    @Test
    fun theEndOfAHoldLeavesTheLoaderAGraceToStart() {
        val watchdog = PlaybackStallWatchdog()
        val starting = PlayerStatus(isPlaying = false, isBuffering = true, positionMs = 0)
        assertFalse(watchdog.sample(starting, 0))
        assertFalse(watchdog.sample(starting, 30_000, holdActivityMs = 30_000))
        // The hold ended at 34 s: the player has the grace to load what it was given...
        assertFalse(watchdog.sample(starting, 34_000 + PlaybackStallWatchdog.HOLD_GRACE_MS - 1, holdActivityMs = 34_000))
        // ...and is restarted once that is spent without a picture.
        assertTrue(watchdog.sample(starting, 34_000 + PlaybackStallWatchdog.HOLD_GRACE_MS, holdActivityMs = 34_000))
    }

    @Test
    fun aHoldFromBeforeThisStartDoesNotExtendIt() {
        val watchdog = PlaybackStallWatchdog()
        val starting = PlayerStatus(isPlaying = false, isBuffering = true, positionMs = 0)
        assertFalse(watchdog.sample(starting, 100_000, holdActivityMs = 99_000))
        assertTrue(watchdog.sample(starting, 120_000, holdActivityMs = 99_000))
    }

    @Test
    fun aHeldAdBreakMidStreamIsWaitedOutButNotForever() {
        val watchdog = PlaybackStallWatchdog(stallThresholdMs = 15_000)
        assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = 1_000), 0))
        val frozen = PlayerStatus(isPlaying = true, positionMs = 2_000)
        assertFalse(watchdog.sample(frozen, 1_000))
        // The clock stops while the proxy holds an ad break.
        assertFalse(watchdog.sample(frozen, 30_000, holdActivityMs = 30_000))
        assertFalse(watchdog.sample(frozen, 50_000, holdActivityMs = 50_000))
        // No hold outlasts the worst case: then it is stuck after all.
        assertTrue(watchdog.sample(frozen, 1_000 + PlaybackStallWatchdog.HELD_STARTUP_THRESHOLD_MS, holdActivityMs = 66_000))
    }

    @Test
    fun overdueDecision() {
        fun overdue(since: Long, now: Long, hold: Long?) =
            PlaybackStallWatchdog.overdue(since, now, thresholdMs = 20_000, holdActivityMs = hold, heldThresholdMs = 65_000, holdGraceMs = 10_000)
        assertFalse(overdue(0, 19_999, hold = null))
        assertTrue(overdue(0, 20_000, hold = null))
        assertFalse(overdue(0, 40_000, hold = 40_000), "held now")
        assertFalse(overdue(0, 40_000, hold = 31_000), "let go within the grace")
        assertTrue(overdue(0, 40_000, hold = 30_000), "grace spent")
        assertTrue(overdue(10_000, 40_000, hold = 9_000), "an earlier session's hold")
        assertTrue(overdue(0, 65_000, hold = 65_000), "past the worst case")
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

class PlaybackStallRestartSessionTest {
    private val stuck = PlayerStatus(isPlaying = true, isBuffering = true, positionMs = 0)

    /** Samples a stuck player until the watchdog asks for a restart; returns the time it did. */
    private fun untilRestart(watchdog: PlaybackStallWatchdog, from: Long): Long {
        var now = from
        while (!watchdog.sample(stuck, now)) now += 2_000
        return now
    }

    @Test
    fun theFirstRestartKeepsTheSession() {
        val watchdog = PlaybackStallWatchdog()
        untilRestart(watchdog, 0)
        assertFalse(watchdog.mintsFreshSession)
    }

    @Test
    fun aRestartThatDidNotHelpGivesTheSessionUp() {
        val watchdog = PlaybackStallWatchdog()
        val first = untilRestart(watchdog, 0)
        assertFalse(watchdog.mintsFreshSession)
        // The viewer model resets the watchdog on every start; that must not forget the restart.
        watchdog.reset()
        untilRestart(watchdog, first + 2_000)
        assertTrue(watchdog.mintsFreshSession)
    }

    @Test
    fun aRestartThatGotPlayingStartsOverWithTheSession() {
        val watchdog = PlaybackStallWatchdog()
        val first = untilRestart(watchdog, 0)
        watchdog.reset()
        // It plays for a while: the clock moves.
        var now = first + 2_000
        var position = 0L
        repeat(5) {
            assertFalse(watchdog.sample(PlayerStatus(isPlaying = true, positionMs = position), now))
            now += 2_000
            position += 2_000
        }
        untilRestart(watchdog, now)
        assertFalse(watchdog.mintsFreshSession)
    }
}
