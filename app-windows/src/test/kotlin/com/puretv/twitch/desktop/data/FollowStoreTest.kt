package com.puretv.twitch.desktop.data

import com.puretv.twitch.core.follows.LocalFollow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FollowStoreTest {

    private val tmp: File = Files.createTempDirectory("followstore-test").toFile()

    @AfterTest
    fun cleanup() {
        tmp.deleteRecursively()
    }

    private fun channel(login: String) = FollowedChannel(
        id = "id-$login",
        login = login,
        displayName = login.replaceFirstChar { it.uppercase() },
    )

    @Test
    fun follow_adds_channel() {
        val store = FollowStore(tmp)
        store.follow(channel("ninja"))
        assertTrue(store.isFollowed("ninja"))
        assertEquals(1, store.followed.value.size)
    }

    @Test
    fun follow_is_idempotent_by_login_case_insensitive() {
        val store = FollowStore(tmp)
        store.follow(channel("ninja"))
        store.follow(channel("NINJA"))
        assertEquals(1, store.followed.value.size)
    }

    @Test
    fun unfollow_removes_channel() {
        val store = FollowStore(tmp)
        store.follow(channel("ninja"))
        store.unfollow("ninja")
        assertFalse(store.isFollowed("ninja"))
        assertTrue(store.followed.value.isEmpty())
    }

    @Test
    fun toggle_flips_state() {
        val store = FollowStore(tmp)
        store.toggle(channel("pokimane"))
        assertTrue(store.isFollowed("pokimane"))
        store.toggle(channel("pokimane"))
        assertFalse(store.isFollowed("pokimane"))
    }

    @Test
    fun persists_across_instances() {
        val first = FollowStore(tmp)
        first.follow(channel("shroud"))
        first.flush()
        val reopened = FollowStore(tmp)
        assertTrue(reopened.isFollowed("shroud"))
        assertEquals("Shroud", reopened.followed.value.first().displayName)
    }

    @Test
    fun a_file_written_by_an_older_version_loads_unchanged() {
        // The bare array earlier versions wrote: no followedAt, one entry without an id.
        File(tmp, "following.json").writeText(
            """[{"id":"71092938","login":"xqc","displayName":"xQc","profileImageUrl":"https://static-cdn.jtvnw.net/a.png"},""" +
                """{"id":"","login":"oldpin","displayName":"OldPin"}]""",
        )
        val store = FollowStore(tmp)
        assertEquals(
            listOf(
                FollowedChannel("71092938", "xqc", "xQc", "https://static-cdn.jtvnw.net/a.png", followedAt = 0),
                FollowedChannel("", "oldpin", "OldPin", followedAt = 0),
            ),
            store.followed.value,
        )
        assertEquals(listOf("xqc", "oldpin"), store.follows.value.map { it.login })
        // Writing again keeps both entries and their fields.
        store.follow(channel("ninja"))
        store.flush()
        val reopened = FollowStore(tmp).followed.value
        assertEquals(listOf("xqc", "oldpin", "ninja"), reopened.map { it.login })
        assertEquals("https://static-cdn.jtvnw.net/a.png", reopened[0].profileImageUrl)
        assertEquals("", reopened[1].id)
    }

    @Test
    fun as_a_local_follow_store_it_adds_matches_and_removes() = runBlocking {
        val store = FollowStore(tmp, clock = { 1_000L })
        store.add(LocalFollow("1", "alpha", "Alpha"))
        assertEquals(1_000L, store.followed.value.single().followedAt, "a new follow is stamped")
        // Same id, or same login, counts as already saved.
        assertEquals(1, store.addAll(listOf(LocalFollow("1", "renamed", "R"), LocalFollow("2", "ALPHA", "A"), LocalFollow("3", "beta", "Beta"))))
        assertEquals(listOf("alpha", "beta"), store.all().map { it.login })
        store.remove("3", "beta")
        assertEquals(listOf("alpha"), store.all().map { it.login })
    }

    @Test
    fun remove_finds_an_old_entry_saved_without_an_id_by_its_login() = runBlocking {
        File(tmp, "following.json").writeText("""[{"id":"","login":"oldpin","displayName":"OldPin"}]""")
        val store = FollowStore(tmp)
        store.remove("", "OldPin")
        assertTrue(store.all().isEmpty())
        assertTrue(store.followed.value.isEmpty())
    }
}
