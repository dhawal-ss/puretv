package com.puretv.twitch.android.ui.components

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import java.text.BreakIterator

/**
 * Backspace while Shift is held, which people do all the time while typing capitals
 * and which Compose Desktop's own text-field key mapping does not treat as a delete.
 * Used by the chat composer's key handler; see [onShiftBackspace]. A hardware keyboard on a phone or tablet
 * sends the same key, and the same mapping ignores it. (Same code as the desktop app's ShiftBackspace.kt, which has the tests.)
 *
 * Returns the value with the selection deleted, or else one character (a whole
 * emoji or accented letter, not half a surrogate pair) before the caret, or one
 * word with [byWord]. Null when there is nothing to do, or when an input method
 * is composing text: its own editing owns the backspace then.
 */
fun backspaced(value: TextFieldValue, byWord: Boolean = false): TextFieldValue? {
    if (value.composition != null) return null
    val selection = value.selection
    if (!selection.collapsed) {
        val start = selection.min
        val text = value.text.removeRange(start, selection.max)
        return value.copy(text = text, selection = TextRange(start))
    }
    val caret = selection.start.coerceIn(0, value.text.length)
    if (caret == 0) return null
    val from = if (byWord) wordStart(value.text, caret) else characterStart(value.text, caret)
    return value.copy(text = value.text.removeRange(from, caret), selection = TextRange(from))
}

private fun characterStart(text: String, caret: Int): Int {
    val breaks = BreakIterator.getCharacterInstance()
    breaks.setText(text)
    val previous = breaks.preceding(caret)
    return if (previous == BreakIterator.DONE) caret - 1 else previous
}

private fun wordStart(text: String, caret: Int): Int {
    var i = caret
    while (i > 0 && text[i - 1].isWhitespace()) i--
    while (i > 0 && !text[i - 1].isWhitespace()) i--
    return i
}

/**
 * For a text field's `onPreviewKeyEvent`: handles Shift+Backspace (Shift+Ctrl+Backspace
 * deletes a word) on [value], reporting the result through [onChange]. True when it
 * did, so the key is consumed and the field does not also act on it.
 */
fun onShiftBackspace(event: KeyEvent, value: TextFieldValue, onChange: (TextFieldValue) -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown || event.key != Key.Backspace || !event.isShiftPressed) return false
    val next = backspaced(value, byWord = event.isCtrlPressed) ?: return false
    onChange(next)
    return true
}
