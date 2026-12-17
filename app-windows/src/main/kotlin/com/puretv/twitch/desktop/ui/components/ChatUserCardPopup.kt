package com.puretv.twitch.desktop.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.puretv.twitch.core.chat.ChatUserCard
import com.puretv.twitch.core.chat.messagesFrom
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.desktop.ui.dateWithAgeLabel
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import com.puretv.twitch.desktop.ui.theme.popIn
import java.awt.Color as AwtColor
import kotlinx.coroutines.delay

/**
 * The chat user card: avatar, name in their chat colour, login, account age, when
 * they followed this channel, their lines in this session, and Mention / Reply / Copy.
 *
 * Call it inside the chat message area: it is drawn over that area only, lined up with
 * the row it was opened from ([anchor]) or, for `/user`, at the bottom by the composer.
 * It never reaches past the chat column, because the video beside chat can be a native
 * surface that would cover it. Escape, a click outside and the close button dismiss it.
 */
@Composable
fun ChatUserCardPopup(
    card: ChatUserCard,
    /** The row it was opened from, when that is the card's own row; null places it by the composer. */
    anchor: ChatRowAnchor?,
    /** The chat rows on screen; this person's are listed. */
    messages: List<ChatMessage>,
    /** Signed in and able to send: Mention and Reply are offered. */
    canChat: Boolean,
    onMention: () -> Unit,
    onReply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    // Fills the chat area so the popup is placed against its bounds.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val margin = 8.dp
        val width = (maxWidth - margin * 2).coerceAtMost(CARD_MAX_WIDTH)
        val maxCardHeight = (maxHeight - margin * 2).coerceAtLeast(160.dp)
        val anchorRows = anchor?.takeIf { it.message.id == card.origin?.id }
        val provider = remember(anchorRows, density) {
            UserCardPosition(anchorRows?.let { it.top..it.bottom }, with(density) { margin.roundToPx() })
        }
        Popup(
            popupPositionProvider = provider,
            onDismissRequest = onDismiss,
            properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true),
            onPreviewKeyEvent = { event ->
                if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) {
                    onDismiss()
                    true
                } else {
                    false
                }
            },
            onKeyEvent = { false },
        ) {
            UserCardBody(
                card = card,
                messages = messages,
                canChat = canChat,
                onMention = onMention,
                onReply = onReply,
                onDismiss = onDismiss,
                modifier = Modifier.width(width).heightIn(max = maxCardHeight),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserCardBody(
    card: ChatUserCard,
    messages: List<ChatMessage>,
    canChat: Boolean,
    onMention: () -> Unit,
    onReply: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val clipboard = LocalClipboardManager.current
    val theirs = remember(messages, card.login) { messagesFrom(card.login, messages) }
    val nameColor = remember(card.color) {
        runCatching { Color(AwtColor.decode(card.color).rgb or (0xFF shl 24)) }.getOrDefault(c.primary)
    }
    // "Copied" for a moment on the button itself; the card stays open.
    var copied by remember(card.login) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }

    Column(
        modifier = modifier
            // Opens with a short fade and settle instead of appearing in one frame. It is drawn
            // over the chat column only (never the video), so a layer transform is safe here.
            .popIn(TransformOrigin.Center)
            .clip(shapes.cardShape)
            .background(c.surfaceHighest)
            .border(1.dp, c.outlineVariant, shapes.cardShape)
            .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(c.surfaceHigh)) {
                card.profile?.profileImageUrl?.takeIf { it.isNotBlank() }?.let { url ->
                    // Fades in over the circle's own surfaceHigh fill once the profile lands.
                    SoftImage(
                        url = url,
                        contentDescription = null,
                        placeholder = Color.Transparent,
                        modifier = Modifier.size(56.dp),
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    card.shownName,
                    color = nameColor,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(card.login, style = PureTvType.data, color = c.onSurfaceVariant, maxLines = 1)
            }
            ExpressiveIconButton(
                icon = ExpressiveIcons.Close,
                contentDescription = tr(Str.Close),
                onClick = onDismiss,
                boxSize = 36.dp,
                iconSize = 18.dp,
            )
        }
        Spacer(Modifier.height(14.dp))

        Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val created = card.profile?.createdAt?.let { dateWithAgeLabel(it) }
            when {
                created != null -> FactRow(tr(Str.CardAccountCreated), created)
                card.profileLoading -> FactRow(tr(Str.CardAccountCreated), tr(Str.LoadingShort))
                // No profile (lookup failed, or a renamed or banned account): leave the line out.
            }
            when (card.followKnown) {
                null -> FactRow(tr(Str.CardFollowing), tr(Str.LoadingShort))
                true -> FactRow(
                    tr(Str.CardFollowing),
                    card.followedAt?.let { tr(Str.CardSince, "date" to (dateWithAgeLabel(it) ?: it)) } ?: tr(Str.CardNotFollowing),
                )
                false -> {} // ivr.fi could not say; hide rather than guess
            }
        }
        Spacer(Modifier.height(14.dp))

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canChat) {
                ExpressiveButton(
                    text = tr(Str.Mention),
                    onClick = onMention,
                    style = ExpressiveButtonStyle.Tonal,
                    size = ExpressiveButtonSize.Small,
                )
                if (card.canReply) {
                    ExpressiveButton(
                        text = tr(Str.Reply),
                        onClick = onReply,
                        style = ExpressiveButtonStyle.Tonal,
                        size = ExpressiveButtonSize.Small,
                    )
                }
            }
            ExpressiveButton(
                text = tr(if (copied) Str.Copied else Str.CopyName),
                onClick = {
                    clipboard.setText(AnnotatedString(card.login))
                    copied = true
                },
                icon = if (copied) ExpressiveIcons.Check else Icons.Filled.ContentCopy,
                style = ExpressiveButtonStyle.Outlined,
                size = ExpressiveButtonSize.Small,
            )
        }
        Spacer(Modifier.height(16.dp))

        Text(
            tr(if (theirs.isEmpty()) Str.CardNoMessages else Str.CardTheirMessages),
            style = MaterialTheme.typography.titleSmall,
            color = if (theirs.isEmpty()) c.onSurfaceVariant else c.onSurface,
        )
        if (theirs.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            // Newest at the bottom, like chat, and opened there.
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = theirs.lastIndex)
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f, fill = false),
                contentPadding = PaddingValues(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(theirs, key = { "m:" + it.id }) { message ->
                    ChatMessageRow(
                        message = message,
                        modifier = Modifier.background(c.surfaceHigh, shapes.mdShape),
                        showTimestamps = true,
                        showAuthor = false,
                    )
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
        // "Loading…" gives way to the answer with a cross-fade rather than a swap.
        AnimatedContent(
            targetState = value,
            transitionSpec = { PureTvMotion.contentSwap() },
            contentAlignment = Alignment.TopEnd,
            label = "factValue",
        ) { shown ->
            Text(shown, style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
        }
    }
}

/**
 * Places the card inside the chat area it is called from ([anchorBounds]): centred
 * across it, and below the row it came from ([rows], window pixels), or above that
 * row when there is no room below. Without a row it sits at the bottom, by the composer.
 */
internal class UserCardPosition(private val rows: IntRange?, private val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = userCardOffset(anchorBounds, popupContentSize, rows, margin)
}

/** See [UserCardPosition]. Kept apart so the placement can be tested without a window. */
internal fun userCardOffset(area: IntRect, card: IntSize, rows: IntRange?, margin: Int): IntOffset {
    val x = area.left + (area.width - card.width) / 2
    val top = area.top + margin
    val bottom = area.bottom - margin
    val lowest = maxOf(top, bottom - card.height)
    val y = when {
        rows == null -> lowest
        rows.last + card.height <= bottom -> rows.last
        rows.first - card.height >= top -> rows.first - card.height
        else -> lowest
    }
    return IntOffset(x, y.coerceIn(top, lowest))
}

private val CARD_MAX_WIDTH = 380.dp
