package com.puretv.twitch.android.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android's battery saver, followed live. While it is on, PureTV spends less:
 * emotes stay still and Auto quality stops at 720p (see [TwitchPlayer.setPowerSave]).
 */
class PowerSaveMode(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val _on = MutableStateFlow(power?.isPowerSaveMode == true)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                _on.value = power?.isPowerSaveMode == true
            }
        }
        // A system broadcast, which still reaches a receiver that is not exported.
        ContextCompat.registerReceiver(
            context.applicationContext,
            receiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}

/** The cap Auto quality gets: 720p on battery saver, none otherwise. */
internal fun autoQualityCap(powerSave: Boolean): Pair<Int, Int>? = if (powerSave) 1280 to 720 else null
