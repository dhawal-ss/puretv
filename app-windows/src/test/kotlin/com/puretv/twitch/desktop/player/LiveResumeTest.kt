package com.puretv.twitch.desktop.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveResumeTest {
    @Test fun aLongPauseOnALiveStreamRestartsAtTheLiveEdge() {
        assertTrue(LiveResume.restartAtLiveEdge(isLive = true, pausedAtMs = 0, nowMs = 60_000))
        assertTrue(LiveResume.restartAtLiveEdge(isLive = true, pausedAtMs = 0, nowMs = LiveResume.IN_PLACE_MS))
    }

    @Test fun aQuickPauseResumesInPlace() {
        assertFalse(LiveResume.restartAtLiveEdge(isLive = true, pausedAtMs = 0, nowMs = 1_500))
    }

    @Test fun pastBroadcastsAlwaysResumeInPlace() {
        assertFalse(LiveResume.restartAtLiveEdge(isLive = false, pausedAtMs = 0, nowMs = 600_000))
    }

    @Test fun withNoPauseOnRecordItResumesInPlace() {
        assertFalse(LiveResume.restartAtLiveEdge(isLive = true, pausedAtMs = null, nowMs = 600_000))
    }
}
