package com.puretv.twitch.desktop.player

import com.puretv.twitch.core.di.TokenHolder
import com.puretv.twitch.core.model.AppSettings
import com.puretv.twitch.desktop.data.DesktopSettingsStore
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The player's volume and mute are kept between sessions, and a mute keeps the level from before it. */
class VolumeMemoryTest {
    private val tmp: File = Files.createTempDirectory("volume-memory").toFile()

    @AfterTest fun cleanup() { tmp.deleteRecursively() }

    @Test fun aChangedVolumeIsWhatIsSaved() {
        val s = VolumeMemory.saved(AppSettings(), volume = 72, muted = false)
        assertEquals(72, s.playerVolume)
        assertFalse(s.playerMuted)
    }

    @Test fun muteKeepsTheLevelFromBeforeIt() {
        // A muted player reads 0; saving that would unmute to silence next time.
        val s = VolumeMemory.saved(AppSettings(playerVolume = 64), volume = 0, muted = true)
        assertEquals(64, s.playerVolume)
        assertTrue(s.playerMuted)
    }

    @Test fun unmutingClearsTheMute() {
        val s = VolumeMemory.saved(AppSettings(playerVolume = 64, playerMuted = true), volume = 64, muted = false)
        assertFalse(s.playerMuted)
    }

    @Test fun volumeAndMuteSurviveARestartAndOldFilesStartAtHalfVolume() {
        val store = DesktopSettingsStore(TokenHolder(), tmp)
        store.updateSettings { it.copy(playerVolume = 30, playerMuted = true) }
        store.flush()
        val again = DesktopSettingsStore(TokenHolder(), tmp).settings.value
        assertEquals(30, again.playerVolume)
        assertTrue(again.playerMuted)

        File(tmp, "settings.json").writeText("""{"preferredQuality":"auto"}""")
        val older = DesktopSettingsStore(TokenHolder(), tmp).settings.value
        assertEquals(DEFAULT_VOLUME, older.playerVolume)
        assertFalse(older.playerMuted)

        File(tmp, "settings.json").writeText("""{"playerVolume":900}""")
        assertEquals(100, DesktopSettingsStore(TokenHolder(), tmp).settings.value.playerVolume)
    }
}
