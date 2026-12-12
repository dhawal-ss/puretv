package com.puretv.twitch.desktop.player

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RtxCrashSentinelTest {
    private val dir: File = Files.createTempDirectory("rtx-sentinel").toFile()
    private val file = File(dir, "rtx-playing.flag")
    private val sr = RtxVideoChoice(superResolution = true, hdr = false)

    @AfterTest fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test fun theNoteIsThereOnlyWhileRtxVideoPlays() {
        val sentinel = RtxCrashSentinel(file)
        sentinel.playing(this, sr)
        sentinel.awaitWrites()
        assertTrue(file.exists())
        sentinel.stopped(this)
        sentinel.awaitWrites()
        assertFalse(file.exists())
    }

    @Test fun playingWithoutRtxVideoLeavesNoNote() {
        val sentinel = RtxCrashSentinel(file)
        sentinel.playing(this, RtxVideoChoice.NONE)
        sentinel.awaitWrites()
        assertFalse(file.exists())
        // Moving to an instance without RTX Video while playing clears it.
        sentinel.playing(this, sr)
        sentinel.playing(this, RtxVideoChoice.NONE)
        sentinel.awaitWrites()
        assertFalse(file.exists())
    }

    @Test fun aSessionThatNeverStoppedIsFoundAtTheNextStartOnce() {
        val before = RtxCrashSentinel(file)
        before.playing(this, RtxVideoChoice(superResolution = true, hdr = true))
        before.awaitWrites()
        // The process is gone without stopping: the next start finds what was in use.
        val next = RtxCrashSentinel(file)
        assertEquals(RtxCrashSentinel.Leftover(superResolution = true, hdr = true), next.takeLeftover())
        assertNull(next.takeLeftover())
    }

    @Test fun aCleanQuitLeavesNothingBehind() {
        val sentinel = RtxCrashSentinel(file)
        sentinel.playing(this, sr)
        sentinel.clear()
        assertNull(RtxCrashSentinel(file).takeLeftover())
    }

    @Test fun readsWhatItWritesAndTreatsAnythingElseAsBoth() {
        val l = RtxCrashSentinel.Leftover(superResolution = true, hdr = false)
        assertEquals(l, RtxCrashSentinel.parse(RtxCrashSentinel.format(l)))
        val both = RtxCrashSentinel.Leftover(superResolution = true, hdr = true)
        assertEquals(both, RtxCrashSentinel.parse(""))
        assertEquals(both, RtxCrashSentinel.parse("garbage"))
        assertEquals(both, RtxCrashSentinel.parse("sr=false hdr=false"))
    }
}
