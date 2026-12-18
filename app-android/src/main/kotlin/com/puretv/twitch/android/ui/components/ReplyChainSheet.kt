package com.puretv.twitch.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.core.chat.ReplyLink
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr

/**
 * The conversation a reply belongs to, oldest message first, with the one that was pressed
 * highlighted (see [com.puretv.twitch.core.chat.replyChain]). Messages that are no longer in
 * chat are shown from the words the reply quoted and marked as gone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReplyChainSheet(
    chain: List<ReplyLink>,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = PureTvTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        containerColor = c.surfaceContainer,
        contentColor = c.onSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(tr(Str.ReplyChainTitle), style = MaterialTheme.typography.titleLarge)
            chain.forEach { link ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(PureTvTheme.shapes.mdShape)
                        .background(if (link.isSelected) c.primaryContainer else c.surfaceHigh)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        link.displayName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (link.isSelected) c.onPrimaryContainer else c.primary,
                    )
                    Text(link.body, style = MaterialTheme.typography.bodyMedium, color = if (link.isSelected) c.onPrimaryContainer else c.onSurface)
                    if (!link.inChat) {
                        Text(tr(Str.ReplyChainGone), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            ExpressiveButton(text = tr(Str.CopyMessage), onClick = onCopy, style = ExpressiveButtonStyle.Tonal, size = ExpressiveButtonSize.Small)
        }
    }
}
