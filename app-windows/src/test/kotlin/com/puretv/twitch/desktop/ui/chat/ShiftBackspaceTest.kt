package com.puretv.twitch.desktop.ui.chat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShiftBackspaceTest {

    private fun field(text: String, caret: Int = text.length) = TextFieldValue(text, TextRange(caret))

    @Test
    fun deletesTheCharacterBeforeTheCaretAtTheEnd() {
        val out = backspaced(field("HeLLo"))!!
        assertEquals("HeLL", out.text)
        assertEquals(TextRange(4), out.selection)
    }

    @Test
    fun deletesInTheMiddleAndKeepsTheCaretThere() {
        val out = backspaced(field("Hello", caret = 3))!!
        assertEquals("Helo", out.text)
        assertEquals(TextRange(2), out.selection)
    }

    @Test
    fun deletesTheSelectionInsteadOfOneCharacter() {
        val out = backspaced(TextFieldValue("Hello world", TextRange(6, 11)))!!
        assertEquals("Hello ", out.text)
        assertEquals(TextRange(6), out.selection)
    }

    @Test
    fun aBackwardsSelectionDeletesTheSameRange() {
        val out = backspaced(TextFieldValue("Hello world", TextRange(11, 6)))!!
        assertEquals("Hello ", out.text)
    }

    @Test
    fun doesNothingAtTheStartOrOnAnEmptyField() {
        assertNull(backspaced(field("Hello", caret = 0)))
        assertNull(backspaced(field("")))
    }

    @Test
    fun removesAWholeEmojiNotHalfOfIt() {
        val text = "hi 😀"
        val out = backspaced(field(text))!!
        assertEquals("hi ", out.text)
    }

    @Test
    fun removesALetterWithItsCombiningAccent() {
        val text = "café"
        assertEquals("caf", backspaced(field(text))!!.text)
    }

    @Test
    fun byWordRemovesTheWordBeforeTheCaretAndTheSpacesAfterIt() {
        assertEquals("one two ", backspaced(field("one two three"), byWord = true)!!.text)
        assertEquals("one two ", backspaced(field("one two three  "), byWord = true)!!.text)
        assertEquals("", backspaced(field("single"), byWord = true)!!.text)
    }

    @Test
    fun byWordInTheMiddleKeepsWhatFollowsTheCaret() {
        val out = backspaced(field("one two three", caret = 7), byWord = true)!!
        assertEquals("one  three", out.text)
        assertEquals(TextRange(4), out.selection)
    }

    @Test
    fun leavesAnInputMethodsCompositionToTheInputMethod() {
        val composing = TextFieldValue("ni", TextRange(2), composition = TextRange(0, 2))
        assertNull(backspaced(composing))
    }
}
