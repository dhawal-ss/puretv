package com.puretv.twitch.android.data.db

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * PureTV follows have to survive every update, so version 3 must open on top of any
 * version 2 database. Room refuses a migrated table that differs from the one it
 * generates, so the migration's SQL is compared with the `createSql` Room exported to
 * `schemas/.../3.json`, as VodProgressMigrationTest does for version 2.
 */
class LocalFollowsMigrationTest {
    private val schema = File("schemas/com.puretv.twitch.android.data.db.PureTvDatabase/3.json")

    private fun createSql(table: String): String {
        assertTrue(schema.exists(), "run :app-android:assembleDebug to export ${schema.path}")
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
}
