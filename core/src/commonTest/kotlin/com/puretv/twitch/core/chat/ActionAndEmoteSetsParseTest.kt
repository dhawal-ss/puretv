package com.puretv.twitch.core.chat

import com.puretv.twitch.core.model.ChatEvent
import com.puretv.twitch.core.model.MessagePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ActionAndEmoteSetsParseTest {
    @Test fun meLinesAreUnwrappedAndTheirEmoteRangesLineUp() {
        // Twitch counts emote ranges inside the ACTION text: "Kappa" is 6-10 of "waves Kappa".
        val line = "@display-name=Bob;emotes=25:6-10;id=m1;user-id=77 :bob!bob@bob.tmi.twitch.tv " +
            "PRIVMSG #chan :\u0001ACTION waves Kappa\u0001"
        val event = TwitchIrcParser.parse(line, "chan")
        assertIs<ChatEvent.Message>(event)
        assertEquals("waves Kappa", event.message.message)
        assertEquals(
            listOf(MessagePart.Text("waves "), MessagePart.TwitchEmote(id = "25", name = "Kappa")),
            event.message.parsedParts,
        )
    }

    @Test fun ordinaryLinesAreUntouched() {
        val line = "@display-name=Bob;id=m2 :bob!bob@bob.tmi.twitch.tv PRIVMSG #chan :ACTION is just a word"
        val event = TwitchIrcParser.parse(line, "chan")
        assertIs<ChatEvent.Message>(event)
        assertEquals("ACTION is just a word", event.message.message)
    }

    @Test fun incomingTwitchEmotesNeedNoLocalCopy() {
        // An emote PureTV has never loaded still renders: the tag carries its id.
        val line = "@display-name=Bob;emotes=emotesv2_abc:0-6;id=m3 :bob!bob@bob.tmi.twitch.tv PRIVMSG #chan :someSub hi"
        val event = TwitchIrcParser.parse(line, "chan")
        assertIs<ChatEvent.Message>(event)
        assertEquals(MessagePart.TwitchEmote(id = "emotesv2_abc", name = "someSub"), event.message.parsedParts.first())
    }

    @Test fun selfStateCarriesTheEmoteSets() {
        val global = TwitchIrcParser.parse(
            "@badges=;color=;display-name=Me;emote-sets=0,33,300374282;user-id=42 :tmi.twitch.tv GLOBALUSERSTATE",
            "chan",
        )
        assertIs<ChatEvent.SelfState>(global)
        assertEquals(listOf("0", "33", "300374282"), global.emoteSets)

        val room = TwitchIrcParser.parse("@badges=;color=;display-name=Me;emote-sets=0,9 :tmi.twitch.tv USERSTATE #chan", "chan")
        assertIs<ChatEvent.SelfState>(room)
        assertEquals(listOf("0", "9"), room.emoteSets)

        val none = TwitchIrcParser.parse("@badges=;color=;display-name=Me :tmi.twitch.tv USERSTATE #chan", "chan")
        assertIs<ChatEvent.SelfState>(none)
        assertEquals(emptyList(), none.emoteSets)
    }
}
