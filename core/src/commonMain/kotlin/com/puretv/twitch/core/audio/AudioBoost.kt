package com.puretv.twitch.core.audio

import kotlin.math.roundToInt

/**
 * Volume above 100%: a separate "boost" on top of the volume slider, for streams that
 * are simply quiet. The slider keeps its 0 to 100 scale; the boost multiplies what the
 * player is told. Past 100% a loud passage can clip, so the settings say so.
 */
object AudioBoost {
    /** No boost. */
    const val OFF = 100

    /** The most the players take: libVLC and mpv both go to 200%. */
    const val MAX = 200

    /** The choices offered in settings. */
    val CHOICES: List<Int> = listOf(OFF, 150, MAX)

    /** [percent] held to [OFF]..[MAX], so a damaged settings file cannot ask for silence or a blast. */
    fun clamp(percent: Int): Int = percent.coerceIn(OFF, MAX)

    /** What to hand a player whose slider is at [volume] (0 to 100) with the boost at [boostPercent]. */
    fun engineVolume(volume: Int, boostPercent: Int): Int =
        (volume.coerceIn(0, 100) * clamp(boostPercent) / 100.0).roundToInt().coerceIn(0, MAX)

    /** The gain for Android's LoudnessEnhancer, in millibels (hundredths of a dB): 150% is about +3.5 dB, 200% about +6 dB. */
    fun gainMillibels(boostPercent: Int): Int =
        (2000.0 * kotlin.math.log10(clamp(boostPercent) / 100.0)).roundToInt()

    /** True when the boost can push loud audio past full scale, so settings warn about it. */
    fun mayClip(boostPercent: Int): Boolean = clamp(boostPercent) > OFF
}
