package com.droidmcp.agent.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.DotoDisplayFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

/**
 * TIER 1 — Elevated Hero Surface:
 * Hardware control-deck hero panel with restrained state-reactive radial accent glow
 * and a top specular catchlight. Uses `drawWithCache` for zero per-frame allocations at 120fps.
 */
@Composable
fun DeckHeroSurface(
    accentColor: Color,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    contentPadding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalLiquidGlass.current
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val animatedAccent by animateColorAsState(
        targetValue = accentColor,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "heroAccent"
    )
    val glowAlpha = if (palette.isDark) 0.14f else 0.08f
    val rimAlpha = if (palette.isDark) 0.38f else 0.28f

    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.heroSurface)
            .drawWithCache {
                val glowBrush = Brush.radialGradient(
                    colors = listOf(
                        animatedAccent.copy(alpha = glowAlpha),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.86f, size.height * 0.14f),
                    radius = size.maxDimension * 0.85f
                )
                val topCatchlight = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        animatedAccent.copy(alpha = if (palette.isDark) 0.55f else 0.45f),
                        Color.Transparent
                    )
                )
                onDrawBehind {
                    drawRect(brush = glowBrush)
                    drawRect(
                        brush = topCatchlight,
                        topLeft = Offset(0f, 0f),
                        size = androidx.compose.ui.geometry.Size(size.width, 1.5.dp.toPx())
                    )
                }
            }
            .border(width = 1.dp, color = animatedAccent.copy(alpha = rimAlpha), shape = shape)
            .padding(contentPadding)
    ) {
        CompositionLocalProvider(LocalContentColor provides palette.primaryText) {
            content()
        }
    }
}

/**
 * TIER 2 — Grouped Inset List Container:
 * Shared rounded hardware container with clean internal hairline dividers, replacing stacks
 * of repetitive bordered cards for settings, permissions, endpoints, and categorized tools.
 */
@Composable
fun DeckGroupedList(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    borderColor: Color = LocalLiquidGlass.current.hairline,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalLiquidGlass.current
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.groupedSurface)
            .border(width = 1.dp, color = borderColor, shape = shape)
    ) {
        CompositionLocalProvider(LocalContentColor provides palette.primaryText) {
            content()
        }
    }
}

/**
 * Crisp internal hairline divider for rows inside [DeckGroupedList].
 */
@Composable
fun DeckHairlineDivider(
    insetStart: Dp = 16.dp,
    insetEnd: Dp = 0.dp
) {
    HorizontalDivider(
        modifier = Modifier.padding(start = insetStart, end = insetEnd),
        thickness = 0.75.dp,
        color = LocalLiquidGlass.current.insetDivider
    )
}

/**
 * TIER 3 — Borderless Section Header:
 * High signal-to-noise uppercase monospace header with optional subtitle & trailing action.
 */
@Composable
fun DeckSectionLabel(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val palette = LocalLiquidGlass.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    letterSpacing = 1.3.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = palette.mutedText
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText.copy(alpha = 0.85f)
                )
            }
        }
        trailing?.invoke()
    }
}

/**
 * TIER 3 — Inline Monospace Telemetry Readout (borderless cell inside Hero/Status strips).
 */
@Composable
fun DeckTelemetryReadout(
    value: String,
    label: String,
    valueColor: Color = LocalLiquidGlass.current.primaryText,
    useDisplayFont: Boolean = false,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = value,
            style = if (useDisplayFont) {
                MaterialTheme.typography.titleLarge.copy(
                    fontFamily = DotoDisplayFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    lineHeight = 22.sp,
                    fontFeatureSettings = "tnum"
                )
            } else {
                MaterialTheme.typography.titleMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    lineHeight = 18.sp,
                    fontFeatureSettings = "tnum"
                )
            },
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 9.sp,
                letterSpacing = 0.9.sp,
                fontWeight = FontWeight.Medium
            ),
            color = palette.mutedText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Spring-animated physical Segmented Control:
 * Smoothly glides the active high-contrast pill indicator across options with haptic feedback.
 */
@Composable
fun <T> DeckSegmentedControl(
    items: List<T>,
    selectedItem: T,
    labelProvider: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    testTagProvider: ((T) -> String)? = null,
    dotColorProvider: ((T) -> Color?)? = null,
    activeContainerColor: Color = LocalLiquidGlass.current.invertedSurface,
    activeContentColor: Color = LocalLiquidGlass.current.invertedText
) {
    val palette = LocalLiquidGlass.current
    val haptics = LocalHapticFeedback.current
    val outerShape = remember { RoundedCornerShape(13.dp) }
    val innerShape = remember { RoundedCornerShape(10.dp) }
    val selectedIndex = remember(items, selectedItem) {
        items.indexOf(selectedItem).coerceAtLeast(0)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(outerShape)
            .background(palette.codeSurface)
            .border(1.dp, palette.hairline, outerShape)
            .padding(3.dp)
    ) {
        val count = items.size.coerceAtLeast(1)
        val segmentWidth = maxWidth / count
        val indicatorOffset by animateDpAsState(
            targetValue = segmentWidth * selectedIndex,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 540f),
            label = "segmentedIndicatorX"
        )

        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(segmentWidth)
                .height(40.dp)
                .clip(innerShape)
                .background(activeContainerColor)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val selected = item == selectedItem
                val textColor by animateColorAsState(
                    targetValue = if (selected) activeContentColor else palette.mutedText,
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = 500f),
                    label = "segTextColor"
                )
                val dotColor = dotColorProvider?.invoke(item)
                val tag = testTagProvider?.invoke(item)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(innerShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                if (!selected) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(item)
                                }
                            }
                        )
                        .then(if (tag != null) Modifier.testTag(tag) else Modifier),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    ) {
                        if (dotColor != null) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                        }
                        Text(
                            text = labelProvider(item).uppercase(),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                letterSpacing = 0.6.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact filter chip with crisp tactile border and 48dp minimum touch target.
 */
@Composable
fun DeckFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    activeContainer: Color = LocalLiquidGlass.current.invertedSurface,
    activeContent: Color = LocalLiquidGlass.current.invertedText
) {
    val palette = LocalLiquidGlass.current
    val shape = remember { RoundedCornerShape(10.dp) }
    val bg by animateColorAsState(
        targetValue = if (selected) activeContainer else palette.groupedSurface,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 520f),
        label = "chipBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) activeContent else palette.mutedText,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 520f),
        label = "chipFg"
    )

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(shape)
            .background(bg)
            .border(
                width = 1.dp,
                color = if (selected) activeContainer else palette.hairline,
                shape = shape
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = palette.primaryText),
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                letterSpacing = 0.6.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Subtle tactile spring press-scale modifier for physical button feel at 120fps.
 */
fun Modifier.tactilePressScale(
    pressedScale: Float = 0.96f,
    interactionSource: MutableInteractionSource
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 620f),
        label = "tactilePressScale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
