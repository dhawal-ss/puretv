package com.puretv.twitch.core.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatColorsTest {
    @Test fun theChoicesAreExactlyTheNamesTheCommandAccepts() {
        assertEquals(NAMED_CHAT_COLORS, CHAT_COLOR_CHOICES.map { it.name })
    }

    @Test fun everyChoiceIsATypedCommandThatParsesBackToItself() {
        for (choice in CHAT_COLOR_CHOICES) {
            val parsed = parseChatInput(choice.command)
            assertTrue(parsed is ParsedChatInput.Command, choice.command)
            assertEquals(ChatCommand.Color(choice.name), (parsed as ParsedChatInput.Command).command)
        }
    }

    @Test fun everyChoiceHasASixDigitHex() {
        assertTrue(CHAT_COLOR_CHOICES.all { Regex("#[0-9A-F]{6}").matches(it.hex) })
    }

    @Test fun aHexFromChatFindsItsName() {
        assertEquals("hot_pink", chatColorFor("#ff69b4")?.name)
        assertEquals("hot_pink", chatColorFor("FF69B4")?.name)
    }

    @Test fun aCustomOrMissingColourMatchesNothing() {
        assertNull(chatColorFor("#123456"))
        assertNull(chatColorFor(""))
        assertNull(chatColorFor(null))
    }

    @Test fun labelsReadAsWords() {
        assertEquals("Blue violet", CHAT_COLOR_CHOICES[1].label)
    }
}
