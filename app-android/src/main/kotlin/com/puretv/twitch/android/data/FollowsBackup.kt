package com.puretv.twitch.android.data

import android.content.Context
import android.net.Uri
import com.puretv.twitch.core.api.TwitchApiClient
import com.puretv.twitch.core.follows.FollowStatus
import com.puretv.twitch.core.follows.LocalFollow
import com.puretv.twitch.core.follows.LocalFollowStore
import com.puretv.twitch.core.follows.LocalFollowsFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

/** What an import did: new follows, ones already saved, and entries that could not be used. */
data class FollowsImportResult(val added: Int, val alreadySaved: Int, val skipped: Int)

/**
 * Export and import of the phone's PureTV follows, the way the list survives an
 * uninstall or moves to a new phone (allowBackup is off, so Android will not carry
 * it). The file format is core's [LocalFollowsFile]; this only moves bytes through the
 * Storage Access Framework, off the main thread.
 */
class FollowsBackup(
    private val context: Context,
    private val store: LocalFollowStore,
    private val status: FollowStatus,
    private val api: TwitchApiClient,
) {
    /** Writes every PureTV follow to [uri]. Returns how many were written. */
    suspend fun export(uri: Uri): Int = withContext(Dispatchers.IO) {
        val follows = store.all()
        val text = LocalFollowsFile.encode(follows, System.currentTimeMillis())
        // "wt", not "w": some providers do not truncate on plain "w", which would leave
        // the tail of a longer old file after the new JSON.
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("Couldn't open the file")
        out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        follows.size
    }

    /**
     * Reads [uri] and adds every follow not already saved. Throws [IllegalArgumentException]
     * with a readable message when the file is not a follow list.
     */
    suspend fun import(uri: Uri): FollowsImportResult = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("Couldn't open that file.")
        val text = input.use { readCapped(it) }
        val parsed = LocalFollowsFile.decode(text)
        // The phone keys follows by broadcaster id. Entries without one (older desktop
        // lists) are looked up by login; any Twitch does not know are skipped.
        val (withId, withoutId) = parsed.follows.partition { it.id.isNotBlank() }
        val resolved = resolveIds(withoutId)
        val usable = withId + resolved
        val added = status.importLocal(usable)
        FollowsImportResult(
            added = added,
            alreadySaved = usable.size - added,
            skipped = parsed.skipped + (withoutId.size - resolved.size),
        )
    }

    private suspend fun resolveIds(follows: List<LocalFollow>): List<LocalFollow> {
        if (follows.isEmpty()) return emptyList()
        val ids = follows.map { it.login }.chunked(100).flatMap { chunk ->
            try {
                api.getUsers(logins = chunk)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                emptyList()
            }
        }.associate { it.login.lowercase() to it.id }
        return follows.mapNotNull { f -> ids[f.login.lowercase()]?.let { f.copy(id = it) } }
    }

    /** Reads at most [LocalFollowsFile.MAX_BYTES]; anything longer is refused without reading it all. */
    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > LocalFollowsFile.MAX_BYTES) throw IllegalArgumentException("That file is too big to be a follow list.")
            out.write(buffer, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
