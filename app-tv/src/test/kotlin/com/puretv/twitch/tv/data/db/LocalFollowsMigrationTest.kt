package com.puretv.twitch.tv.data.db

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * PureTV follows have to survive every update, so version 3 must open on top of any
 * version 2 TV database. Room refuses a migrated table that differs from the one it
 * generates, so the migration's SQL is compared with the `createSql` Room exported to
 * `schemas/.../3.json`. The phone's LocalFollowsMigrationTest does the same.
 */
class LocalFollowsMigrationTest {
    private val schema = File("schemas/com.puretv.twitch.tv.data.db.PureTvTvDatabase/3.json")

    private fun createSql(table: String): String {
        assertTrue(schema.exists(), "run :app-tv:assembleDebug to export ${schema.path}")
        val match = Regex("\"tableName\"\\s*:\\s*\"$table\"\\s*,\\s*\"createSql\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
            .find(schema.readText()) ?: error("$table is missing from 3.json")
        return match.groupValues[1].replace("\\u0060", "`").replace("\\\"", "\"").replace("\${TABLE_NAME}", table)
    }

    @Test
    fun migrationSqlMatchesTheExportedSchema() {
        assertEquals(createSql("local_follows"), LOCAL_FOLLOWS_CREATE_SQL)
    }

    @Test
    fun versionTwoTablesAreUnchanged() {
        // Version 3 is additive: the table version 2 added is exactly as it was.
        assertEquals(createSql("vod_progress"), VOD_PROGRESS_CREATE_SQL)
    }

    @Test
    fun theMigrationRunsFromTwoToThree() {
        assertEquals(2, MIGRATION_2_3.startVersion)
        assertEquals(3, MIGRATION_2_3.endVersion)
    }

    @Test
    fun everyOlderVersionHasAPath() {
        // No destructive fallback on TV any more, so 1 -> 2 -> 3 must chain.
        assertEquals(1, MIGRATION_1_2.startVersion)
        assertEquals(MIGRATION_1_2.endVersion, MIGRATION_2_3.startVersion)
    }

    @Test
    fun theOtherTablesMatchVersionTwo() {
        // Nothing but local_follows changed between 2.json and 3.json.
        val v2 = File("schemas/com.puretv.twitch.tv.data.db.PureTvTvDatabase/2.json").readText()
        for (table in listOf("cached_streams", "cached_channels", "cached_emotes", "watch_history", "search_history", "vod_progress")) {
            val old = Regex("\"tableName\"\\s*:\\s*\"$table\"\\s*,\\s*\"createSql\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
                .find(v2)?.groupValues?.get(1) ?: error("$table is missing from 2.json")
            assertEquals(old.replace("\\u0060", "`").replace("\\\"", "\"").replace("\${TABLE_NAME}", table), createSql(table), table)
        }
    }
}
