package com.puretv.twitch.android.data

import com.puretv.twitch.android.data.db.LocalFollowDao
import com.puretv.twitch.android.data.db.LocalFollowEntity
import com.puretv.twitch.core.follows.LocalFollow
import com.puretv.twitch.core.follows.LocalFollowStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * The phone's PureTV follows, in the Room `local_follows` table. Per device, not per
 * Twitch account: signing out or switching accounts leaves them alone. Entries need a
 * broadcaster id (the table's key); imports resolve or skip any without one.
 */
class RoomLocalFollowStore(private val dao: LocalFollowDao) : LocalFollowStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val follows: StateFlow<List<LocalFollow>> = dao.observeAll()
        .map { rows -> rows.map { it.toCore() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override suspend fun all(): List<LocalFollow> = dao.all().map { it.toCore() }

    override suspend fun add(follow: LocalFollow) {
        addAll(listOf(follow))
    }

    override suspend fun remove(broadcasterId: String, login: String) {
        if (broadcasterId.isNotBlank()) dao.deleteById(broadcasterId) else if (login.isNotBlank()) dao.deleteByLogin(login)
    }

    override suspend fun addAll(follows: List<LocalFollow>): Int {
        val rows = follows.filter { it.id.isNotBlank() && it.login.isNotBlank() }.map { it.toEntity() }
        if (rows.isEmpty()) return 0
        return dao.insertAll(rows).count { it != -1L }
    }

    private fun LocalFollowEntity.toCore() = LocalFollow(broadcasterId, login, displayName, avatarUrl, followedAt)

    private fun LocalFollow.toEntity() = LocalFollowEntity(
        broadcasterId = id,
        login = login.lowercase(),
        displayName = displayName,
        avatarUrl = avatarUrl,
        followedAt = followedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
    )
}
