package com.puretv.twitch.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.core.emotes.EmotePreview
import com.puretv.twitch.core.emotes.brandName
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr

/**
 * A tapped chat emote, larger: its name, where it comes from, and what can be done
 * with it. 7TV, BTTV and FFZ emotes link to their page (where it can be added to the
 * viewer's own channel); Twitch's own have none to link, since Twitch publishes no
 * page or owner lookup for an emote id.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun EmotePreviewSheet(
    preview: EmotePreview,
    canSend: Boolean,
    onUseInChat: () -> Unit,
    onCopyName: () -> Unit,
    onOpenPage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = PureTvTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surfaceContainer,
        contentColor = c.onSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(128.dp).clip(PureTvTheme.shapes.mdShape).background(c.surfaceHigh), contentAlignment = Alignment.Center) {
                AsyncImage(
                    model = emoteModel(preview.imageUrl),
                    contentDescription = preview.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(112.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                preview.name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                preview.source?.let { tr(Str.EmoteSheetFrom, "provider" to it.brandName()) } ?: tr(Str.EmoteSheetOther),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                preview.pageUrl?.let { url ->
                    ExpressiveButton(text = tr(Str.EmoteOpenPage), onClick = { onOpenPage(url) }, size = ExpressiveButtonSize.Small)
                }
                if (canSend) {
                    ExpressiveButton(
                        text = tr(Str.EmoteUseInChat),
                        onClick = onUseInChat,
                        style = ExpressiveButtonStyle.Tonal,
                        size = ExpressiveButtonSize.Small,
                    )
                }
                ExpressiveButton(
                    text = tr(Str.EmoteCopyName),
                    onClick = onCopyName,
                    style = ExpressiveButtonStyle.Tonal,
                    size = ExpressiveButtonSize.Small,
                )
            }
        }
    }
}
