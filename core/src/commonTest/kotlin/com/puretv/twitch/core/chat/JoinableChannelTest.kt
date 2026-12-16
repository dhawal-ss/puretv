package com.puretv.twitch.core.chat

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JoinableChannelTest {
    @Test
    fun realLoginsAreJoinable() {
        assertTrue(isJoinableChannel("forsen"))
        assertTrue(isJoinableChannel("theburntpeanut_247"))
        assertTrue(isJoinableChannel("_underscore_first"))
    }

    @Test
    fun aLineBreakCannotSmuggleASecondIrcCommand() {
        assertFalse(isJoinableChannel("a\r\nprivmsg #victim :spam"))
        assertFalse(isJoinableChannel("a\nprivmsg #victim :spam"))
    }

    @Test
    fun anythingElseIsRefused() {
        assertFalse(isJoinableChannel(""))
        assertFalse(isJoinableChannel("#forsen"))
        assertFalse(isJoinableChannel("for sen"))
        assertFalse(isJoinableChannel("Forsen")) // connect lowercases before checking
        assertFalse(isJoinableChannel("a".repeat(26)))
        assertFalse(isJoinableChannel("forsen/../x"))
    }
}
