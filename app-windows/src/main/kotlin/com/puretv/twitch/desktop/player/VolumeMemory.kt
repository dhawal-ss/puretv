package com.puretv.twitch.desktop.player

import com.puretv.twitch.core.model.AppSettings
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The main player's volume and mute, kept from one session to the next. Every stream used
 * to start at half volume and unmuted, whatever the viewer had last.
 *
 * Only the main player: every other window has a player of its own with its own sound.
 */
object VolumeMemory {
    /** How long the volume has to rest before it is saved: a slider drag is one write, not fifty. */
    const val SAVE_AFTER_MS = 500L

    /** Puts [player] at the saved [volume], and mutes it if it was muted (unmuting brings [volume] back). */
    fun restore(player: DesktopPlayer, volume: Int, muted: Boolean) {
        player.setVolume(volume.coerceIn(0, 100))
        if (muted && !player.status.value.isMuted) player.toggleMute()
    }

    /**
     * [settings] with the player at [volume] and [muted]. A muted player keeps the level from
     * before the mute (its own volume reads 0 then), so unmuting next time sounds the same.
     */
    fun saved(settings: AppSettings, volume: Int, muted: Boolean): AppSettings =
        if (muted) settings.copy(playerMuted = true) else settings.copy(playerVolume = volume.coerceIn(0, 100), playerMuted = false)

    /** Saves [player]'s volume and mute once they rest, for as long as the app runs. */
    @OptIn(FlowPreview::class)
    fun follow(player: DesktopPlayer, store: DesktopSettingsStore) {
        scope.launch {
            player.status
                .map { it.volume to it.isMuted }
                .distinctUntilChanged()
                .debounce(SAVE_AFTER_MS)
                .collect { (volume, muted) ->
                    // Only a real change is written: the first value is the one just restored.
                    if (saved(store.settings.value, volume, muted) != store.settings.value) {
                        store.updateSettings { saved(it, volume, muted) }
                    }
                }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
