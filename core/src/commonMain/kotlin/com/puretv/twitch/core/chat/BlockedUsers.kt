package com.puretv.twitch.core.chat

import com.puretv.twitch.core.storage.TextStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

/**
 * The chatters this viewer blocked with `/block`, so their messages stay out of chat.
 * Twitch's chat server still delivers a blocked user's lines to anyone reading the
 * room over IRC, so hiding them is the app's job.
 *
 * Only blocks made here are known: reading the viewer's whole block list from Twitch
 * needs a scope PureTV does not ask for yet, so a block made on twitch.tv does not
 * show up until it is (and nothing here pretends otherwise). With a [store] the list
 * survives a restart; without one it lasts the session.
 *
 * [contains] is a plain read of an immutable snapshot, safe to call on every incoming
 * line from the chat collector.
 */
class BlockedUsers(private val store: TextStore? = null) {
    @Volatile private var logins: Set<String> = emptySet()
    private val lock = Mutex()
    private var loaded = false
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(String.serializer())

    /** True when [login] (any case) is blocked. */
    fun contains(login: String): Boolean = login.isNotEmpty() && login.lowercase() in logins

    /** Reads the saved list once; call before the first chat line is shown. A later call does nothing. */
    suspend fun ensureLoaded() {
        lock.withLock { loadLocked() }
    }

    private suspend fun loadLocked() {
        if (loaded) return
        loaded = true
        val saved = runCatching { store?.read(FILE)?.let { json.decodeFromString(serializer, it) } }.getOrNull()
        if (saved != null) logins = logins + saved.map { it.lowercase() }
    }

    suspend fun add(login: String) = change { it + login.lowercase() }

    suspend fun remove(login: String) = change { it - login.lowercase() }

    /**
     * Takes the viewer's block list from Twitch as the truth: blocks made on twitch.tv or in
     * another app appear, and people unblocked there stop being hidden. Only call it with a
     * list Twitch actually returned; on any failure the list stays as it was.
     */
    suspend fun replaceWith(fromTwitch: Collection<String>) {
        lock.withLock {
            loadLocked()
            logins = fromTwitch.mapTo(LinkedHashSet()) { it.lowercase() }
            runCatching { store?.write(FILE, json.encodeToString(serializer, logins.sorted())) }
        }
    }

    /** How many chatters are blocked right now. */
    val size: Int get() = logins.size

    private suspend fun change(edit: (Set<String>) -> Set<String>) {
        lock.withLock {
            // A /block typed before the saved list was read must not overwrite it.
            loadLocked()
            logins = edit(logins)
            runCatching { store?.write(FILE, json.encodeToString(serializer, logins.sorted())) }
        }
    }

    private companion object {
        const val FILE = "blocked-users.json"
    }
}
