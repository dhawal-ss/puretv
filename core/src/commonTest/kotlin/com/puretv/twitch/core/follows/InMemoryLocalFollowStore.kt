package com.puretv.twitch.core.follows

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A [LocalFollowStore] in memory, for tests. */
class InMemoryLocalFollowStore(initial: List<LocalFollow> = emptyList()) : LocalFollowStore {
    private val _follows = MutableStateFlow(initial)
    override val follows: StateFlow<List<LocalFollow>> = _follows.asStateFlow()
    var reads = 0

    override suspend fun all(): List<LocalFollow> {
        reads++
        return _follows.value
    }

    override suspend fun add(follow: LocalFollow) {
        if (_follows.value.holds(follow.id, follow.login)) return
        _follows.value = _follows.value + follow
    }

    override suspend fun remove(broadcasterId: String, login: String) {
        _follows.value = _follows.value.filterNot { it.matches(broadcasterId, login) }
    }

    override suspend fun addAll(follows: List<LocalFollow>): Int {
        val before = _follows.value.size
        follows.forEach { add(it) }
        return _follows.value.size - before
    }
}
