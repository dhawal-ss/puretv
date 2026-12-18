package com.puretv.twitch.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.puretv.twitch.android.ui.theme.PureTvTheme
import com.puretv.twitch.android.ui.theme.PureTvType
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.i18n.trn
import com.puretv.twitch.core.model.ChannelInfo
import com.puretv.twitch.core.model.StreamInfo

/**
 * The stream's own details in one place: its full title (which the watch screen
 * otherwise never shows), the category, how long it has been live, viewers and
 * tags, with a way to the channel's page, where its videos and clips are.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun StreamCardSheet(
    channel: ChannelInfo?,
    stream: StreamInfo?,
    onOpenChannel: () -> Unit,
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                channel?.profileImageUrl?.takeIf { it.isNotBlank() }?.let { url ->
                    AsyncImage(
                        model = url,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(c.surfaceHigh),
                    )
                }
                Text(
                    channel?.displayName ?: stream?.userName.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                    color = c.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val title = stream?.title?.trim().orEmpty()
            Text(
                title.ifEmpty { tr(Str.StreamCardNoTitle) },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (title.isEmpty()) c.onSurfaceVariant else c.onSurface,
            )
            if (stream != null) {
                val uptime = rememberLiveUptime(stream.startedAt)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stream.gameName.takeIf { it.isNotBlank() } ?: tr(Str.NoCategory),
                        style = MaterialTheme.typography.bodyLarge,
                        color = c.onSurface,
                    )
                    val facts = buildList {
                        add(trn(Str.ViewerCount, stream.viewerCount.toLong(), "count" to formatViewerCount(stream.viewerCount.toLong())))
                        uptime?.let { add(tr(Str.LiveForDesc, "time" to it)) }
                    }
                    Text(facts.joinToString("  ·  "), style = PureTvType.data, color = c.onSurfaceVariant)
                }
                if (stream.tags.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        stream.tags.forEach { tag ->
                            Text(
                                tag,
                                style = MaterialTheme.typography.labelMedium,
                                color = c.onSurfaceVariant,
                                modifier = Modifier.clip(CircleShape).background(c.surfaceHigh).padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            ExpressiveButton(
                text = tr(Str.StreamCardOpenChannel),
                onClick = onOpenChannel,
                style = ExpressiveButtonStyle.Tonal,
                size = ExpressiveButtonSize.Small,
            )
        }
    }
}
