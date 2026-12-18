package com.puretv.twitch.desktop.data

import com.puretv.twitch.core.di.TokenHolder
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Super Resolution used to default to on, so every older settings file holds `true`
 * whether or not the viewer chose it. It is switched off once on the update; a viewer
 * who turns it back on after that keeps it.
 */
class SuperResolutionResetTest {
    private val tmp: File = Files.createTempDirectory("settings-sr-reset-test").toFile()
    private val file get() = File(tmp, "settings.json")

    @AfterTest fun cleanup() { tmp.deleteRecursively() }

    @Test fun anOlderFileWithItOnLoadsWithItOff() {
        file.writeText("""{"rtxSuperResolution":true,"rtxHdr":true}""")
        val settings = DesktopSettingsStore(TokenHolder(), tmp).settings.value
        assertFalse(settings.rtxSuperResolution)
        assertTrue(settings.rtxHdr, "only Super Resolution is reset")
    }

    @Test fun turnedBackOnAfterTheResetItStaysOn() {
        file.writeText("""{"rtxSuperResolution":true}""")
        val store = DesktopSettingsStore(TokenHolder(), tmp)
        store.updateSettings { it.copy(rtxSuperResolution = true) }
        store.flush()
        assertTrue(Regex(""""rtxDefaultsVersion"\s*:\s*1""").containsMatchIn(file.readText()))
        assertTrue(DesktopSettingsStore(TokenHolder(), tmp).settings.value.rtxSuperResolution)
        assertTrue(DesktopSettingsStore(TokenHolder(), tmp).settings.value.rtxSuperResolution, "a second restart does not reset it again")
    }

    @Test fun anyOtherSaveAlsoMarksTheFileAsReset() {
        file.writeText("""{"rtxSuperResolution":true}""")
        val store = DesktopSettingsStore(TokenHolder(), tmp)
        store.updateSettings { it.copy(adBreakCapture = true) }
        store.flush()
        assertFalse(DesktopSettingsStore(TokenHolder(), tmp).settings.value.rtxSuperResolution)
    }

    @Test fun theRule() {
        assertFalse(rtxSuperResolutionAfterReset(saved = true, fileVersion = 0))
        assertTrue(rtxSuperResolutionAfterReset(saved = true, fileVersion = RTX_DEFAULTS_VERSION))
        assertFalse(rtxSuperResolutionAfterReset(saved = false, fileVersion = RTX_DEFAULTS_VERSION))
        assertEquals(1, RTX_DEFAULTS_VERSION)
    }
}
