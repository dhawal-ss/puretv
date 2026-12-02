package com.puretv.twitch.core.follows

import com.puretv.twitch.core.model.StreamInfo
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.coroutines.cancellation.CancellationException

/**
 * A channel followed in PureTV itself ("PureTV follow"): kept on this device, for
 * whoever uses the app, next to (never instead of) the viewer's Twitch follows.
 * Twitch does not let other apps follow for you, so this is how PureTV remembers a
 * channel without a trip to twitch.tv.
 *
 * [id] is the Twitch broadcaster id. Desktop lists saved before ids were recorded
 * can hold a blank one; those match by [login].
 */
data class LocalFollow(
    val id: String,
    val login: String,
    val displayName: String,
    val avatarUrl: String = "",
    /** Epoch millis when it was followed in PureTV; 0 when unknown (older desktop lists). */
    val followedAt: Long = 0,
) {
    fun toRef() = FollowedRef(id, login, displayName)

    /** Same channel as ([broadcasterId], [login]): by id when both have one, else by login. */
    fun matches(broadcasterId: String, login: String): Boolean =
        if (id.isNotBlank() && broadcasterId.isNotBlank()) id == broadcasterId
        else login.isNotBlank() && this.login.equals(login, ignoreCase = true)
}

/** True when [follows] holds the channel ([broadcasterId], [login]). */
fun List<LocalFollow>.holds(broadcasterId: String, login: String): Boolean = any { it.matches(broadcasterId, login) }

/**
 * Where an app keeps its PureTV follows: Room on the phone, `following.json` on desktop.
 * Must survive app updates; nothing here is ever dropped because of a Twitch refresh.
 */
interface LocalFollowStore {
    /** The current list, for the UI. May briefly be empty before storage is first read. */
    val follows: StateFlow<List<LocalFollow>>

    /** The list as stored right now. Merges use this, never a possibly-unloaded [follows]. */
    suspend fun all(): List<LocalFollow>

    /** Saves [follow]; one that is already saved keeps its original [LocalFollow.followedAt]. */
    suspend fun add(follow: LocalFollow)

    /** Removes the channel ([broadcasterId], [login]), matched as [LocalFollow.matches] does. */
    suspend fun remove(broadcasterId: String, login: String)

    /** Saves every one of [follows] not already saved. Returns how many were new. */
    suspend fun addAll(follows: List<LocalFollow>): Int
}

/**
 * Removes repeats: by broadcaster id where there is one, then by lowercased login, so a
 * legacy blank-id entry and an id'd entry for the same channel collapse to the first.
 */
fun <T> List<T>.distinctFollows(id: (T) -> String, login: (T) -> String): List<T> {
    val ids = HashSet<String>()
    val logins = HashSet<String>()
    return filter { item ->
        val i = id(item)
        val l = login(item).lowercase()
        val fresh = (i.isBlank() || i !in ids) && (l.isBlank() || l !in logins)
        if (fresh) {
            if (i.isNotBlank()) ids += i
            if (l.isNotBlank()) logins += l
        }
        fresh
    }
}

/**
 * [alreadyLive] plus whichever of [local] are live and not already in it. Asks by
 * broadcaster id (`GET /streams?user_id=`, 100 a call) and by login only for entries
 * without an id. Best effort: a failed batch leaves its channels out instead of failing
 * the whole feed, so the viewer's Twitch follows still show.
 */
suspend fun withLiveLocalFollows(
    alreadyLive: List<StreamInfo>,
    local: List<LocalFollow>,
    byIds: suspend (List<String>) -> List<StreamInfo>,
    byLogins: suspend (List<String>) -> List<StreamInfo>,
): List<StreamInfo> = coroutineScope {
    val liveIds = alreadyLive.mapTo(HashSet()) { it.userId }
    val liveLogins = alreadyLive.mapTo(HashSet()) { it.userLogin.lowercase() }
    val missing = local.filterNot { (it.id.isNotBlank() && it.id in liveIds) || it.login.lowercase() in liveLogins }
    val ids = missing.mapNotNull { it.id.ifBlank { null } }.distinct()
    val logins = missing.filter { it.id.isBlank() }.map { it.login.lowercase() }.distinct()
    val batches = ids.chunked(100).map { chunk -> async { bestEffort { byIds(chunk) } } } +
        logins.chunked(100).map { chunk -> async { bestEffort { byLogins(chunk) } } }
    (alreadyLive + batches.awaitAll().flatten()).distinctFollows({ it.userId }, { it.userLogin })
}

private suspend fun <T> bestEffort(block: suspend () -> List<T>): List<T> =
    try {
        block()
    } catch (c: CancellationException) {
        throw c
    } catch (_: Throwable) {
        emptyList()
    }

/** What an import file held: the usable follows, and how many entries were not usable. */
data class LocalFollowsImport(val follows: List<LocalFollow>, val skipped: Int)

/**
 * The export file, a small JSON document:
 *
 * ```
 * {"format":"puretv-follows","version":1,"exportedAt":1767225600000,
 *  "follows":[{"id":"12826","login":"twitch","displayName":"Twitch","avatarUrl":"https://static-cdn.jtvnw.net/...","followedAt":1767225600000}]}
 * ```
 *
 * [decode] also takes desktop's `following.json` (a bare array with `profileImageUrl`),
 * so a desktop list can move to a phone. Input is untrusted: anything malformed is
 * skipped, never stored, and an avatar is kept only from Twitch's own image host,
 * since the app loads that URL as-is.
 */
object LocalFollowsFile {
    const val FORMAT = "puretv-follows"
    const val VERSION = 1

    /** Larger files are refused outright; read no more than this many bytes. */
    const val MAX_BYTES = 2 * 1024 * 1024

    /** Entries past this many are ignored. */
    const val MAX_ENTRIES = 10_000

    const val MIME_TYPE = "application/json"
    const val SUGGESTED_NAME = "puretv-follows.json"

    private const val AVATAR_HOST = "https://static-cdn.jtvnw.net/"
    private val LOGIN = Regex("^[a-z0-9_]{1,25}$")
    private val ID = Regex("^[0-9]{1,20}$")
    private val json = Json { prettyPrint = true }

    fun encode(follows: List<LocalFollow>, exportedAtMs: Long): String = json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("format", FORMAT)
            put("version", VERSION)
            put("exportedAt", exportedAtMs)
            put(
                "follows",
                buildJsonArray {
                    follows.forEach { f ->
                        add(
                            buildJsonObject {
                                put("id", f.id)
                                put("login", f.login)
                                put("displayName", f.displayName)
                                put("avatarUrl", f.avatarUrl)
                                put("followedAt", f.followedAt)
                            },
                        )
                    }
                },
            )
        },
    )

    /** Parses an export (or a desktop `following.json`). Throws [IllegalArgumentException] when it is neither. */
    fun decode(text: String): LocalFollowsImport {
        require(text.length <= MAX_BYTES) { "That file is too big to be a follow list." }
        val root = try {
            Json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            throw IllegalArgumentException("That file isn't a PureTV follow list.")
        }
        val entries: List<JsonElement> = when {
            root is JsonArray -> root
            root is JsonObject && root["follows"] is JsonArray -> {
                val format = (root["format"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                require(format == null || format == FORMAT) { "That file isn't a PureTV follow list." }
                root["follows"] as JsonArray
            }
            else -> throw IllegalArgumentException("That file isn't a PureTV follow list.")
        }
        val parsed = entries.take(MAX_ENTRIES).map { entry(it) }
        // Entries that carry an id go first, so a duplicate without one never wins over it.
        val usable = parsed.filterNotNull().sortedBy { it.id.isBlank() }.distinctFollows({ it.id }, { it.login })
        return LocalFollowsImport(usable, skipped = entries.size - usable.size)
    }

    private fun entry(element: JsonElement): LocalFollow? {
        val obj = element as? JsonObject ?: return null
        fun str(key: String): String? = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val login = str("login")?.trim()?.lowercase()?.takeIf { LOGIN.matches(it) } ?: return null
        val id = str("id")?.trim()?.takeIf { ID.matches(it) }.orEmpty()
        val name = cleanName(str("displayName")).ifBlank { login }
        val avatar = (str("avatarUrl") ?: str("profileImageUrl"))?.trim()
            ?.takeIf { it.startsWith(AVATAR_HOST) && it.length <= 512 && it.none { c -> c.isWhitespace() } }
            .orEmpty()
        val followedAt = (obj["followedAt"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
            ?.takeIf { it >= 0 } ?: 0L
        return LocalFollow(id = id, login = login, displayName = name, avatarUrl = avatar, followedAt = followedAt)
    }

    /** Display names: control and text-direction characters out, at most 64 characters. */
    private fun cleanName(raw: String?): String =
        raw.orEmpty().filterNot { it.isISOControl() || it.isBidiControl() }.trim().take(64)

    private fun Char.isBidiControl(): Boolean =
        this == '\u200E' || this == '\u200F' || this == '\u061C' || this in '\u202A'..'\u202E' || this in '\u2066'..'\u2069'
}
