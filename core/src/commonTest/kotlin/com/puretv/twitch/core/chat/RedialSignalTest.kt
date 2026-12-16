package com.puretv.twitch.core.chat

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RedialSignalTest {

    @Test
    fun aRequestWhileConnectedDoesNotCutTheNextBackoffShort() = runTest {
        val signal = RedialSignal()
        signal.beforeDial()
        signal.onWelcome()
        signal.request() // the network blipped while chat stayed up
        signal.onClosed(wasWelcomed = true)

        assertFalse(signal.await(1_000), "the drop much later must still back off")
    }

    @Test
    fun aRequestWhileDiallingIsAnsweredByTheWelcome() = runTest {
        val signal = RedialSignal()
        signal.beforeDial()
        signal.request()
        signal.onWelcome()
        signal.onClosed(wasWelcomed = true)

        assertFalse(signal.await(1_000))
    }

    @Test
    fun aRequestDuringTheBackoffDialsAtOnce() = runTest {
        val signal = RedialSignal()
        signal.beforeDial()
        signal.onWelcome()
        signal.onClosed(wasWelcomed = true)
        signal.request()

        assertTrue(signal.await(30_000))
    }

    @Test
    fun aRefusedDialStillListensForTheNetwork() = runTest {
        val signal = RedialSignal()
        signal.beforeDial()
        signal.request() // arrived while a dial that never got welcomed was failing
        signal.onClosed(wasWelcomed = false)

        assertTrue(signal.await(30_000))
    }
}
