package com.puretv.twitch.core.stream

import com.puretv.twitch.core.adblock.BackupStreamResolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerTypeOrderTest {
    @Test
    fun theAppsUseTheOrderAsWritten() {
        assertEquals(PlayerTypeOrder.PRIMARY, StreamResolver.PRIMARY_PLAYER_TYPE)
        assertEquals(PlayerTypeOrder.BACKUPS, BackupStreamResolver.DEFAULT_BACKUP_PLAYER_TYPES)
        assertEquals("embed", PlayerTypeOrder.PRIMARY)
        assertEquals(listOf("frontpage", "popout"), PlayerTypeOrder.BACKUPS)
    }

    @Test
    fun aBackupIsNeverThePrimaryAgainNorACappedOrAdHeavyType() {
        assertFalse(PlayerTypeOrder.PRIMARY in PlayerTypeOrder.BACKUPS, "re-asking the primary's session finds the same ad")
        val used = PlayerTypeOrder.BACKUPS + PlayerTypeOrder.PRIMARY
        assertTrue(used.none { it in PlayerTypeOrder.CAPPED }, "capped types would drop the picture to 480p or 360p")
        assertFalse("site" in used, "site had an ad whenever the others did")
        assertEquals(used.size, used.toSet().size)
    }
}
