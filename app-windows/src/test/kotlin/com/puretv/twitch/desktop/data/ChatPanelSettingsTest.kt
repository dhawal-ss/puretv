package com.puretv.twitch.desktop.data

import com.puretv.twitch.core.di.TokenHolder
import com.puretv.twitch.core.model.ChatOverlayBounds
import com.puretv.twitch.desktop.ui.chat.ChatLayout
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The chat panel's width, place, opacity and open state survive a restart; older files load the defaults. */
class ChatPanelSettingsTest {
    private val tmp: File = Files.createTempDirectory("chat-panel-settings").toFile()

    @AfterTest fun cleanup() { tmp.deleteRecursively() }

    @Test fun defaults() {
        val s = DesktopSettingsStore(TokenHolder(), tmp).settings.value
        assertEquals(ChatLayout.DEFAULT_W, s.desktopChatWidthDp)
        assertEquals("side", s.desktopChatPlacement)
        assertEquals(0.72f, s.desktopChatOverlayOpacity)
        assertTrue(s.desktopChatOpen)
    }

    @Test fun changesAreKept() {
        val store = DesktopSettingsStore(TokenHolder(), tmp)
        val bounds = ChatOverlayBounds(0.35f, 0.72f, 811, 515)
        store.updateSettings {
            it.copy(desktopChatWidthDp = 420f, desktopChatPlacement = "overlay", desktopChatOverlayOpacity = 0.3f,
                desktopChatOpen = false, desktopChatOverlayBounds = bounds)
        }
        store.flush()
        val s = DesktopSettingsStore(TokenHolder(), tmp).settings.value
        assertEquals(420f, s.desktopChatWidthDp)
        assertEquals(bounds, s.desktopChatOverlayBounds)
        assertEquals("overlay", s.desktopChatPlacement)
        assertEquals(0.3f, s.desktopChatOverlayOpacity)
        assertFalse(s.desktopChatOpen)
    }

    @Test fun aFileFromBeforeTheSettingsLoadsTheDefaults() {
        File(tmp, "settings.json").writeText("""{"preferredQuality":"auto","chatTimestamps":true}""")
        val s = DesktopSettingsStore(TokenHolder(), tmp).settings.value
        assertTrue(s.chatTimestamps)
        assertNull(s.desktopChatOverlayBounds)
        assertEquals(ChatLayout.DEFAULT_W, s.desktopChatWidthDp)
        assertEquals("side", s.desktopChatPlacement)
        assertTrue(s.desktopChatOpen)
    }

    @Test fun outOfRangeValuesAreMadeSafe() {
        File(tmp, "settings.json").writeText("""{"desktopChatWidthDp":9000,"desktopChatOverlayOpacity":4.5,"desktopChatOverlayBounds":{"x":2,"y":-3,"widthDp":100,"heightDp":-1}}""")
        val s = DesktopSettingsStore(TokenHolder(), tmp).settings.value
        assertNull(s.desktopChatOverlayBounds)
        assertEquals(ChatLayout.MAX_W, s.desktopChatWidthDp)
        assertEquals(1f, s.desktopChatOverlayOpacity)
    }
}
