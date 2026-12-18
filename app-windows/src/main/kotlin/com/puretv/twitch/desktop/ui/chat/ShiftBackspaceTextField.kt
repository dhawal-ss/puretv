package com.puretv.twitch.desktop.ui.chat

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue

/**
 * A single-line [BasicTextField] over a plain String that also takes Shift+Backspace
 * (see [onShiftBackspace]), for the desktop fields that are not the chat box: emote
 * search, the search page, the multi-stream channel box, the VOD picker. A String field
 * does not expose the caret, so this keeps its own [TextFieldValue] and follows [value]
 * when it is changed from outside (cleared after a submit, say).
 */
@Composable
fun ShiftBackspaceTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = TextStyle.Default,
    cursorBrush: Brush,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    interactionSource: MutableInteractionSource? = null,
) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    // Changed from outside: take it, caret at the end.
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    val change = { next: TextFieldValue ->
        field = next
        if (next.text != value) onValueChange(next.text)
    }
    BasicTextField(
        value = field,
        onValueChange = change,
        singleLine = true,
        textStyle = textStyle,
        cursorBrush = cursorBrush,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        interactionSource = interactionSource,
        modifier = modifier.onPreviewKeyEvent { onShiftBackspace(it, field, change) },
    )
}
