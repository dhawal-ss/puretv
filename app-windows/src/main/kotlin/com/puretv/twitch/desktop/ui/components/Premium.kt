package com.puretv.twitch.desktop.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.puretv.twitch.core.i18n.LocaleFormat
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.model.StreamInfo
import com.puretv.twitch.desktop.ui.theme.AmbientClock
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import com.puretv.twitch.desktop.ui.theme.ambientTime

// ── Stream card ────────────────────────────────────────────────────────────────

/**
 * The shelf card: a tonal container holding 16:9 art, then the channel identity
 * below it. The whole card rounds further out and lifts on hover rather than
 * tinting its title, so the feedback is the same gesture used everywhere else.
 */
@Composable
fun StreamCard(stream: StreamInfo, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes

    ExpressiveCard(onClick = onClick, modifier = modifier) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(shapes.thumbShape),
            ) {
                val thumbUrl = liveThumbnailUrl(stream.thumbnailUrl, 440, 248)
                CoverImage(
                    imageUrl = thumbUrl,
                    seed = stream.userName,
                    contentDescription = stream.title,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(Modifier.fillMaxSize().background(c.cardScrim))
                LivePill(Modifier.align(Alignment.TopStart).padding(10.dp), height = 24.dp)
                Text(
                    formatViewerCount(stream.viewerCount),
                    style = PureTvType.dataSmall,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
                )
            }

            Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // The Helix streams payload carries no avatar URL, so this is the
                    // deterministic initial chip rather than a fetch-per-card.
                    Avatar(stream.userName, imageUrl = null, size = 32)
                    Column(Modifier.weight(1f)) {
                        Text(stream.userName, style = MaterialTheme.typography.titleMedium, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (stream.gameName.isNotBlank()) {
                            Text(stream.gameName, style = MaterialTheme.typography.bodyMedium, color = c.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (stream.title.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(stream.title, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// Audit U7: without the millions branch, a 1.2M-viewer stream rendered as the
// nonsensical "1200.0K". Always one truncated decimal; the decimal mark and the
// K/M suffix follow the UI language ("12,3 mil", "1,2 Mio.").
internal fun formatViewerCount(count: Int): String = when {
    count >= 1_000_000 -> tr(Str.CompactMillions, "n" to LocaleFormat.decimal((count / 100_000) / 10.0, 1))
    count >= 1_000 -> tr(Str.CompactThousands, "n" to LocaleFormat.decimal((count / 100) / 10.0, 1))
    else -> count.toString()
}

// ── Section header ─────────────────────────────────────────────────────────────

/** Kept for call sites that predate [SectionHeading]; same thing, one voice. */
@Composable
fun SectionHeader(title: String, onSeeAll: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    SectionHeading(
        title = title,
        modifier = modifier,
        actionLabel = if (onSeeAll != null) tr(Str.SeeAll) else null,
        onAction = onSeeAll,
    )
}

// ── Skeleton shimmer ───────────────────────────────────────────────────────────

/**
 * Loading placeholder: the resting surface colour with a soft highlight band sweeping
 * across it. The band is drawn in the draw phase, so a frame costs one rect draw and
 * no recomposition. The sweep reads the window's one [AmbientClock] rather than running a
 * frame loop per skeleton (eight cards of four blocks each was 32 loops), so every
 * skeleton on screen sweeps in step from a single writer.
 *
 * Only for lists and cards that are loading. Never put one on the player screen: the
 * clock it holds awake would run for as long as the video does.
 */
@Composable
fun Skeleton(modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    val highlight by rememberUpdatedState(c.surfaceHighest)
    // Null (still) while animations are off, and while a video is playing (the rail skeleton).
    val time = ambientTime(smooth = true)
    Box(
        modifier
            .clipToBounds()
            .background(c.surfaceLow)
            .drawWithCache {
                val band = size.width * 0.6f
                val brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, highlight, Color.Transparent),
                    startX = 0f,
                    endX = band,
                )
                onDrawBehind {
                    if (time != null) {
                        val phase = (time.value % SHIMMER_PERIOD_MS).toFloat() / SHIMMER_PERIOD_MS
                        val x = PureTvMotion.Decelerate.transform(phase) * (size.width + band) - band
                        translate(left = x) { drawRect(brush, size = Size(band, size.height)) }
                    }
                }
            },
    )
}

private const val SHIMMER_PERIOD_MS = 1_400L

@Composable
fun StreamCardSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Skeleton(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(PureTvTheme.shapes.thumbShape))
        Spacer(Modifier.height(8.dp))
        Skeleton(modifier = Modifier.fillMaxWidth(0.6f).height(14.dp).clip(RoundedCornerShape(4.dp)))
        Spacer(Modifier.height(6.dp))
        Skeleton(modifier = Modifier.fillMaxWidth(0.85f).height(12.dp).clip(RoundedCornerShape(4.dp)))
        Spacer(Modifier.height(4.dp))
        Skeleton(modifier = Modifier.fillMaxWidth(0.45f).height(12.dp).clip(RoundedCornerShape(4.dp)))
    }
}

// ── Avatar ─────────────────────────────────────────────────────────────────────

@Composable
fun Avatar(displayName: String, imageUrl: String?, size: Int = 36, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    val sizeDp = size.dp
    if (!imageUrl.isNullOrBlank()) {
        SoftImage(
            url = imageUrl,
            contentDescription = displayName,
            modifier = modifier.size(sizeDp).clip(CircleShape).border(1.dp, c.outlineVariant, CircleShape),
        )
    } else {
        Box(
            modifier = modifier.size(sizeDp).clip(CircleShape).background(c.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(displayName.take(1).uppercase(), style = MaterialTheme.typography.labelLarge, color = c.onPrimaryContainer, fontWeight = FontWeight.Bold)
        }
    }
}

// ── Network images ─────────────────────────────────────────────────────────────

/**
 * The one way a network picture (avatar, thumbnail, box art) lands: it fades in over
 * [placeholder] instead of popping onto an empty box. The placeholder is the raised
 * surface colour, so a slow or failed load still reads as a shape, never a hole. Pass
 * [Color.Transparent] where something is already drawn behind (the duotone cover).
 *
 * The fade is Coil's crossfade at [PureTvMotion.ImageFadeMs]. A memory-cache hit skips
 * it, so scrolling back or returning to a screen shows the picture at once. Chat emotes
 * do not use this: they opt out of fading (see EmoteImage).
 */
@Composable
fun SoftImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    placeholder: Color = PureTvTheme.colors.surfaceHigh,
) {
    val context = LocalPlatformContext.current
    val request = remember(url, context) {
        ImageRequest.Builder(context).data(url).crossfade(PureTvMotion.ImageFadeMs).build()
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        contentScale = contentScale,
        modifier = if (placeholder.alpha > 0f) modifier.background(placeholder) else modifier,
    )
}

// ── Numbers that change in place ───────────────────────────────────────────────

private data class ShownCount(val text: String, val rank: Long)

/**
 * A count that updates in place (viewer count, unread badge): the new value rises in
 * when it went up and drops in when it went down, while the width eases, instead of
 * the text snapping and shoving its neighbours. [rank] orders the values (defaults to
 * the text read as a number); it only picks the direction. Same text, no animation.
 */
@Composable
fun AnimatedCountText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    rank: Long? = null,
) {
    AnimatedContent(
        targetState = ShownCount(text, rank ?: text.filter(Char::isDigit).toLongOrNull() ?: 0L),
        modifier = modifier,
        contentKey = { it.text },
        transitionSpec = { PureTvMotion.countSwap(up = targetState.rank >= initialState.rank) },
        label = "count",
    ) { shown -> Text(shown.text, style = style, color = color, maxLines = 1) }
}

// ── Late arrivals in a column ──────────────────────────────────────────────────

/** Holds the last non-null value, so a block can keep showing it while it animates out. Not state. */
private class Latest<T : Any> {
    var value: T? = null
}

/**
 * Shows [content] for [value] when it is non-null and eases it in (fade plus height),
 * then out again when it goes back to null, still showing the last value as it leaves.
 * For short-lived notes and late-arriving lines in a column; not for anything that sits
 * above the native video surface, where the height must change in one step.
 */
@Composable
fun <T : Any> AnimatedReveal(
    value: T?,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val latest = remember { Latest<T>() }
    if (value != null) latest.value = value
    AnimatedVisibility(
        visible = value != null,
        modifier = modifier,
        enter = PureTvMotion.revealEnter(),
        exit = PureTvMotion.revealExit(),
    ) {
        latest.value?.let { content(it) }
    }
}
