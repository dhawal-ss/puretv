package com.puretv.twitch.desktop.player

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdBreakCaptureSaverTest {
    private val tmp: File = Files.createTempDirectory("capture-saver-test").toFile()
    private var now = 1_700_000_000_000L

    @AfterTest fun cleanup() { tmp.deleteRecursively() }

    private fun saver(keep: Int = 5, gap: Long = 60_000) = AdBreakCaptureSaver(File(tmp, "caps"), { now }, keep, gap)

    @Test fun writesTheTextAndNamesTheReason() {
        val file = saver().save("hello", "hold of 40 s")!!
        assertEquals("hello", file.readText())
        assertTrue(file.name.endsWith("-hold-of-40-s.txt"), file.name)
    }

    @Test fun automaticSavesAreSpacedApartButAManualOneAlwaysWrites() {
        val s = saver()
        assertNotNull(s.save("a", "hold"))
        now += 10_000
        assertNull(s.save("b", "hold"), "a second trigger within a minute is skipped")
        assertNotNull(s.save("c", "button", force = true))
        now += 61_000
        assertNotNull(s.save("d", "hold"))
    }

    @Test fun onlyTheNewestFilesAreKept() {
        val s = saver(keep = 3, gap = 0)
        repeat(6) { s.save("x$it", "hold"); now += 1_000 }
        val names = File(tmp, "caps").listFiles()!!.map { it.name }.sorted()
        assertEquals(3, names.size)
        assertEquals(setOf("x3", "x4", "x5"), names.map { File(File(tmp, "caps"), it).readText() }.toSet())
    }

    @Test fun twoSavesInTheSameSecondDoNotOverwriteEachOther() {
        val s = saver(gap = 0)
        val a = s.save("one", "hold", force = true)!!
        val b = s.save("two", "hold", force = true)!!
        assertEquals("one", a.readText())
        assertEquals("two", b.readText())
    }

    @Test fun anUnwritableFolderIsNotAnError() {
        val blocker = File(tmp, "file").also { it.writeText("") }
        assertNull(AdBreakCaptureSaver(File(blocker, "sub"), { now }).save("x", "hold"))
    }
}
