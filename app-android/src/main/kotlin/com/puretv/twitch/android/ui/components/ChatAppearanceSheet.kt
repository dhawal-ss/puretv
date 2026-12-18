package com.puretv.twitch.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.core.chat.CHAT_COLOR_CHOICES
import com.puretv.twitch.core.chat.chatColorFor
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr

/**
 * Pick the colour your name has in chat. Each swatch sends `/color <name>`, which
 * the command layer turns into the Helix call (and tells the viewer about a missing
 * sign-in scope or a refusal as a line in chat, so the sheet closes on a pick).
 *
 * Which badges you show is not here on purpose: Twitch has no API for it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ChatAppearanceSheet(
    currentHex: String?,
    onPick: (command: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = PureTvTheme.colors
    val current = chatColorFor(currentHex)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surfaceContainer,
        contentColor = c.onSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(tr(Str.ChatAppearance), style = MaterialTheme.typography.titleLarge)
            Text(tr(Str.ChatAppearanceColour), style = MaterialTheme.typography.titleSmall, color = c.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CHAT_COLOR_CHOICES.forEach { choice ->
                    val picked = choice == current
                    val swatch = remember(choice) { Color(android.graphics.Color.parseColor(choice.hex)) }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .then(if (picked) Modifier.border(BorderStroke(3.dp, c.onSurface), CircleShape) else Modifier)
                            .clickable { onPick(choice.command) }
                            .semantics {
                                role = Role.RadioButton
                                selected = picked
                                contentDescription = choice.label
                            },
                        contentAlignment = Alignment.Center,
                    ) {}
                }
            }
            Text(tr(Str.ChatAppearanceColourHint), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            Text(tr(Str.ChatAppearanceBadges), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        }
    }
}
