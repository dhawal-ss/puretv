package com.puretv.twitch.android.player

import android.media.audiofx.LoudnessEnhancer
import com.puretv.twitch.core.audio.AudioBoost

/**
 * Volume above 100% (Settings > Volume boost): a platform LoudnessEnhancer on the
 * player's audio session, set to the gain of [AudioBoost.gainMillibels]. At 100% no
 * effect is created at all. Safe from any thread; an effect the device refuses is
 * dropped quietly and playback carries on at normal volume.
 */
class VolumeBoost {
    private var percent = AudioBoost.OFF
    private var session = 0
    private var enhancer: LoudnessEnhancer? = null

    /** The boost in percent, live. */
    @Synchronized fun setPercent(value: Int) {
        percent = AudioBoost.clamp(value)
        apply()
    }

    /** The player's audio session changed (a new player, or the decoder was rebuilt). */
    @Synchronized fun attach(audioSessionId: Int) {
        if (audioSessionId == session) return
        drop()
        session = audioSessionId
        apply()
    }

    @Synchronized fun release() {
        drop()
        session = 0
    }

    private fun apply() {
        if (percent <= AudioBoost.OFF || session <= 0) {
            drop()
            return
        }
        if (enhancer == null) {
            enhancer = runCatching { LoudnessEnhancer(session) }.getOrNull()
        }
        enhancer?.let { e ->
            runCatching {
                e.setTargetGain(AudioBoost.gainMillibels(percent))
                e.enabled = true
            }.onFailure { drop() }
        }
    }

    private fun drop() {
        runCatching { enhancer?.release() }
        enhancer = null
    }
}
