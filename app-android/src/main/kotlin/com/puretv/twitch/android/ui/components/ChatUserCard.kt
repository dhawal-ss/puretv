package com.puretv.twitch.android.ui.components

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import com.puretv.twitch.core.model.ChannelInfo
import com.puretv.twitch.core.model.ChatMessage
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Who a chatter is, for the sheet a tap on their name opens. The name and colour
 * come from the tapped row, so the sheet has something to show at once; the
 * profile and follow date fill in as they load.
 */
data class ChatUserCard(
    val login: String,
    val displayName: String,
    val color: String,
    /** The row whose name was tapped, offered for Reply when it can take one. */
    val origin: ChatMessage? = null,
    /** Helix (or anonymous GQL) profile: avatar and account creation date. Null until loaded or if it failed. */
    val profile: ChannelInfo? = null,
    val profileLoading: Boolean = true,
    /** Null while loading or when it could not be found out; see [followedAt]. */
    val followKnown: Boolean? = null,
    /** ISO-8601, or null when [followKnown] is true and they do not follow. */
    val followedAt: String? = null,
)

/**
 * The user card: avatar, name in their chat colour, login, account age, when they
 * followed this channel, their lines in this session, and Mention / Reply / Copy.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatUserCardSheet(
    card: ChatUserCard,
    /** The chat rows on screen; this person's are listed. */
    messages: List<ChatMessage>,
    emotes: Map<String, String>,
    canSend: Boolean,
    canReplyToOrigin: Boolean,
    onMention: () -> Unit,
    onReply: () -> Unit,
    onCopyName: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = PureTvTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val theirs = remember(messages, card.login) {
        messages.filter { !it.isSystem && it.username.equals(card.login, ignoreCase = true) }.takeLast(MAX_RECENT)
    }
    val nameColor = remember(card.color) { parseChatColor(card.color, c.primary) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.surfaceContainer,
        contentColor = c.onSurface,
    ) {
        LazyColumn(
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "header") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(c.surfaceHigh)) {
                        card.profile?.profileImageUrl?.takeIf { it.isNotBlank() }?.let { url ->
                            AsyncImage(
                                model = url,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(64.dp),
                            )
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            card.profile?.displayName?.ifBlank { null } ?: card.displayName,
                            color = nameColor,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(card.login, style = PureTvType.data, color = c.onSurfaceVariant, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            item(key = "facts") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val created = card.profile?.createdAt?.let(::formatDateWithAge)
                    when {
                        created != null -> FactRow("Account created", created)
                        card.profileLoading -> FactRow("Account created", "Loading…")
                        // No profile (lookup failed, or a renamed/banned account): leave the line out.
                    }
                    when (card.followKnown) {
                        null -> FactRow("Following", "Loading…")
                        true -> FactRow(
                            "Following",
                            card.followedAt?.let { "since " + (formatDateWithAge(it) ?: it) } ?: "Not following",
                        )
                        false -> {} // ivr.fi could not say; hide rather than guess
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            item(key = "actions") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canSend) {
                        ExpressiveButton(
                            text = "Mention",
                            onClick = onMention,
                            style = ExpressiveButtonStyle.Tonal,
                            size = ExpressiveButtonSize.Small,
                        )
                        if (canReplyToOrigin) {
                            ExpressiveButton(
                                text = "Reply",
                                onClick = onReply,
                                style = ExpressiveButtonStyle.Tonal,
                                size = ExpressiveButtonSize.Small,
                            )
                        }
                    }
                    ExpressiveButton(
                        text = "Copy name",
                        onClick = onCopyName,
                        icon = ExpressiveIcons.Copy,
                        style = ExpressiveButtonStyle.Outlined,
                        size = ExpressiveButtonSize.Small,
                    )
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    if (theirs.isEmpty()) "No messages from them since you opened chat" else "Their messages",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (theirs.isEmpty()) c.onSurfaceVariant else c.onSurface,
                )
                Spacer(Modifier.height(4.dp))
            }

            items(theirs, key = { "m:" + it.id }) { message ->
                val time = remember(message.timestamp) { formatClock(message.timestamp) }
                val (body, inline) = remember(message, emotes) { buildChatBody(message, emotes) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(PureTvTheme.shapes.smShape)
                        .background(c.surfaceHigh)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(time, style = PureTvType.dataSmall, color = c.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
                    if (message.deleted) {
                        Text("<message deleted>", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    } else {
                        Text(body, inlineContent = inline, style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun FactRow(label: String, value: String) {
    val c = PureTvTheme.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
    }
}

/** "12 Mar 2019 · 7 years" from an ISO-8601 instant, or null if it does not parse. */
private fun formatDateWithAge(iso: String): String? {
    val zone = ZoneId.systemDefault()
    val date = runCatching { Instant.parse(iso).atZone(zone).toLocalDate() }.getOrNull() ?: return null
    val formatted = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    val age = Period.between(date, LocalDate.now(zone))
    val ageText = when {
        age.years >= 1 -> if (age.years == 1) "1 year" else "${age.years} years"
        age.months >= 1 -> if (age.months == 1) "1 month" else "${age.months} months"
        age.days >= 1 -> if (age.days == 1) "1 day" else "${age.days} days"
        else -> "today"
    }
    return "$formatted · $ageText"
}

private const val MAX_RECENT = 30
