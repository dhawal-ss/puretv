package com.puretv.twitch.desktop.ui

import com.puretv.twitch.desktop.platform.HostOs
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MainWindowStateTest {
    // A 1920x1080 primary monitor with a 40 high taskbar, and a second one to its left.
    private val primary = MiniRect(0, 0, 1920, 1040)
    private val left = MiniRect(-2560, 0, 2560, 1400)
    private val desk = listOf(primary, left)

    @Test fun theFirstStartOpensMaximizedOnTheMainMonitor() {
        val launch = MainWindowPlacement.resolve(null, desk, primary, HostOs.WINDOWS)
        assertTrue(launch.maximized)
        // Un-maximizing then gives most of the screen, centred, not a small window.
        assertEquals(MiniRect(192, 104, 1536, 832), launch.normal)
        assertEquals(launch.normal, launch.bounds)
    }

    @Test fun opensWhereItWasLeftOnTheMonitorItWasLeftOn() {
        val saved = MainWindowState(-2000, 100, 1400, 900, maximized = false)
        val launch = MainWindowPlacement.resolve(saved, desk, primary, HostOs.WINDOWS)
        assertEquals(saved.normal, launch.bounds)
        assertEquals(false, launch.maximized)
    }

    @Test fun keepsTheSizeItUnMaximizesTo() {
        val saved = MainWindowState(300, 200, 1200, 700, maximized = true)
        val launch = MainWindowPlacement.resolve(saved, desk, primary, HostOs.WINDOWS)
        assertTrue(launch.maximized)
        assertEquals(saved.normal, launch.normal)
        assertEquals(saved.normal, launch.bounds)
    }

    @Test fun aSpotOnAMonitorThatIsGoneComesBackOntoOneThatIsThere() {
        val saved = MainWindowState(-2000, 100, 1400, 900, maximized = false)
        val launch = MainWindowPlacement.resolve(saved, listOf(primary), primary, HostOs.WINDOWS)
        val b = launch.bounds
        assertTrue(b.x >= 0 && b.x + b.width <= 1920 && b.y >= 0 && b.y + b.height <= 1040, "$b")
    }

    @Test fun aWindowBiggerThanItsMonitorNowIsShrunkToFit() {
        val saved = MainWindowState(0, 0, 2400, 1300, maximized = false)
        val b = MainWindowPlacement.resolve(saved, listOf(primary), primary, HostOs.WINDOWS).bounds
        assertEquals(MiniRect(0, 0, 1920, 1040), b)
    }

    @Test fun neverOpensBelowTheMinimumWindow() {
        val saved = MainWindowState(100, 100, 200, 100, maximized = false)
        val b = MainWindowPlacement.resolve(saved, desk, primary, HostOs.WINDOWS).bounds
        assertEquals(NewWindowLayout.MIN_WIDTH, b.width)
        assertEquals(NewWindowLayout.MIN_HEIGHT, b.height)
    }

    @Test fun linuxOpensAMaximizedWindowAtItsWorkArea() {
        val saved = MainWindowState(-2000, 100, 1400, 900, maximized = true)
        val launch = MainWindowPlacement.resolve(saved, desk, primary, HostOs.LINUX)
        assertEquals(left, launch.bounds)
        assertEquals(saved.normal, launch.normal)
        assertEquals(primary, MainWindowPlacement.resolve(null, desk, primary, HostOs.LINUX).bounds)
    }

    @Test fun readsWhatItWritesAndRefusesDamagedFiles() {
        val state = MainWindowState(-10, 20, 1300, 800, maximized = true)
        assertEquals(state, MainWindowPlacement.parse(MainWindowPlacement.encode(state)))
        assertNull(MainWindowPlacement.parse(""))
        assertNull(MainWindowPlacement.parse("{\"x\":1"))
        assertNull(MainWindowPlacement.parse("{\"x\":0,\"y\":0,\"width\":0,\"height\":800,\"maximized\":false}"))
        assertNull(MainWindowPlacement.parse("{\"x\":9000000,\"y\":0,\"width\":800,\"height\":800,\"maximized\":false}"))
        // A newer version's extra field does not lose the place.
        assertEquals(state, MainWindowPlacement.parse("{\"x\":-10,\"y\":20,\"width\":1300,\"height\":800,\"maximized\":true,\"monitor\":2}"))
    }

    @Test fun theStoreWritesTheLastStateNotedAndReadsItBack() {
        val dir = Files.createTempDirectory("main-window").toFile()
        try {
            val file = File(dir, "main-window.json")
            val store = MainWindowStore(file)
            assertNull(store.load())
            store.remember(MainWindowState(1, 2, 1000, 700, maximized = false))
            store.remember(MainWindowState(5, 6, 1100, 750, maximized = true))
            store.flush()
            assertEquals(MainWindowState(5, 6, 1100, 750, maximized = true), MainWindowStore(file).load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun noMonitorsAtAllStillOpensSomewhere() {
        val launch = MainWindowPlacement.resolve(null, emptyList(), null, HostOs.WINDOWS)
        assertTrue(launch.maximized)
        assertEquals(NewWindowLayout.DEFAULT_WIDTH, launch.bounds.width)
    }
}
