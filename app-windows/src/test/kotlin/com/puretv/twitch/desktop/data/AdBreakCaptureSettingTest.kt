package com.puretv.twitch.desktop.data

import com.puretv.twitch.core.di.TokenHolder
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The ad-break capture is the viewer's choice: off for everyone until they turn it on, and it is remembered. */
class AdBreakCaptureSettingTest {
    private val tmp: File = Files.createTempDirectory("settings-ad-capture-test").toFile()

    @AfterTest fun cleanup() { tmp.deleteRecursively() }

    @Test fun offByDefaultAndForOlderFiles() {
        assertFalse(DesktopSettingsStore(TokenHolder(), tmp).settings.value.adBreakCapture)
        File(tmp, "settings.json").writeText("""{"preferredQuality":"source"}""")
        assertFalse(DesktopSettingsStore(TokenHolder(), tmp).settings.value.adBreakCapture)
    }

    @Test fun survivesARestart() {
        val store = DesktopSettingsStore(TokenHolder(), tmp)
        store.updateSettings { it.copy(adBreakCapture = true) }
        store.flush()

        assertTrue(Regex(""""adBreakCapture"\s*:\s*true""").containsMatchIn(File(tmp, "settings.json").readText()))
        assertEquals(true, DesktopSettingsStore(TokenHolder(), tmp).settings.value.adBreakCapture)
    }
}
