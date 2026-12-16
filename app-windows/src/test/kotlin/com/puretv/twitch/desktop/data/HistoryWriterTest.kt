package com.puretv.twitch.desktop.data

import com.puretv.twitch.core.history.WatchHistory
import com.puretv.twitch.core.history.WatchKind
import com.puretv.twitch.core.storage.FileTextStore
import com.puretv.twitch.core.vod.WatchProgress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The writer records off the caller, and what it wrote is there after a restart. */
class HistoryWriterTest {
    private val tmp: File = Files.createTempDirectory("history-writer-test").toFile()

    @AfterTest fun cleanup() { tmp.deleteRecursively() }

    @Test fun aVideoRecordIsWrittenAndSurvivesARestart() = runBlocking {
        val history = WatchHistory(FileTextStore(tmp), clock = { 1_000L })
        val progress = WatchProgress(
            vodId = "42", positionMs = 90_000, durationMs = 600_000, updatedAt = 1_000L,
            title = "Speedrun", channelLogin = "Someone", thumbnailUrl = "",
        )
        HistoryWriter(history).video(progress)
        withTimeout(5_000) { history.entries.first { it.isNotEmpty() } }
        // The file is written right after the in-memory list; give it the moment it needs.
        withTimeout(5_000) { while (!File(tmp, WatchHistory.FILE).isFile) kotlinx.coroutines.delay(10) }

        val reopened = WatchHistory(FileTextStore(tmp), clock = { 2_000L })
        reopened.load()
        val entry = reopened.entries.value.single()
        assertEquals(WatchKind.VIDEO, entry.kind)
        assertEquals("someone", entry.login)
        assertEquals(90_000L, entry.video?.positionMs)
    }
}
