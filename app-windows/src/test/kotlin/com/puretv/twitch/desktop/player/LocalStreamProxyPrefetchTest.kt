package com.puretv.twitch.desktop.player

import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class LocalStreamProxyPrefetchTest {
    @Test
    fun aSegmentUpToTheCapIsReadWhole() = runTest {
        val bytes = ByteArray(200_000) { it.toByte() }
        assertContentEquals(bytes, LocalStreamProxy.readCapped(ByteReadChannel(bytes), 200_000))
    }

    @Test
    fun aBodyPastTheCapIsDroppedInsteadOfBuffered() = runTest {
        assertNull(LocalStreamProxy.readCapped(ByteReadChannel(ByteArray(200_001)), 200_000))
    }
}
