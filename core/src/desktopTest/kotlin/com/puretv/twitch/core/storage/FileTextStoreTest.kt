package com.puretv.twitch.core.storage

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FileTextStoreTest {
    @Test
    fun renameMovesTheFileOverAnOlderOne() = runTest {
        val dir = Files.createTempDirectory("puretv-store").toFile()
        try {
            val store = FileTextStore(dir)
            store.write("a.json", "broken")
            store.write("a.json.bad", "older")
            store.rename("a.json", "a.json.bad")
            assertEquals("broken", store.read("a.json.bad"))
            assertNull(store.read("a.json"))
            // Nothing to move: nothing changes.
            store.rename("missing.json", "a.json.bad")
            assertEquals("broken", store.read("a.json.bad"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
