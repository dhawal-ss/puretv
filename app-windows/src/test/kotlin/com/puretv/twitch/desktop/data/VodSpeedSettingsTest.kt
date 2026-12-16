package com.puretv.twitch.desktop.data

import com.puretv.twitch.core.di.TokenHolder
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The past broadcast speed is remembered, and older or hand-edited files load a speed the player offers. */
class VodSpeedSettingsTest {
    private val tmp: File = Files.createTempDirectory("settings-vod-speed-test").toFile()

    @AfterTest fun cleanup() { tmp.deleteRecursively() }

    @Test fun theSpeedSurvivesARestart() {
        val store = DesktopSettingsStore(TokenHolder(), tmp)
        store.updateSettings { it.copy(vodPlaybackSpeed = 1.5f) }
        store.flush()

        assertEquals(1.5f, DesktopSettingsStore(TokenHolder(), tmp).settings.value.vodPlaybackSpeed)
    }

    @Test fun olderFilesLoadAtNormalSpeed() {
        File(tmp, "settings.json").writeText("""{"preferredQuality":"source","lowLatencyMode":false}""")
        val older = DesktopSettingsStore(TokenHolder(), tmp).settings.value
        assertEquals(1f, older.vodPlaybackSpeed)
        assertFalse(older.lowLatencyMode, "the rest of the file still loads")
    }

    @Test fun outOfRangeSpeedsLoadAsTheNearestOffered() {
        File(tmp, "settings.json").writeText("""{"vodPlaybackSpeed":9.0}""")
        assertEquals(2f, DesktopSettingsStore(TokenHolder(), tmp).settings.value.vodPlaybackSpeed)

        File(tmp, "settings.json").writeText("""{"vodPlaybackSpeed":0.1}""")
        assertEquals(0.5f, DesktopSettingsStore(TokenHolder(), tmp).settings.value.vodPlaybackSpeed)
    }

    @Test fun aSpeedOutsideTheOptionsIsSavedAsTheNearestOne() {
        val store = DesktopSettingsStore(TokenHolder(), tmp)
        store.updateSettings { it.copy(vodPlaybackSpeed = 1.6f) }
        store.flush()
        assertEquals(1.5f, DesktopSettingsStore(TokenHolder(), tmp).settings.value.vodPlaybackSpeed)
    }
}
