package com.puretv.twitch.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.VectorConverter
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.puretv.twitch.core.i18n.Str
import com.puretv.twitch.core.i18n.tr
import com.puretv.twitch.core.vod.BarStretch
import com.puretv.twitch.desktop.ui.theme.PureTvMotion
import com.puretv.twitch.desktop.ui.theme.PureTvTheme
import com.puretv.twitch.desktop.ui.theme.PureTvType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The Material 3 Expressive component vocabulary.
 *
 * The organising idea: **shape is the primary feedback channel**. A resting pill
 * squares off into a soft rectangle on hover; a resting card rounds further out.
 * Colour shifts a little, position shifts a little, but it is the corner
 * animation, on a spring that overshoots, that makes the UI feel alive.
 *
 * Everything here is built on [Modifier.expressiveSurface], so the timing and
 * curve are identical across buttons, chips, cards, nav items and pills. That
 * consistency is what separates a design system from a pile of animations.
 */

// ── The morph primitive ────────────────────────────────────────────────────────

/**
 * Clip + fill a surface whose corner radius animates between [restRadius] and
 * [hoverRadius] (and optionally [pressRadius]) on a spring.
 *
 * Pass the SAME [interaction] you give `clickable`/`hoverable` so hover, press
 * and focus all read from one source.
 *
 * Every animated value is read only in the layer and draw phases, so a hover or press
 * costs layer updates and a redraw of this surface, never a recomposition or relayout of
 * the card around it. One coroutine follows the interactions; animations run only while
 * something is changing.
 *
 * @param restRadius corner radius at rest.
 * @param hoverRadius corner radius while hovered. Deliberately allowed to be
 *   either larger or smaller than [restRadius]: pills square off, cards round out.
 * @param pressRadius corner radius while pressed; defaults to [hoverRadius].
 * @param color resting fill.
 * @param hoverColor fill while hovered; defaults to [color].
 * @param borderWidth outline width, or 0.dp for none.
 * @param lift how far the surface rises on hover. Runs in a graphics layer, so it
 *   never triggers relayout of anything around it.
 * @param bouncy whether the corner overshoots ([PureTvMotion.morph]). Large surfaces
 *   (cards, box art) pass false: an overshooting corner on a big card reads as a wobble,
 *   so they settle on the same spring without the bounce.
 */
fun Modifier.expressiveSurface(
    interaction: MutableInteractionSource,
    restRadius: Dp,
    hoverRadius: Dp,
    pressRadius: Dp = hoverRadius,
    color: Color = Color.Transparent,
    hoverColor: Color = color,
    borderWidth: Dp = 0.dp,
    borderColor: Color = Color.Transparent,
    hoverBorderColor: Color = borderColor,
    lift: Dp = 0.dp,
    pressScale: Float = PureTvMotion.PressScale,
    bouncy: Boolean = true,
): Modifier = expressiveSurfaceImpl(
    interaction, restRadius, hoverRadius, pressRadius, color, hoverColor, borderWidth, borderColor,
    hoverBorderColor, lift, pressScale, bouncy, focusRadius = null, enabled = true,
)

/**
 * The whole interactive package: [expressiveSurface] plus hover tracking, the
 * hand cursor, a focus ring and a click handler, wired to one interaction source.
 * Most components below are a thin layer over this.
 */
fun Modifier.expressiveClickable(
    interaction: MutableInteractionSource,
    onClick: () -> Unit,
    restRadius: Dp,
    hoverRadius: Dp,
    pressRadius: Dp = hoverRadius,
    color: Color = Color.Transparent,
    hoverColor: Color = color,
    borderWidth: Dp = 0.dp,
    borderColor: Color = Color.Transparent,
    hoverBorderColor: Color = borderColor,
    lift: Dp = 0.dp,
    pressScale: Float = PureTvMotion.PressScale,
    enabled: Boolean = true,
    bouncy: Boolean = true,
): Modifier = this
    .expressiveSurfaceImpl(
        interaction, restRadius, hoverRadius, pressRadius, color, hoverColor, borderWidth, borderColor,
        hoverBorderColor, lift, pressScale, bouncy, focusRadius = restRadius, enabled = enabled,
    )
    .hoverable(interaction, enabled = enabled)
    .handCursor()
    .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)

/**
 * The channel name (with its avatar) in a player's top bar, as the way to the channel
 * page. A soft surface rises under it on hover, as on the history rows, so it reads as
 * something to click without becoming one more button in a crowded bar. Over the video
 * ([floating]) the bar has no fill of its own, so the hover is a light veil instead.
 */
fun Modifier.topBarChannelLink(onClick: () -> Unit, floating: Boolean): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    expressiveClickable(
        interaction = interaction,
        onClick = onClick,
        restRadius = shapes.sm,
        hoverRadius = shapes.md,
        hoverColor = if (floating) c.onSurface.copy(alpha = 0.12f) else c.surfaceHigh,
    )
}

/**
 * [expressiveSurface], and for [expressiveClickable] the enabled fade and the focus ring
 * ([focusRadius] non-null). One composed modifier holding one [SurfaceMotion]: the old
 * version stacked three composed modifiers with seven animate*AsState and three
 * collect*AsState, about ten coroutines a control, and read radius and fill in
 * composition, so every frame of a hover rebuilt the clip, background and border.
 */
private fun Modifier.expressiveSurfaceImpl(
    interaction: MutableInteractionSource,
    restRadius: Dp,
    hoverRadius: Dp,
    pressRadius: Dp,
    color: Color,
    hoverColor: Color,
    borderWidth: Dp,
    borderColor: Color,
    hoverBorderColor: Color,
    lift: Dp,
    pressScale: Float,
    bouncy: Boolean,
    focusRadius: Dp?,
    enabled: Boolean,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val motion = remember(interaction) { SurfaceMotion(restRadius, color, borderColor, enabled) }
    // With no border there is no stroke to ease, whatever colours were passed.
    val strokeHover = if (borderWidth > 0.dp) hoverBorderColor else borderColor
    val targets = SurfaceTargets(
        restRadius, hoverRadius, pressRadius, color, hoverColor, borderColor, strokeHover,
        lift, pressScale, bouncy, enabled,
    )
    // Runs after each composition of the caller (a colour, a selection or enabled changed);
    // hover and press retarget from the interaction collector below without composing.
    SideEffect { motion.update(scope, targets) }
    LaunchedEffect(motion) { motion.follow(interaction, scope) }

    val ringColor = PureTvTheme.colors.primary
    val outer = if (focusRadius == null) {
        Modifier
    } else {
        Modifier
            .graphicsLayer { alpha = motion.enabledAlpha.value }
            .drawWithContent {
                drawContent()
                val ring = motion.focus.value
                if (ring > 0f) {
                    val inset = (-3).dp.toPx()
                    val stroke = 2.dp.toPx()
                    drawRoundRect(
                        color = ringColor.copy(alpha = ring),
                        topLeft = Offset(inset + stroke / 2, inset + stroke / 2),
                        size = Size(size.width - 2 * inset - stroke, size.height - 2 * inset - stroke),
                        cornerRadius = CornerRadius(focusRadius.toPx()),
                        style = Stroke(width = stroke),
                    )
                }
            }
    }
    this
        .then(outer)
        .graphicsLayer {
            translationY = motion.rise.value.dp.toPx()
            scaleX = motion.scale.value
            scaleY = motion.scale.value
            // Radii can animate below zero on an overshooting spring; RoundedCornerShape
            // rejects negatives, so clamp before it reaches the shape.
            shape = RoundedCornerShape(motion.radius.value.coerceAtLeast(0f).dp)
            clip = true
        }
        .drawWithContent {
            val fill = motion.fill.value
            if (fill.alpha > 0f) drawRect(fill)
            drawContent()
            // As Modifier.border draws a rounded rectangle: a centred stroke inset by half its width.
            if (borderWidth > 0.dp) {
                val stroke = borderWidth.toPx()
                val half = stroke / 2
                drawRoundRect(
                    color = motion.stroke.value,
                    topLeft = Offset(half, half),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius((motion.radius.value.coerceAtLeast(0f).dp.toPx() - half).coerceAtLeast(0f)),
                    style = Stroke(width = stroke),
                )
            }
        }
}

/** What a surface eases toward; compared as a whole so an unchanged recomposition costs nothing. */
private data class SurfaceTargets(
    val restRadius: Dp,
    val hoverRadius: Dp,
    val pressRadius: Dp,
    val color: Color,
    val hoverColor: Color,
    val borderColor: Color,
    val hoverBorderColor: Color,
    val lift: Dp,
    val pressScale: Float,
    val bouncy: Boolean,
    val enabled: Boolean,
)

/** The animated state of one surface. Values are snapshot state, read in layer and draw only. */
private class SurfaceMotion(restRadius: Dp, color: Color, borderColor: Color, enabled: Boolean) {
    val radius = Animatable(restRadius.value)
    val fill = Animatable(color, Color.VectorConverter(color.colorSpace))
    val stroke = Animatable(borderColor, Color.VectorConverter(borderColor.colorSpace))
    val rise = Animatable(0f)
    val scale = Animatable(1f, visibilityThreshold = PureTvMotion.ScaleThreshold)
    val enabledAlpha = Animatable(if (enabled) 1f else 0.38f)
    val focus = Animatable(0f)

    private var targets: SurfaceTargets? = null
    private val hovers = ArrayList<HoverInteraction.Enter>()
    private val presses = ArrayList<PressInteraction.Press>()
    private val focuses = ArrayList<FocusInteraction.Focus>()

    fun update(scope: CoroutineScope, new: SurfaceTargets) {
        if (new == targets) return
        targets = new
        retarget(scope)
    }

    /** Tracks hover, press and focus as collectIs*AsState do, without composing on each change. */
    suspend fun follow(interaction: MutableInteractionSource, scope: CoroutineScope) {
        interaction.interactions.collect { i ->
            when (i) {
                is HoverInteraction.Enter -> hovers += i
                is HoverInteraction.Exit -> hovers -= i.enter
                is PressInteraction.Press -> presses += i
                is PressInteraction.Release -> presses -= i.press
                is PressInteraction.Cancel -> presses -= i.press
                is FocusInteraction.Focus -> focuses += i
                is FocusInteraction.Unfocus -> focuses -= i.focus
                else -> return@collect
            }
            retarget(scope)
        }
    }

    private fun retarget(scope: CoroutineScope) {
        val t = targets ?: return
        val hovered = hovers.isNotEmpty()
        val pressed = presses.isNotEmpty()
        val radiusTarget = when {
            pressed -> t.pressRadius
            hovered -> t.hoverRadius
            else -> t.restRadius
        }.value
        scope.animate(radius, radiusTarget, if (t.bouncy) PureTvMotion.morphFloat() else PureTvMotion.settleFloat())
        scope.animate(fill, if (hovered) t.hoverColor else t.color, PureTvMotion.effectsFast())
        scope.animate(stroke, if (hovered) t.hoverBorderColor else t.borderColor, PureTvMotion.effectsFast())
        scope.animate(rise, if (hovered) -t.lift.value else 0f, PureTvMotion.morphFloat())
        scope.animate(scale, if (pressed) t.pressScale else 1f, PureTvMotion.press())
        scope.animate(enabledAlpha, if (t.enabled) 1f else 0.38f, PureTvMotion.effects())
        scope.animate(focus, if (focuses.isNotEmpty()) 1f else 0f, PureTvMotion.effectsFast())
    }

    /** Starts an animation only when the target moved; a running one keeps its velocity. */
    private fun <T, V : AnimationVector> CoroutineScope.animate(
        value: Animatable<T, V>,
        target: T,
        spec: AnimationSpec<T>,
    ) {
        if (value.targetValue == target) return
        launch { value.animateTo(target, spec) }
    }
}

// ── Buttons ────────────────────────────────────────────────────────────────────

/**
 * The five M3 button emphases. `Filled` is the one call to action per region;
 * `Tonal` is the "selected but not shouting" state; `Outlined` and `Text` recede;
 * `FilledTertiary` is reserved for the ad-block/shield voice.
 */
enum class ExpressiveButtonStyle { Filled, Tonal, Outlined, Text, FilledTertiary }

/**
 * The M3 Expressive button sizes, which run taller than baseline M3. Label size
 * scales with the button: a 14sp label in a 64dp pill reads as a small button
 * someone padded out, rather than as a large one.
 */
enum class ExpressiveButtonSize(val height: Dp, val hPad: Dp, val iconSize: Dp, val fontSize: TextUnit) {
    Small(40.dp, 20.dp, 18.dp, 14.sp),
    Medium(48.dp, 24.dp, 20.dp, 15.sp),
    Large(56.dp, 30.dp, 24.dp, 17.sp),
    XLarge(64.dp, 36.dp, 28.dp, 19.sp),
}

@Composable
fun ExpressiveButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ExpressiveButtonStyle = ExpressiveButtonStyle.Filled,
    size: ExpressiveButtonSize = ExpressiveButtonSize.Medium,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }

    val fg = when (style) {
        ExpressiveButtonStyle.Filled -> c.onPrimary
        ExpressiveButtonStyle.Tonal -> c.onSecondaryContainer
        ExpressiveButtonStyle.FilledTertiary -> c.onTertiaryContainer
        ExpressiveButtonStyle.Outlined, ExpressiveButtonStyle.Text -> c.onSurface
    }
    val bg = when (style) {
        ExpressiveButtonStyle.Filled -> c.primary
        ExpressiveButtonStyle.Tonal -> c.secondaryContainer
        ExpressiveButtonStyle.FilledTertiary -> c.tertiaryContainer
        ExpressiveButtonStyle.Outlined, ExpressiveButtonStyle.Text -> Color.Transparent
    }
    val bgHover = when (style) {
        ExpressiveButtonStyle.Filled -> c.primary
        ExpressiveButtonStyle.Tonal -> c.primary
        ExpressiveButtonStyle.FilledTertiary -> c.tertiaryContainer
        ExpressiveButtonStyle.Outlined, ExpressiveButtonStyle.Text -> c.surfaceHigh
    }
    val fgHover = if (style == ExpressiveButtonStyle.Tonal) c.onPrimary else fg

    // The press compression is the surface's scale (see expressiveSurface), which runs in a
    // graphics layer. Squeezing the padding as well re-laid the button out, and moved its
    // neighbours, on every frame of the press.
    val hPad = size.hPad
    val hovered by interaction.collectIsHoveredAsState()
    val ink by animateColorAsState(if (hovered) fgHover else fg, PureTvMotion.effectsFast(), label = "buttonInk")

    Row(
        verticalAlignment = Alignment.CenterVertically,
        // Centred, not merely spaced: a button stretched to fillMaxWidth would
        // otherwise pin its icon and label to the left edge.
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        modifier = modifier
            .height(size.height)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = size.height / 2,
                hoverRadius = shapes.pillMorph,
                color = bg,
                hoverColor = bgHover,
                borderWidth = if (style == ExpressiveButtonStyle.Outlined) 1.5.dp else 0.dp,
                borderColor = c.outline,
                enabled = enabled,
            )
            // A label that changes length (Follow → Following, Copy → Copied, Load more →
            // Loading…) eases the pill to its new width instead of snapping its neighbours
            // along. Inside the surface, so the fill follows and the focus ring is not clipped.
            .animateContentSize(PureTvMotion.resize(PureTvMotion.Fast + 60))
            .padding(horizontal = hPad.coerceAtLeast(0.dp)),
    ) {
        icon?.let { Icon(it, contentDescription = null, tint = ink, modifier = Modifier.size(size.iconSize)) }
        Text(
            text,
            color = ink,
            style = MaterialTheme.typography.labelLarge,
            fontSize = size.fontSize,
            lineHeight = size.fontSize * 1.3f,
            fontWeight = if (style == ExpressiveButtonStyle.Filled) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * Icon-only button. Round at rest, squircle on hover: the smallest possible
 * expression of the morph, and the one the user meets most often.
 */
@Composable
fun ExpressiveIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ExpressiveButtonStyle = ExpressiveButtonStyle.Text,
    boxSize: Dp = 48.dp,
    iconSize: Dp = 24.dp,
    enabled: Boolean = true,
    tint: Color? = null,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val bg = when (style) {
        ExpressiveButtonStyle.Filled -> c.primary
        ExpressiveButtonStyle.Tonal -> c.secondaryContainer
        ExpressiveButtonStyle.FilledTertiary -> c.tertiaryContainer
        ExpressiveButtonStyle.Outlined, ExpressiveButtonStyle.Text -> Color.Transparent
    }
    val bgHover = when (style) {
        ExpressiveButtonStyle.Filled -> c.primary
        ExpressiveButtonStyle.Tonal -> c.primary
        ExpressiveButtonStyle.FilledTertiary -> c.tertiaryContainer
        ExpressiveButtonStyle.Outlined, ExpressiveButtonStyle.Text -> c.surfaceHighest
    }
    val restingTint = tint ?: when (style) {
        ExpressiveButtonStyle.Filled -> c.onPrimary
        ExpressiveButtonStyle.Tonal -> c.onSecondaryContainer
        ExpressiveButtonStyle.FilledTertiary -> c.onTertiaryContainer
        ExpressiveButtonStyle.Outlined, ExpressiveButtonStyle.Text -> c.onSurfaceVariant
    }
    val hoverTint = when (style) {
        ExpressiveButtonStyle.Tonal -> c.onPrimary
        ExpressiveButtonStyle.Outlined, ExpressiveButtonStyle.Text -> tint ?: c.onSurface
        else -> restingTint
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(boxSize)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = boxSize / 2,
                hoverRadius = shapes.pillMorph,
                color = bg,
                hoverColor = bgHover,
                borderWidth = if (style == ExpressiveButtonStyle.Outlined) 1.5.dp else 0.dp,
                borderColor = c.outline,
                enabled = enabled,
            ),
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = animateColorAsState(if (hovered) hoverTint else restingTint, PureTvMotion.effectsFast(), label = "iconInk").value,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * A connected button group: a wide primary action welded to a narrow secondary
 * one, sharing a silhouette. The inner corners stay tight while the outer corners
 * morph, so the pair reads as a single object that flexes.
 */
@Composable
fun SplitButton(
    text: String,
    icon: ImageVector?,
    onClick: () -> Unit,
    trailingIcon: ImageVector,
    onTrailingClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 64.dp,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val leadInteraction = remember { MutableInteractionSource() }
    val trailInteraction = remember { MutableInteractionSource() }
    val leadHovered by leadInteraction.collectIsHoveredAsState()
    val trailHovered by trailInteraction.collectIsHoveredAsState()
    val inner = 6.dp

    val leadOuter by animateDpAsState(
        if (leadHovered) shapes.pillMorph else height / 2,
        PureTvMotion.morph(),
        label = "splitLead",
    )
    val trailOuter by animateDpAsState(
        if (trailHovered) shapes.pillMorph else height / 2,
        PureTvMotion.morph(),
        label = "splitTrail",
    )

    Row(modifier.height(height), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxHeight()
                .clip(
                    RoundedCornerShape(
                        topStart = leadOuter.coerceAtLeast(0.dp), bottomStart = leadOuter.coerceAtLeast(0.dp),
                        topEnd = inner, bottomEnd = inner,
                    ),
                )
                .background(c.primary)
                .hoverable(leadInteraction)
                .handCursor()
                .clickable(interactionSource = leadInteraction, indication = null, onClick = onClick)
                .padding(horizontal = 34.dp),
        ) {
            icon?.let { Icon(it, contentDescription = null, tint = c.onPrimary, modifier = Modifier.size(28.dp)) }
            Text(
                text,
                color = c.onPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxHeight()
                .width(60.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = inner, bottomStart = inner,
                        topEnd = trailOuter.coerceAtLeast(0.dp), bottomEnd = trailOuter.coerceAtLeast(0.dp),
                    ),
                )
                .background(c.primary)
                .hoverable(trailInteraction)
                .handCursor()
                .clickable(interactionSource = trailInteraction, indication = null, onClick = onTrailingClick),
        ) {
            Icon(trailingIcon, contentDescription = null, tint = c.onPrimary, modifier = Modifier.size(26.dp))
        }
    }
}

// ── Chips ──────────────────────────────────────────────────────────────────────

/**
 * Filter chip. Unselected it is an outline; selected it fills with the secondary
 * container AND grows a check mark, so selection survives both a colour-blind
 * reading and a greyscale screenshot.
 */
@Composable
fun ExpressiveFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val fg by animateColorAsState(
        if (selected) c.onSecondaryContainer else c.onSurfaceVariant,
        PureTvMotion.effects(),
        label = "chipFg",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(40.dp)
            .expressiveClickable(
                interaction = interaction,
                onClick = onClick,
                restRadius = 20.dp,
                hoverRadius = 12.dp,
                color = if (selected) c.secondaryContainer else Color.Transparent,
                hoverColor = if (selected) c.secondaryContainer else c.surfaceHigh,
                borderWidth = 1.5.dp,
                borderColor = if (selected) Color.Transparent else c.outlineVariant,
            )
            .padding(horizontal = 18.dp),
    ) {
        // The check grows in from the left edge as the chip widens, rather than the label
        // jumping 26dp sideways. Its gap lives inside it so the spacing goes with it.
        AnimatedVisibility(
            visible = selected,
            enter = fadeIn(PureTvMotion.fade(PureTvMotion.Fast)) + expandHorizontally(PureTvMotion.resize(), expandFrom = Alignment.Start),
            exit = fadeOut(PureTvMotion.fade(PureTvMotion.Fast)) + shrinkHorizontally(PureTvMotion.resize(), shrinkTowards = Alignment.Start),
        ) {
            Icon(ExpressiveIcons.Check, contentDescription = null, tint = fg, modifier = Modifier.padding(end = 8.dp).size(18.dp))
        }
        Text(label, color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** A horizontal run of filter chips. The one row shape every browse surface uses. */
@Composable
fun <T> ExpressiveChipRow(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            ExpressiveFilterChip(
                label = label(option),
                selected = option == selected,
                onClick = { onSelect(option) },
            )
        }
    }
}

/**
 * Segmented toggle: a pill track holding pill segments, the selected one filled.
 * Use where the options are mutually exclusive views of the same thing (Grid/List,
 * quality, expressiveness) rather than filters over a set.
 */
@Composable
fun <T> SegmentedToggle(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 48.dp,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    Row(
        modifier
            .height(height)
            .clip(shapes.pillShape)
            .background(c.surfaceHigh)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val interaction = remember(option) { MutableInteractionSource() }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxHeight()
                    .expressiveClickable(
                        interaction = interaction,
                        onClick = { onSelect(option) },
                        restRadius = height / 2,
                        hoverRadius = shapes.pillMorph,
                        color = if (isSelected) c.secondaryContainer else Color.Transparent,
                        hoverColor = if (isSelected) c.secondaryContainer else c.surfaceHighest,
                    )
                    .padding(horizontal = 20.dp),
            ) {
                val ink by animateColorAsState(
                    if (isSelected) c.onSecondaryContainer else c.onSurfaceVariant,
                    PureTvMotion.effects(),
                    label = "segmentInk",
                )
                Text(
                    label(option),
                    color = ink,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        }
    }
}

// ── Status pills ───────────────────────────────────────────────────────────────

/**
 * The LIVE badge. Error-container red with a dot. It is the one place in the app where
 * colour alone carries meaning, so on the few prominent badges ([pulse]: the Home hero,
 * the channel header) the dot's motion backs it up. Card badges keep a still dot.
 */
@Composable
fun LivePill(
    modifier: Modifier = Modifier,
    trailing: String? = null,
    height: Dp = 28.dp,
    pulse: Boolean = false,
) {
    val c = PureTvTheme.colors
    Row(
        modifier
            .height(height)
            .clip(CircleShape)
            .background(c.live)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        LiveDot(size = 7.dp, color = c.onLive, pulse = pulse)
        Text(
            if (trailing != null) tr(Str.LivePill) + " · " + trailing else tr(Str.LivePill),
            style = PureTvType.badge,
            color = c.onLive,
            maxLines = 1,
        )
    }
}

/**
 * The ad-block status pill. Deliberately tertiary, not primary: it is a standing
 * fact about the app, not an action, so it must not compete with the CTA.
 */
@Composable
fun ShieldPill(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = ExpressiveIcons.Shield,
    height: Dp = 28.dp,
) {
    val c = PureTvTheme.colors
    Row(
        modifier
            .height(height)
            .clip(CircleShape)
            .background(c.tertiaryContainer)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(icon, contentDescription = null, tint = c.onTertiaryContainer, modifier = Modifier.size(height * 0.5f))
        Text(text, style = PureTvType.badge, color = c.onTertiaryContainer, maxLines = 1)
    }
}

/**
 * Small numeric badge: unread mentions, live-follow count on the nav rail. A new count
 * rolls in (see [AnimatedCountText]) inside the pill, which clips it and eases its width.
 */
@Composable
fun CountBadge(text: String, modifier: Modifier = Modifier) {
    val c = PureTvTheme.colors
    AnimatedCountText(
        text,
        style = PureTvType.dataSmall,
        color = c.onErrorContainer,
        modifier = modifier
            .clip(CircleShape)
            .background(c.errorContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

// ── Cards & containers ─────────────────────────────────────────────────────────

/**
 * The standard content card: a tonal container that rounds out and lifts on
 * hover. Content goes inside the padding; artwork should be clipped to
 * `PureTvTheme.shapes.thumbShape` by the caller.
 */
@Composable
fun ExpressiveCard(
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    color: Color? = null,
    contentPadding: Dp = 10.dp,
    content: @Composable () -> Unit,
) {
    val c = PureTvTheme.colors
    val shapes = PureTvTheme.shapes
    val interaction = remember { MutableInteractionSource() }
    val fill = color ?: c.surfaceLow

    Box(
        modifier
            .then(
                if (onClick != null) {
                    Modifier.expressiveClickable(
                        interaction = interaction,
                        onClick = onClick,
                        restRadius = shapes.card,
                        hoverRadius = shapes.cardMorph,
                        color = fill,
                        hoverColor = c.surfaceHigh,
                        lift = 4.dp,
                        pressScale = PureTvMotion.CardPressScale,
                        bouncy = false,
                    )
                } else {
                    Modifier.clip(shapes.cardShape).background(fill)
                },
            )
            .padding(contentPadding),
    ) { content() }
}

/** A non-interactive panel: settings sections, About boxes, stat tiles. */
@Composable
fun ExpressivePanel(
    modifier: Modifier = Modifier,
    color: Color? = null,
    padding: Dp = 28.dp,
    content: @Composable () -> Unit,
) {
    val c = PureTvTheme.colors
    Box(
        modifier
            .clip(PureTvTheme.shapes.cardShape)
            .background(color ?: c.surfaceLow)
            .padding(padding),
    ) { content() }
}

// ── Headings ───────────────────────────────────────────────────────────────────

/** The page-level masthead. One per screen, in the display voice. */
@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.displayMedium,
        color = PureTvTheme.colors.onSurface,
        modifier = modifier,
    )
}

/** Section heading with an optional trailing action, as on Home's shelves. */
@Composable
fun SectionHeading(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val c = PureTvTheme.colors
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.headlineMedium,
            color = c.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.width(16.dp))
            ExpressiveButton(
                text = actionLabel,
                onClick = onAction,
                style = ExpressiveButtonStyle.Tonal,
                size = ExpressiveButtonSize.Small,
            )
        }
    }
}

// ── Switch ─────────────────────────────────────────────────────────────────────

/**
 * M3 switch. Both the track colour and the thumb SIZE change with state: the
 * thumb grows as it slides on, so the control still reads as on or off in a
 * greyscale screenshot or to a colour-blind viewer.
 */
@Composable
fun ExpressiveSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = PureTvTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val track by animateColorAsState(if (checked) c.primary else c.surfaceHighest, PureTvMotion.effects(), label = "switchTrack")
    // Resting positions inside a 56x32 track: 4dp inset on the off side for the
    // small thumb, 28dp on the on side for the large one.
    val thumbStart by animateDpAsState(if (checked) 28.dp else 8.dp, PureTvMotion.morph(), label = "switchThumbStart")
    val thumbSize by animateDpAsState(if (checked) 24.dp else 16.dp, PureTvMotion.morph(), label = "switchThumbSize")

    Box(
        modifier
            .size(width = 56.dp, height = 32.dp)
            .clip(CircleShape)
            .background(track)
            .then(if (checked) Modifier else Modifier.border(2.dp, c.outline, CircleShape))
            .hoverable(interaction)
            .handCursor()
            .clickable(interactionSource = interaction, indication = null) { onCheckedChange(!checked) },
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = thumbStart.coerceAtLeast(0.dp))
                .size(thumbSize.coerceAtLeast(0.dp))
                .clip(CircleShape)
                .background(if (checked) c.onPrimary else c.outline),
        )
    }
}

// ── Divider ────────────────────────────────────────────────────────────────────

@Composable
fun ExpressiveDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(PureTvTheme.colors.outlineVariant))
}

// ── Slider ─────────────────────────────────────────────────────────────────────

/**
 * The one slider shape in the app: a 16dp fully rounded track, a primary fill, and
 * a tall narrow thumb that sits in a gap punched through the track.
 *
 * Hand drawn rather than built on Material 3's `Slider`, whose track/thumb slots
 * are still experimental in material3 1.7 and whose default groove is far thinner
 * than the Expressive geometry. One gesture covers both interactions: pressing
 * sets the value immediately, dragging keeps adjusting, and releasing reports
 * completion so a seek can commit once instead of on every frame.
 *
 * @param value normalised 0..1.
 * @param containerColor the panel colour behind the slider, used for the gap
 *   around the thumb. Defaults to the standard controls-bar container.
 * @param marks stretches of the track drawn as a thin band along its bottom edge (a
 *   VOD's muted stretches). Display only; they never change what a press does.
 */
@Composable
fun ExpressiveSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
    enabled: Boolean = true,
    containerColor: Color? = null,
    marks: List<BarStretch> = emptyList(),
) {
    val c = PureTvTheme.colors
    val shape = PureTvTheme.shapes.pillShape
    val gapColor = containerColor ?: c.surfaceContainer
    val fraction = value.coerceIn(0f, 1f)
    val thumbWidth = 6.dp
    val gapWidth = 14.dp
    // Callers pass a new lambda on every recomposition, and each value change recomposes. Keying
    // the gesture on the lambdas would restart it after the first step and cancel the drag, so
    // the gesture keeps running and reads the newest lambdas through these.
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)

    BoxWithConstraints(
        modifier = modifier
            .height(28.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f }
            .handCursor()
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                fun report(x: Float) = currentOnValueChange((x / size.width.toFloat()).coerceIn(0f, 1f))
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // Claim the press so a parent that tracks presses (the mini player's strip
                    // drags the window) does not also treat it as its own.
                    down.consume()
                    report(down.position.x)
                    drag(down.id) { change ->
                        report(change.position.x)
                        change.consume()
                    }
                    currentOnValueChangeFinished?.invoke()
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val width = maxWidth
        Box(
            Modifier
                .fillMaxWidth()
                .height(16.dp)
                .clip(shape)
                .background(c.surfaceHighest)
                .then(
                    if (marks.isEmpty()) Modifier
                    else Modifier.drawWithContent {
                        drawContent()
                        // Over the played part too, so a muted stretch already passed still shows.
                        val band = 4.dp.toPx()
                        val markColor = c.tertiary.copy(alpha = 0.85f)
                        marks.forEach { s ->
                            drawRect(
                                color = markColor,
                                topLeft = Offset(size.width * s.start, size.height - band),
                                size = Size(size.width * (s.end - s.start), band),
                            )
                        }
                    },
                ),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(shape)
                    .background(c.primary),
            )
        }
        // The thumb reads as a separate object because the track is cut away
        // around it. Drawing a border on a 6dp thumb instead would consume the
        // whole thumb and leave nothing but the outline.
        // A slider squeezed to nothing (a strip narrower than its controls while the window is
        // still resizing) must not throw out of layout, which would freeze the whole window.
        val thumbCentre = (width * fraction).coerceIn(thumbWidth / 2, maxOf(thumbWidth / 2, width - thumbWidth / 2))
        Box(
            Modifier
                .padding(start = (thumbCentre - gapWidth / 2).coerceAtLeast(0.dp))
                .size(width = gapWidth, height = 28.dp)
                .background(gapColor),
        )
        Box(
            Modifier
                .padding(start = (thumbCentre - thumbWidth / 2).coerceAtLeast(0.dp))
                .size(width = thumbWidth, height = 28.dp)
                .clip(shape)
                .background(c.primary),
        )
    }
}

/**
 * "Drops" over a live card: the stream has Drops switched on. Only a marker, and the
 * tooltip is honest about it: Twitch credits Drops from its own player, not from here.
 */
@Composable
fun DropsPill(modifier: Modifier = Modifier, height: Dp = 24.dp) {
    val c = PureTvTheme.colors
    Box(
        modifier
            .height(height)
            .clip(CircleShape)
            .background(c.tertiaryContainer)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(tr(Str.DropsBadge), style = PureTvType.badge, color = c.onTertiaryContainer, maxLines = 1)
    }
}
