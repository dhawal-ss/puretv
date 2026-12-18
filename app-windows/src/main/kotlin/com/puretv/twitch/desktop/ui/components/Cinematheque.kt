package com.puretv.twitch.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.puretv.twitch.core.adblock.AdBlockStatus
import com.puretv.twitch.core.adblock.AdPodTiming
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import com.puretv.twitch.core.chat.BadgeIndex
import com.puretv.twitch.core.chat.canReplyTo
import com.puretv.twitch.core.chat.mentionNameFor
import com.puretv.twitch.core.emotes.SevenTvPaint
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.ChatMessage
import com.puretv.twitch.core.model.EmoteLayer
import com.puretv.twitch.core.model.MessagePart
import com.puretv.twitch.desktop.ui.chat.LocalChatAppearance
import com.puretv.twitch.desktop.ui.chat.rememberNamePaintBrush
import com.puretv.twitch.desktop.ui.emotes.AnimatedEmote
import com.puretv.twitch.desktop.ui.emotes.LocalEmoteAnimation
import com.puretv.twitch.desktop.ui.theme.AmbientClock
import com.puretv.twitch.desktop.ui.theme.LocalQuietMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import com.puretv.twitch.desktop.ui.theme.ambientTime
import com.puretv.twitch.desktop.ui.theme.livePulseAlpha
import java.awt.Color as AwtColor

/**
 * Shared components: the vocabulary every screen speaks.
 * kickers, duotone cover art, poster lift, the segmented control, the ad-block
 * indicator, the cinematic hero, empty states, and rich chat rows.
 *
 * Rules of the house: type + grid + restraint. One accent moment per region.
 * Depth from the surface ladder + hairlines, never gratuitous shadow or glow.
 */

// ── Kicker / eyebrow ─────────────────────────────────────────────────────────────

/** Mono uppercase section label. [rule] draws a trailing hairline (fills width). */
@Composable
fun Kicker(
    text: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    rule: Boolean = false,
) {
    val c = PureTvTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = if (rule) modifier.fillMaxWidth() else modifier,
    ) {
        Text(
            text.uppercase(),
            style = PureTvType.kicker,
            color = if (accent) c.primary else c.onSurfaceVariant,
        )
        if (rule) {
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f).height(1.dp).background(c.outlineVariant))
        }
    }
}

// ── Live dot (pulsing) ───────────────────────────────────────────────────────────

/**
 * The dot of a LIVE badge. With [pulse] it breathes, on the window's one [AmbientClock]
 * and in the layer, so it costs a layer update a tick and never a recomposition. Only the
 * Home hero and the channel header pulse: a grid of breathing badges kept the whole window
 * redrawing, and Twitch's own card badges are still. It also stands still on a screen that
 * is playing video ([LocalQuietMotion]) and when animation effects are off.
 */
@Composable
fun LiveDot(modifier: Modifier = Modifier, size: Dp = 6.dp, color: Color? = null, pulse: Boolean = false) {
    val c = PureTvTheme.colors
    val time = if (pulse) ambientTime(smooth = false) else null
    Box(
        modifier
            .size(size)
            .then(if (time != null) Modifier.graphicsLayer { alpha = livePulseAlpha(time.value) } else Modifier)
            .clip(CircleShape)
            .background(color ?: c.live),
    )
}

// ── Duotone cover art ────────────────────────────────────────────────────────────

/**
 * Deterministic duotone fill. Turns a missing or loading thumbnail into something that
 * looks *art-directed* rather than an empty gray box (the audit's #1 complaint). The
 * hue is seeded from a stable string so a given channel always gets the same tint.
 */
@Composable
fun DuotoneFill(seed: String, modifier: Modifier = Modifier) {
    val hue = remember(seed) { (((seed.hashCode() % 360) + 360) % 360).toFloat() }
    val glow = Color.hsv((hue + 28f) % 360f, 0.55f, 0.34f)
    val base = Color.hsv(hue, 0.45f, 0.15f)
    val deep = Color.hsv((hue + 340f) % 360f, 0.50f, 0.06f)
    Box(
        modifier.background(
            Brush.linearGradient(
                0f to glow.copy(alpha = 0.85f),
                0.55f to base,
                1f to deep,
            ),
        ),
    )
}

/**
 * Cover image with duotone fallback behind it; fills its parent. The picture fades in
 * over the duotone (see [SoftImage]) rather than popping onto it.
 */
@Composable
fun CoverImage(
    imageUrl: String?,
    seed: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        DuotoneFill(seed, Modifier.matchParentSizeSafe())
        if (!imageUrl.isNullOrBlank()) {
            SoftImage(
                url = imageUrl,
                contentDescription = contentDescription,
                placeholder = Color.Transparent,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

// matchParentSize is only on BoxScope; tiny shim so callers read cleanly.
private fun Modifier.matchParentSizeSafe(): Modifier = this.fillMaxSize()

// ── Bottom scrim (image legibility) ──────────────────────────────────────────────

@Composable
fun BoxScrim(modifier: Modifier = Modifier) {
    Box(
        modifier.background(
            Brush.verticalGradient(
                0f to Color.Transparent,
                0.55f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.82f),
            ),
        ),
    )
}

// ── Overlay chips (LIVE / viewer count on a cover) ───────────────────────────────

/** The LIVE badge as it appears over cover art. Same badge as [LivePill]. */
@Composable
fun LiveChip(modifier: Modifier = Modifier) = LivePill(modifier = modifier, height = 24.dp)

/**
 * Viewer count over cover art. No chip behind it: the card scrim already darkens
 * that corner, and a second container there reads as clutter at card scale.
 */
@Composable
fun ViewerChip(text: String, modifier: Modifier = Modifier) {
    Text(text, style = PureTvType.dataSmall, color = Color.White, modifier = modifier)
}

// ── Segmented control ────────────────────────────────────────────────────────────

/**
 * Kept for call sites that predate [SegmentedToggle]. Same control, one voice:
 * a pill track holding pill segments, the selected one filled with the secondary
 * container.
 */
@Composable
fun <T> SegmentedControl(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) = SegmentedToggle(
    options = options,
    selected = selected,
    label = label,
    onSelect = onSelect,
    modifier = modifier,
    height = 40.dp,
)

// ── Ad-block pill ────────────────────────────────────────────────────────────────

/**
 * Playback ad-block state. Tertiary, never primary: it is a standing fact about
 * the app rather than an action, so it must not compete with the play control
 * sitting next to it. Inactive states drop to a plain outline so "on" is the only
 * state that carries colour.
 */
@Composable
fun AdBlockPill(status: AdBlockStatus, modifier: Modifier = Modifier, breakEndsAtMs: Long? = null) {
    val c = PureTvTheme.colors
    // A held break counts down, once a second, to when the playlist says it ends.
    val now by produceState(System.currentTimeMillis(), status, breakEndsAtMs) {
        while (status == AdBlockStatus.AD_BREAK_HELD && breakEndsAtMs != null && value < breakEndsAtMs) {
            delay(1_000)
            value = System.currentTimeMillis()
        }
    }
    val label = when (status) {
        AdBlockStatus.AD_BLOCKED -> tr(Str.AdsBlocked)
        AdBlockStatus.AD_FILTERED -> tr(Str.AdSkipping)
        AdBlockStatus.AD_BREAK_HELD -> AdPodTiming.heldLabel(breakEndsAtMs, now)
        AdBlockStatus.AD_BLOCK_OFF -> tr(Str.AdBlockOff)
        AdBlockStatus.DISABLED -> tr(Str.AdDisabled)
        AdBlockStatus.UNKNOWN -> tr(Str.AdChecking)
    }
    val active = status == AdBlockStatus.AD_BLOCKED || status == AdBlockStatus.AD_FILTERED

    if (active) {
        ShieldPill(label, modifier = modifier, height = 36.dp)
    } else {
        Row(
            modifier
                .height(36.dp)
                .clip(CircleShape)
                .border(1.5.dp, c.outlineVariant, CircleShape)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(ExpressiveIcons.Shield, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Text(label, style = PureTvType.badge, color = c.onSurfaceVariant, maxLines = 1)
        }
    }
}

// ── Cinematic hero ───────────────────────────────────────────────────────────────

/**
 * The editorial hero. Artwork fills the card, a horizontal scrim darkens the left
 * two thirds so the display type has a ground, and the copy stacks up from the
 * bottom edge. The scrim runs sideways rather than upward because the title block
 * is left-aligned: a bottom-up scrim would darken the artwork's subject and still
 * leave the top of the headline floating.
 */
@Composable
fun CinematicHero(
    seed: String,
    imageUrl: String?,
    kicker: String,
    title: String,
    meta: String,
    onWatch: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 340.dp,
) {
    val c = PureTvTheme.colors
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(PureTvTheme.shapes.heroShape),
    ) {
        CoverImage(imageUrl, seed, null, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(c.heroScrim))
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.64f)
                .padding(40.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LivePill(pulse = true)
                Text(kicker.uppercase(), style = PureTvType.kicker, color = Color.White.copy(alpha = 0.72f), maxLines = 1)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                title,
                style = MaterialTheme.typography.displayLarge,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(14.dp))
            Text(meta, style = PureTvType.data, color = Color.White.copy(alpha = 0.82f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(28.dp))
            ExpressiveButton(
                text = tr(Str.WatchNow),
                onClick = onWatch,
                icon = ExpressiveIcons.Play,
                size = ExpressiveButtonSize.Large,
            )
        }
    }
}

// ── Editorial empty state ────────────────────────────────────────────────────────

@Composable
fun EditorialEmptyState(
    kicker: String,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val c = PureTvTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 56.dp, horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Kicker(kicker, accent = true)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, color = c.onSurface, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(message, style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(22.dp))
            ExpressiveButton(text = actionLabel, onClick = onAction, style = ExpressiveButtonStyle.Outlined)
        }
    }
}

/** Per-stream chat badge art, provided around the chat panel; defaults to no art
 *  (chips fall back) so rows outside a stream context still render. */
val LocalBadgeIndex = staticCompositionLocalOf { BadgeIndex.EMPTY }

// ── Rich chat message row (timestamp · badges · emotes) ──────────────────────────

/** Where a chat row sits in its window, in pixels, so a user card opened from it can line up. */
data class ChatRowAnchor(val message: ChatMessage, val top: Int, val bottom: Int)

/**
 * What a chat row's clicks do: a click on the name opens the author's card, the Reply
 * button starts a reply, and right-click offers all of it plus Mention and Copy. Built
 * once per chat list, so a batch of new rows does not hand every row new lambdas.
 * A null entry is off (signed out, there is nothing to send).
 */
@Stable
class ChatRowActions(
    val onOpenUserCard: ((ChatRowAnchor) -> Unit)? = null,
    val onReply: ((ChatMessage) -> Unit)? = null,
    val onMention: ((ChatMessage) -> Unit)? = null,
    val onCopyMessage: ((ChatMessage) -> Unit)? = null,
) {
    /** The right-click menu for [message]; [anchor] is read only if the card is picked. */
    fun menuFor(message: ChatMessage, anchor: () -> ChatRowAnchor?): List<MenuAction> = buildList {
        if (onReply != null && message.canReplyTo()) add(MenuAction(tr(Str.Reply)) { onReply.invoke(message) })
        if (onMention != null) add(MenuAction(tr(Str.MentionName, "name" to mentionNameFor(message.username, message.displayName))) { onMention.invoke(message) })
        if (onOpenUserCard != null) {
            add(MenuAction(tr(Str.ShowUserCard)) { anchor()?.let(onOpenUserCard) })
        }
        if (onCopyMessage != null && !message.deleted) add(MenuAction(tr(Str.CopyMessage)) { onCopyMessage.invoke(message) })
    }
}

/**
 * What a chat list shares with its rows: the row under the pointer and where a row sits
 * in the window. One pointer handler on the list tracks both, so a row needs no hover
 * coroutine, pointer handler or layout callback of its own. Chat rows arrive by the dozen
 * every second, and each of those used to cost every row.
 */
@Stable
class ChatRowHost(
    private val hovered: State<String?>,
    private val anchors: (ChatMessage) -> ChatRowAnchor?,
) {
    /** The id of the row under the pointer, or null. Reading it subscribes. */
    val hoveredId: String? get() = hovered.value

    /** Where [message]'s row is in the window, for a user card to line up with; null when it is off screen. */
    fun anchorOf(message: ChatMessage): ChatRowAnchor? = anchors(message)
}

/** Provided by a chat list for its rows; null outside one (the user card's own list). */
val LocalChatRowHost = staticCompositionLocalOf<ChatRowHost?> { null }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatMessageRow(
    message: ChatMessage,
    modifier: Modifier = Modifier,
    showTimestamps: Boolean = LocalChatAppearance.current.showTimestamps,
    /** Clicks on the row and its name; null leaves the row read-only (a replay, the user card's own list). */
    actions: ChatRowActions? = null,
    /** The author's 7TV name paint, drawn over their Twitch colour when set. */
    namePaint: SevenTvPaint? = null,
    /** False leaves out the badges and the name: the user card lists one person's lines. */
    showAuthor: Boolean = true,
) {
    val c = PureTvTheme.colors
    val appearance = LocalChatAppearance.current
    // Over the video the panel is see-through: a soft shadow keeps the words readable on any picture.
    val shadow = if (appearance.overVideo) CHAT_TEXT_SHADOW else null

    // System rows (subs, raids, "chat cleared") carry no user identity, so render a
    // single centred, muted line and skip the whole badge/username/emote pipeline.
    if (message.isSystem) {
        Text(
            message.message,
            style = MaterialTheme.typography.labelMedium.copy(shadow = shadow),
            color = c.onSurfaceVariant,
            modifier = modifier
                .fillMaxWidth()
                .alpha(if (message.isHistory) CHAT_HISTORY_ALPHA else 1f)
                .padding(vertical = 2.dp),
        )
        return
    }

    val nameColor = remember(message.color) {
        runCatching { Color(AwtColor.decode(message.color).rgb or (0xFF shl 24)) }
            .getOrDefault(c.primary)
    }
    // Every row is its own rounded container rather than a flat line in a list. A
    // mention fills with the primary container so being pinged is legible at a
    // glance while scrolling; everything else stays transparent until hovered.
    // The hover fill is instant and drawn, not composed: the list says which row the
    // pointer is over, and only the two rows whose fill changes redraw.
    val host = LocalChatRowHost.current
    val shape = PureTvTheme.shapes.mdShape
    val mentionFill = c.primaryContainer
    val hoverFill = c.surfaceHigh
    val rowModifier = modifier
        .fillMaxWidth()
        // Lines from before the viewer joined (recent-messages history) sit back a little.
        .alpha(if (message.isHistory) CHAT_HISTORY_ALPHA else 1f)
        .drawBehind {
            val fill = when {
                message.mentionsSelf -> mentionFill
                host != null && host.hoveredId == message.id -> hoverFill
                else -> return@drawBehind
            }
            drawOutline(shape.createOutline(size, layoutDirection, this), fill)
        }
        .padding(horizontal = if (appearance.compact) 8.dp else 12.dp, vertical = if (appearance.compact) 2.dp else 7.dp)
    Box(modifier = rowModifier) {
    Column(Modifier.fillMaxWidth()) {
        val parentName = message.replyParentDisplayName
        if (parentName != null && showAuthor) {
            Text(
                tr(Str.ReplyingTo, "name" to parentName),
                style = MaterialTheme.typography.labelSmall.copy(shadow = shadow),
                color = c.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 2.dp, bottom = 1.dp),
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
        if (showTimestamps) {
            val ts = remember(message.timestamp) { formatClock(message.timestamp) }
            Text(ts, style = PureTvType.dataSmall.copy(shadow = shadow), color = c.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.padding(end = 2.dp))
        }
        val badgeIndex = LocalBadgeIndex.current
        // Resolved once per row: this ran again on every recomposition of every row.
        val resolvedBadges = remember(message.badges, badgeIndex, showAuthor) {
            if (badgeIndex === BadgeIndex.EMPTY || !showAuthor) emptyList()
            else message.badges.mapNotNull { badgeIndex.resolve(it.setId, it.version) }
        }
        if (!appearance.showBadges || !showAuthor) {
            // Badges turned off in Settings > Chat: name and message only.
        } else if (resolvedBadges.isNotEmpty()) {
            // Badge art is already square (BadgeIndex resolves the 2x CDN image),
            // so a fixed square box is correct here, no aspect-ratio bug to fix.
            resolvedBadges.forEach { EmoteImage(it.url, it.title, Modifier.size(18.dp)) }
        } else {
            // Badge art not loaded yet (or this channel returned none), so fall back to
            // the lightweight text chips so rank is still legible.
            if (message.isBroadcaster) ChatBadge("HOST", c.primary, c.onPrimary)
            else if (message.isModerator) ChatBadge("MOD", c.tertiaryContainer, c.onTertiaryContainer)
            if (message.isSubscriber) ChatBadge("SUB", c.secondaryContainer, c.onSecondaryContainer)
        }

        // A 7TV name paint is a span brush, which wins over the plain name colour
        // and fits its gradient to the name. Built once per row and paint, and lifted
        // when it is too close to the chat background to read.
        val nameBrush = rememberNamePaintBrush(namePaint, c.surfaceContainer)
        val paintedName = remember(message.displayName, nameBrush) {
            nameBrush?.let { brush ->
                buildAnnotatedString { withStyle(SpanStyle(brush = brush)) { append(message.displayName) } }
            }
        }
        // A click on the name opens their user card.
        val openCard = actions?.onOpenUserCard
        val nameModifier = if (openCard == null || host == null) {
            Modifier
        } else {
            Modifier
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = null, indication = null, onClickLabel = tr(Str.ShowUserCard)) {
                    host.anchorOf(message)?.let(openCard)
                }
        }
        val nameStyle = MaterialTheme.typography.labelLarge.copy(shadow = shadow)
        if (!showAuthor) {
            // The user card's list: the time and the words only.
        } else if (paintedName != null) {
            Text(
                paintedName,
                color = nameColor,
                style = nameStyle,
                fontWeight = FontWeight.Bold,
                modifier = nameModifier,
            )
        } else {
            Text(
                message.displayName,
                color = nameColor,
                style = nameStyle,
                fontWeight = FontWeight.Bold,
                modifier = nameModifier,
            )
        }

        if (message.deleted) {
            // Moderator removed this message (timeout/ban/delete). Tombstone it
            // instead of dropping the row so the thread stays readable.
            Text(
                tr(Str.MessageDeleted),
                color = c.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium.copy(shadow = shadow),
                fontStyle = FontStyle.Italic,
            )
        } else {
            val bodyStyle = MaterialTheme.typography.bodyLarge.copy(shadow = shadow)
            val parts = message.parsedParts.ifEmpty { listOf(MessagePart.Text(message.message)) }
            parts.forEach { part ->
                when (part) {
                    is MessagePart.Text -> Text(part.content, color = c.onSurface, style = bodyStyle)
                    is MessagePart.TwitchEmote -> StackedEmote(
                        "https://static-cdn.jtvnw.net/emoticons/v2/${part.id}/default/dark/2.0",
                        part.name,
                        animated = false,
                        part.overlays,
                        // Twitch enforces a square emote canvas, so the fixed square
                        // box is already correct. Skip the height-only path (and its
                        // load-time reflow) for the majority of emotes in most chats.
                        naturalAspect = false,
                        // `default` is a GIF for animated emotes, and IRC does not say which.
                        mayBeAnimated = true,
                    )
                    is MessagePart.ThirdPartyEmote -> StackedEmote(part.url, part.name, part.animated, part.overlays, staticUrl = part.staticUrl)
                }
            }
        }
        }
    }
        // Only a real Twitch message takes a reply: not our own echoed lines (no Twitch
        // id yet) nor a deleted one. Twitch refuses any other parent id. Shown on the
        // row under the pointer only, floating in its corner, so it never reflows the line.
        val onReply = actions?.onReply
        if (onReply != null && host != null && message.canReplyTo()) {
            val showReply by remember(host, message.id) { derivedStateOf { host.hoveredId == message.id } }
            if (showReply) ReplyChip(onClick = { onReply(message) }, modifier = Modifier.align(Alignment.TopEnd))
        }
    }
}

/** The small Reply button on the hovered row. */
@Composable
private fun ReplyChip(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    Box(
        modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(c.surfaceHighest)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClickLabel = tr(Str.Reply), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = tr(Str.Reply), tint
 = c.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
}

/** Behind chat text over the video, so it reads over bright and busy pictures alike. */
private val CHAT_TEXT_SHADOW = Shadow(Color.Black.copy(alpha = 0.8f), Offset(0f, 1f), blurRadius = 3f)

@Composable
private fun ChatBadge(text: String, bg: Color, fg: Color) {
    Text(
        text,
        style = PureTvType.dataSmall,
        color = fg,
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

@Composable
internal fun EmoteImage(
    url: String,
    name: String,
    modifier: Modifier = Modifier.size(20.dp),
    onLoaded: (() -> Unit)? = null,
) {
    // Chat emotes appear by the hundred; a fade per image is wasted work and reads as lag,
    // so they opt out of the loader's crossfade.
    val context = LocalPlatformContext.current
    val request = remember(url, context) { ImageRequest.Builder(context).data(url).crossfade(false).build() }
    AsyncImage(
        model = request,
        contentDescription = name,
        modifier = modifier,
        onSuccess = onLoaded?.let { loaded -> { loaded() } },
    )
}

/**
 * [naturalAspect] pins only the row height and lets width follow the emote's own
 * aspect ratio, the same fixed-line-height layout Twitch web and Chatterino use,
 * so wide/tall 7TV and BTTV emotes render at their real proportions instead of
 * being squashed into a square box. Zero-width overlay stacks pass `false`
 * because the overlay must share the base emote's exact square canvas to align.
 *
 * [mayBeAnimated] is for images that might move without being marked [animated]:
 * Twitch emotes, which IRC sends as bare ids and whose CDN serves a GIF for the
 * animated ones. Those are checked after loading and play if they turn out to move.
 *
 * [staticUrl] is a still of an animated emote, drawn instead when animation is off
 * (a few KB where the animation can be 2 MB). With [textOnError] an emote whose image
 * fails shows its name, so an emote-only message is never an empty row (#50).
 */
@Composable
internal fun EmoteGlyph(
    url: String,
    name: String,
    animated: Boolean,
    size: Dp,
    naturalAspect: Boolean = true,
    mayBeAnimated: Boolean = false,
    staticUrl: String? = null,
    textOnError: Boolean = naturalAspect,
    /** Show [staticUrl] while the animated file loads, then animate (the emote picker). */
    stillWhileLoading: Boolean = false,
) {
    val sizing = if (naturalAspect) Modifier.height(size) else Modifier.size(size)
    if ((animated || mayBeAnimated) && LocalEmoteAnimation.current) {
        AnimatedEmote(url, name, sizing, probe = !animated, stillUrl = staticUrl.takeIf { stillWhileLoading && animated }) { u, n, m, onLoaded ->
            EmoteStill(u, n, m, size, reserveWidth = naturalAspect, textOnError = textOnError, onLoaded = onLoaded)
        }
    } else {
        val still = if (animated && staticUrl != null) staticUrl else url
        EmoteStill(still, name, sizing, size, reserveWidth = naturalAspect, textOnError = textOnError)
    }
}

/**
 * One emote image, sized by [modifier]. When only the height is pinned
 * ([reserveWidth]), the image is 0 px wide until it loads, so a row of emotes still
 * downloading looked empty and then jumped; it keeps at least a square instead.
 */
@Composable
private fun EmoteStill(
    url: String,
    name: String,
    modifier: Modifier,
    size: Dp,
    reserveWidth: Boolean,
    textOnError: Boolean,
    onLoaded: (() -> Unit)? = null,
) {
    var loaded by remember(url) { mutableStateOf(false) }
    var failed by remember(url) { mutableStateOf(false) }
    if (failed && textOnError) {
        Text(name, color = PureTvTheme.colors.onSurface, style = MaterialTheme.typography.bodyLarge)
        return
    }
    // Chat emotes appear by the hundred; a fade per image is wasted work and reads as lag,
    // so they opt out of the loader's crossfade.
    val context = LocalPlatformContext.current
    val request = remember(url, context) { ImageRequest.Builder(context).data(url).crossfade(false).build() }
    AsyncImage(
        model = request,
        contentDescription = name,
        modifier = if (reserveWidth && !loaded) modifier.widthIn(min = size) else modifier,
        onSuccess = {
            loaded = true
            onLoaded?.invoke()
        },
        onError = { failed = true },
    )
}

@Composable
private fun StackedEmote(
    baseUrl: String,
    name: String,
    animated: Boolean,
    overlays: List<EmoteLayer>,
    size: Dp = 28.dp,
    naturalAspect: Boolean = true,
    mayBeAnimated: Boolean = false,
    staticUrl: String? = null,
) {
    if (overlays.isEmpty()) {
        EmoteGlyph(baseUrl, name, animated, size, naturalAspect, mayBeAnimated, staticUrl, textOnError = true)
        return
    }
    // The overlays share the base's square so they line up. Only the base falls back
    // to its name: an overlay's name drawn over it would hide it.
    Box(contentAlignment = Alignment.Center) {
        EmoteGlyph(baseUrl, name, animated, size, naturalAspect = false, mayBeAnimated = mayBeAnimated, staticUrl = staticUrl, textOnError = true)
        overlays.forEach { layer ->
            EmoteGlyph(layer.url, layer.name, layer.animated, size, naturalAspect = false, staticUrl = layer.staticUrl, textOnError = false)
        }
    }
}

private val clockFormatter = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
private fun formatClock(epochMillis: Long): String =
    runCatching {
        java.time.Instant.ofEpochMilli(epochMillis)
            .atZone(java.time.ZoneId.systemDefault())
            .format(clockFormatter)
    }.getOrDefault("")

/** Rows from before the viewer joined (recent-messages history) are drawn this faint. */
private const val CHAT_HISTORY_ALPHA = 0.6f
