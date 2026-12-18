package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatEvent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoomModeNoticesTest {
    @Test fun roomModeRefusalsAreRecognised() {
        listOf(
            "msg_slowmode", "msg_emoteonly", "msg_subsonly", "msg_followersonly",
            "msg_followersonly_followed", "msg_followersonly_zero", "msg_r9k", "msg_verified_email",
        ).forEach { assertTrue(isRoomModeRejection(it), it) }
    }

    @Test fun otherNoticesAreNot() {
        listOf("msg_banned", "msg_channel_suspended", "host_on", "whisper_restricted", "").forEach {
            assertFalse(isRoomModeRejection(it), it)
        }
    }

    @Test fun onlyRefusalsAreCounted() {
        val events = listOf(
            ChatEvent.Notice(msgId = "msg_slowmode", text = "slow"),
            ChatEvent.Notice(msgId = "host_on", text = "hosting"),
            ChatEvent.Notice(msgId = "msg_subsonly", text = "subs"),
        )
        assertEquals(2, roomModeRejections(events))
        assertEquals(0, roomModeRejections(emptyList()))
    }
}
