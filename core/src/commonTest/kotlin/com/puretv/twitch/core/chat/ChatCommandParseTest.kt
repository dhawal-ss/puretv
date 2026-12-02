package com.puretv.twitch.core.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatCommandParseTest {
    private fun command(input: String): ChatCommand {
        val parsed = parseChatInput(input)
        assertIs<ParsedChatInput.Command>(parsed, "expected a command for \"$input\", got $parsed")
        return parsed.command
    }

    private fun invalid(input: String): String {
        val parsed = parseChatInput(input)
        assertIs<ParsedChatInput.Invalid>(parsed, "expected a refusal for \"$input\", got $parsed")
        return parsed.text
    }

    @Test fun plainChatAndLoneSlashesAreMessages() {
        assertEquals(ParsedChatInput.Message("hello there"), parseChatInput("hello there"))
        assertEquals(ParsedChatInput.Message("/"), parseChatInput("/"))
        assertEquals(ParsedChatInput.Message("/ shrug"), parseChatInput("/ shrug"))
        assertEquals(ParsedChatInput.Message("a /ban b"), parseChatInput("a /ban b"))
    }

    @Test fun meKeepsItsText() {
        assertEquals(ChatCommand.Me("waves hello"), command("/me waves hello"))
        assertTrue(invalid("/me").startsWith("Usage"))
    }

    @Test fun whisperTakesALoginAndTheRest() {
        assertEquals(ChatCommand.Whisper("bob", "hi there  friend"), command("/w @Bob hi there  friend"))
        assertEquals(ChatCommand.Whisper("bob", "hi"), command("/WHISPER bob hi"))
        assertTrue(invalid("/w bob").startsWith("Usage"))
        assertTrue(invalid("/w").startsWith("Usage"))
        assertTrue(invalid("/w b.o.b hi").contains("isn't a Twitch username"))
    }

    @Test fun blockAndUnblock() {
        assertEquals(ChatCommand.Block("bob"), command("/block bob"))
        assertEquals(ChatCommand.Unblock("bob_2"), command("/unblock @BOB_2"))
    }

    @Test fun banWithAndWithoutReason() {
        assertEquals(ChatCommand.Ban("bob", null), command("/ban bob"))
        assertEquals(ChatCommand.Ban("bob", "spamming links"), command("/ban bob spamming links"))
        assertEquals(ChatCommand.Unban("bob"), command("/unban bob"))
    }

    @Test fun timeoutDurationsAndReasons() {
        assertEquals(ChatCommand.Timeout("bob", 600, null), command("/timeout bob"))
        assertEquals(ChatCommand.Timeout("bob", 30, null), command("/timeout bob 30"))
        assertEquals(ChatCommand.Timeout("bob", 600, "chill"), command("/timeout bob 10m chill"))
        assertEquals(ChatCommand.Timeout("bob", 5_400, null), command("/timeout bob 1h30m"))
        assertEquals(ChatCommand.Timeout("bob", 1_209_600, null), command("/timeout bob 2w"))
        // A word that is not a duration is the reason, with the default length.
        assertEquals(ChatCommand.Timeout("bob", 600, "spam"), command("/timeout bob spam"))
        assertTrue(invalid("/timeout bob 3w").contains("2 weeks"))
        assertTrue(invalid("/timeout bob 0").contains("2 weeks"))
        assertEquals(ChatCommand.Untimeout("bob"), command("/untimeout bob"))
    }

    @Test fun clearAndDelete() {
        assertEquals(ChatCommand.Clear, command("/clear"))
        assertEquals(ChatCommand.Delete("abc-123"), command("/delete abc-123"))
        assertTrue(invalid("/delete").startsWith("Usage"))
    }

    @Test fun roomModes() {
        assertEquals(ChatCommand.Slow(30), command("/slow"))
        assertEquals(ChatCommand.Slow(10), command("/slow 10"))
        assertEquals(ChatCommand.Slow(120), command("/slow 2m"))
        assertTrue(invalid("/slow 2").contains("3 to 120"))
        assertTrue(invalid("/slow 121").contains("3 to 120"))
        assertEquals(ChatCommand.Slow(null), command("/slowoff"))

        assertEquals(ChatCommand.FollowersOnly(0), command("/followers"))
        assertEquals(ChatCommand.FollowersOnly(10), command("/followers 10"))
        assertEquals(ChatCommand.FollowersOnly(60), command("/followers 1h"))
        assertEquals(ChatCommand.FollowersOnly(10_080), command("/followers 1w"))
        assertEquals(ChatCommand.FollowersOnly(129_600), command("/followers 3mo"))
        assertTrue(invalid("/followers 4mo").contains("3 months"))
        assertTrue(invalid("/followers soon").startsWith("Usage"))
        assertEquals(ChatCommand.FollowersOnly(null), command("/followersoff"))

        assertEquals(ChatCommand.SubscribersOnly(true), command("/subscribers"))
        assertEquals(ChatCommand.SubscribersOnly(false), command("/subscribersoff"))
        assertEquals(ChatCommand.EmoteOnly(true), command("/emoteonly"))
        assertEquals(ChatCommand.EmoteOnly(false), command("/emoteonlyoff"))
        assertEquals(ChatCommand.UniqueChat(true), command("/uniquechat"))
        assertEquals(ChatCommand.UniqueChat(false), command("/r9kbetaoff"))
    }

    @Test fun colorsAreNormalizedToWhatHelixTakes() {
        assertEquals(ChatCommand.Color("blue_violet"), command("/color BlueViolet"))
        assertEquals(ChatCommand.Color("hot_pink"), command("/color hot pink"))
        assertEquals(ChatCommand.Color("#9146FF"), command("/color #9146ff"))
        assertEquals(ChatCommand.Color("#9146FF"), command("/color 9146FF"))
        assertTrue(invalid("/color mauve").contains("coral"))
        assertTrue(invalid("/color").startsWith("Usage"))
    }

    @Test fun announcementsWithAndWithoutColor() {
        assertEquals(ChatCommand.Announce("stream ends soon", null), command("/announce stream ends soon"))
        assertEquals(ChatCommand.Announce("hi", "purple"), command("/announcepurple hi"))
        assertTrue(invalid("/announce").startsWith("Usage"))
    }

    @Test fun userCardHelpAndUnknown() {
        assertEquals(ChatCommand.UserCard("bob"), command("/user @bob"))
        assertEquals(ChatCommand.UserCard("bob"), command("/usercard bob"))
        assertEquals(ChatCommand.Help, command("/help"))
        val unknown = invalid("/raid somebody")
        assertTrue(unknown.contains("/raid") && unknown.contains("/help"))
    }

    @Test fun durations() {
        assertEquals(45L, parseDurationSeconds("45", bareUnitSeconds = 1))
        assertEquals(2_700L, parseDurationSeconds("45", bareUnitSeconds = 60))
        assertEquals(90L, parseDurationSeconds("1m30s", bareUnitSeconds = 1))
        assertEquals(86_400L, parseDurationSeconds("1d", bareUnitSeconds = 1))
        assertNull(parseDurationSeconds("1x", bareUnitSeconds = 1))
        assertNull(parseDurationSeconds("m", bareUnitSeconds = 1))
        assertNull(parseDurationSeconds("-5", bareUnitSeconds = 1))
        assertNull(parseDurationSeconds("10m!", bareUnitSeconds = 1))
    }

    @Test fun describedDurationsReadNaturally() {
        assertEquals("10 minutes", describeSeconds(600))
        assertEquals("1 hour", describeSeconds(3_600))
        assertEquals("90 seconds", describeSeconds(90))
        assertEquals("2 weeks", describeSeconds(1_209_600))
    }

    @Test fun meIsSentAsACtcpActionThatSurvivesTheLengthClamp() {
        assertEquals("\u0001ACTION waves\u0001", actionChatBody("waves"))
        val long = actionChatBody("x".repeat(600))
        assertEquals(MAX_CHAT_MESSAGE_LENGTH, long.length)
        assertTrue(long.endsWith("\u0001"))
        assertEquals(long, outgoingChatBody(long), "the wire clamp must leave the closing delimiter alone")
    }
}
