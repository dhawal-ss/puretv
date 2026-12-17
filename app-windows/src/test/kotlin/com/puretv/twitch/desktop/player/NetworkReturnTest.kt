package com.puretv.twitch.desktop.player

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NetworkReturnTest {
    private val wifi = "wlan0=192.168.1.20"
    private val ethernet = "eth0=10.0.0.5"

    @Test
    fun aNetworkThatComesBackIsReportedOnce() {
        val detector = NetworkReturnDetector()
        assertFalse(detector.shouldProbe(""), "nothing to probe without an interface")
        assertTrue(detector.shouldProbe(wifi))
        assertTrue(detector.onProbe(reachable = true))
        // Still fine on the next look: no second report, and no probe either.
        assertFalse(detector.shouldProbe(wifi))
    }

    @Test
    fun aNetworkThatWasFineAllAlongIsNeverReportedNorProbedAgain() {
        val detector = NetworkReturnDetector()
        assertTrue(detector.shouldProbe(wifi))
        assertFalse(detector.onProbe(reachable = true), "the stream's trouble is not the network's")
        repeat(5) { assertFalse(detector.shouldProbe(wifi)) }
    }

    @Test
    fun anUpstreamOutageIsProbedUntilTwitchAnswers() {
        // The interface stays up while the router has lost its connection.
        val detector = NetworkReturnDetector()
        assertTrue(detector.shouldProbe(ethernet))
        assertFalse(detector.onProbe(reachable = false))
        assertTrue(detector.shouldProbe(ethernet), "keeps probing once seen down")
        assertFalse(detector.onProbe(reachable = false))
        assertTrue(detector.shouldProbe(ethernet))
        assertTrue(detector.onProbe(reachable = true))
    }

    @Test
    fun movingToAnotherNetworkCountsAsAReturn() {
        val detector = NetworkReturnDetector()
        assertTrue(detector.shouldProbe(wifi))
        assertFalse(detector.onProbe(reachable = true))
        assertTrue(detector.shouldProbe(ethernet), "a change is worth a probe")
        assertTrue(detector.onProbe(reachable = true))
    }

    @Test
    fun looksSlowDownWhileNothingChangesAndSpeedUpOnAChange() {
        val detector = NetworkReturnDetector()
        detector.shouldProbe("")
        val first = detector.nextDelayMs()
        repeat(10) { detector.shouldProbe("") }
        val settled = detector.nextDelayMs()
        assertTrue(settled > first)
        assertTrue(settled <= 15_000, "a return is still noticed within seconds")
        detector.shouldProbe(wifi)
        assertEquals(first, detector.nextDelayMs())
    }

    @Test
    fun awaitReturnRestartsWhenTheNetworkComesBackAndProbesOnlyWhenWorthIt() = runTest {
        val looks = ArrayDeque(listOf("", "", wifi, wifi))
        var probes = 0
        var paused = 0L
        val back = NetworkReturnDetector.awaitReturn(
            stillNeeded = { true },
            fingerprint = { looks.removeFirst() },
            reachable = { probes++; true },
            pause = { paused += it },
        )
        assertTrue(back)
        assertEquals(1, probes, "no probe while there is no interface")
        assertTrue(paused > 0)
    }

    @Test
    fun awaitReturnStopsWhenTheStreamRecoversByItself() = runTest {
        var needed = 3
        var probes = 0
        val back = NetworkReturnDetector.awaitReturn(
            stillNeeded = { needed-- > 0 },
            fingerprint = { "" },
            reachable = { probes++; true },
            pause = {},
        )
        assertFalse(back)
        assertEquals(0, probes)
    }

    @Test
    fun troubleIsAnErrorBufferingOrARecoverableFailureOnly() {
        val idle = PlayerStatus()
        assertFalse(liveStreamTroubled(hasUrl = true, failureShown = false, recoverable = false, status = PlayerStatus(isPlaying = true, positionMs = 5)))
        assertFalse(liveStreamTroubled(hasUrl = true, failureShown = false, recoverable = false, status = idle), "paused or stopped")
        assertFalse(liveStreamTroubled(hasUrl = false, failureShown = false, recoverable = false, status = idle.copy(error = "x")))
        assertTrue(liveStreamTroubled(hasUrl = true, failureShown = false, recoverable = false, status = idle.copy(error = "x")))
        assertTrue(liveStreamTroubled(hasUrl = true, failureShown = false, recoverable = false, status = idle.copy(isBuffering = true)))
        assertTrue(liveStreamTroubled(hasUrl = true, failureShown = true, recoverable = true, status = idle.copy(error = "x")))
        assertFalse(
            liveStreamTroubled(hasUrl = true, failureShown = true, recoverable = false, status = idle.copy(error = "x")),
            "an offline or restricted stream is not the network's to fix",
        )
    }
}
