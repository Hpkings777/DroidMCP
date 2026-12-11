package com.droidmcp.agent.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.mcp.QrMatrix
import com.example.ui.theme.DotoDisplayFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class OrbMode {
    IDLE,
    LOCAL_ACTIVE,
    TUNNEL_LIVE,
    AGENT_ACTIVE
}

/**
 * 120fps Tactile Minimal Backdrop:
 * Pure OLED black / warm hardware chalk canvas with a static cached micro dot-grid.
 * Zero wallpaper decoding, zero infinite per-frame Canvas allocations.
 */
@Composable
fun LiquidAmbientBackdrop(
    orbMode: OrbMode,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val palette = LocalLiquidGlass.current
    val bgColor = MaterialTheme.colorScheme.background
    val dotColor = palette.dotGridColor

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
            .drawWithCache {
                val spacingPx = 22.dp.toPx()
                val radiusPx = 0.85.dp.toPx()
                val cols = (size.width / spacingPx).toInt() + 1
                val rows = (size.height / spacingPx).toInt() + 1
                val points = ArrayList<Offset>(cols * rows)
                var y = spacingPx * 0.5f
                while (y < size.height) {
                    var x = spacingPx * 0.5f
                    while (x < size.width) {
                        points.add(Offset(x, y))
                        x += spacingPx
                    }
                    y += spacingPx
                }
                onDrawBehind {
                    for (i in 0 until points.size) {
                        drawCircle(
                            color = dotColor,
                            radius = radiusPx,
                            center = points[i]
                        )
                    }
                }
            }
    ) {
        CompositionLocalProvider(LocalContentColor provides palette.primaryText) {
            content()
        }
    }
}

/**
 * Tactile Minimal Architectural Surface Card:
 * Matte obsidian/chalk surface, crisp 1dp hairline border, optional razor-thin accent rule.
 * Uses drawWithCache for zero per-frame allocations at 120fps.
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 18.dp,
    accentBorder: Color? = null,
    contentPadding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalLiquidGlass.current
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val borderColor = accentBorder?.copy(alpha = if (palette.isDark) 0.55f else 0.45f) ?: palette.hairline

    val clickableModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = ripple(bounded = true, color = accentBorder ?: palette.primaryText),
            onClick = onClick
        )
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.glassTop)
            .drawWithCache {
                val barHeightPx = 2.dp.toPx()
                val insetPx = 18.dp.toPx()
                onDrawBehind {
                    if (accentBorder != null && size.width > insetPx * 2f) {
                        drawRect(
                            color = accentBorder.copy(alpha = if (palette.isDark) 0.85f else 0.78f),
                            topLeft = Offset(insetPx, 0f),
                            size = Size(size.width - insetPx * 2f, barHeightPx)
                        )
                    }
                }
            }
            .border(width = 1.dp, color = borderColor, shape = shape)
            .then(clickableModifier)
            .padding(contentPadding)
    ) {
        CompositionLocalProvider(LocalContentColor provides palette.primaryText) {
            content()
        }
    }
}

/**
 * Tactile Minimal Hardware Dial (replaces legacy glossy 2000s sphere):
 * Precision dot-matrix perimeter ring + matte mechanical power button with crisp status LED.
 * Zero infinite animations -> zero GPU overhead when resting.
 */
@Composable
fun LiquidStatusOrb(
    mode: OrbMode,
    size: Dp = 128.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    val haptics = LocalHapticFeedback.current
    val isLive = mode != OrbMode.IDLE

    val ringLedColor by animateColorAsState(
        targetValue = when (mode) {
            OrbMode.IDLE -> palette.slate
            OrbMode.LOCAL_ACTIVE -> palette.emerald
            OrbMode.TUNNEL_LIVE -> palette.emerald
            OrbMode.AGENT_ACTIVE -> palette.activeCyan
        },
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
        label = "dialLed"
    )
    val coreFill by animateColorAsState(
        targetValue = when (mode) {
            OrbMode.IDLE -> palette.surfaceElevated
            OrbMode.LOCAL_ACTIVE -> palette.invertedSurface
            OrbMode.TUNNEL_LIVE -> palette.invertedSurface
            OrbMode.AGENT_ACTIVE -> palette.activeCyan
        },
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
        label = "dialCoreFill"
    )
    val iconTint by animateColorAsState(
        targetValue = when (mode) {
            OrbMode.IDLE -> palette.mutedText
            OrbMode.LOCAL_ACTIVE -> palette.invertedText
            OrbMode.TUNNEL_LIVE -> palette.invertedText
            OrbMode.AGENT_ACTIVE -> Color(0xFF04131D)
        },
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
        label = "dialIconTint"
    )
    val activeArcFraction by animateFloatAsState(
        targetValue = when (mode) {
            OrbMode.IDLE -> 0.18f
            OrbMode.LOCAL_ACTIVE -> 0.72f
            OrbMode.TUNNEL_LIVE -> 1.0f
            OrbMode.AGENT_ACTIVE -> 1.0f
        },
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessLow),
        label = "dialDots"
    )

    val centerIcon = when (mode) {
        OrbMode.IDLE -> Icons.Default.PowerSettingsNew
        OrbMode.LOCAL_ACTIVE -> Icons.Default.WifiTethering
        OrbMode.TUNNEL_LIVE -> Icons.Default.CloudDone
        OrbMode.AGENT_ACTIVE -> Icons.Default.SmartToy
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = size / 2, color = ringLedColor),
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClick()
                }
            )
            .testTag("liquid_status_orb"),
        contentAlignment = Alignment.Center
    ) {
        val inactiveDotColor = palette.hairline
        val strokeColor = if (isLive) ringLedColor.copy(alpha = 0.65f) else palette.hairline

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val dotCount = 24
                    val center = Offset(this.size.width / 2f, this.size.height / 2f)
                    val outerRadius = this.size.minDimension / 2f - 5.dp.toPx()
                    val dotRadius = 1.9.dp.toPx()
                    val innerDiscRadius = this.size.minDimension * 0.34f
                    val ringRadius = innerDiscRadius + 5.dp.toPx()
                    val dotOffsets = Array(dotCount) { i ->
                        val angleRad = (-90.0 + (360.0 / dotCount) * i) * (PI / 180.0)
                        Offset(
                            x = center.x + (outerRadius * cos(angleRad)).toFloat(),
                            y = center.y + (outerRadius * sin(angleRad)).toFloat()
                        )
                    }
                    onDrawBehind {
                        val litDots = (dotCount * activeArcFraction).toInt().coerceIn(0, dotCount)
                        for (i in 0 until dotCount) {
                            drawCircle(
                                color = if (i < litDots && isLive) ringLedColor else inactiveDotColor,
                                radius = dotRadius,
                                center = dotOffsets[i]
                            )
                        }
                        drawCircle(
                            color = strokeColor,
                            radius = ringRadius,
                            center = center,
                            style = Stroke(width = 1.dp.toPx())
                        )
                        drawCircle(
                            color = coreFill,
                            radius = innerDiscRadius,
                            center = center
                        )
                    }
                }
        )

        Icon(
            imageVector = centerIcon,
            contentDescription = "Toggle MCP Server",
            tint = iconTint,
            modifier = Modifier.size((size.value * 0.25f).coerceIn(22f, 30f).dp)
        )
    }
}

@Immutable
data class NavTabItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0
)

/**
 * Tactile Minimal Floating Hardware Dock:
 * Slim floating pill with bottom scrim separation, spring-sliding active indicator,
 * crisp monochrome inverted contrast, and proper navigation bar insets.
 */
@Composable
fun LiquidGlassBottomPillBar(
    tabs: List<NavTabItem>,
    selectedRoute: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    val haptics = LocalHapticFeedback.current
    val bgCanvas = MaterialTheme.colorScheme.background
    val outerShape = remember { RoundedCornerShape(22.dp) }
    val tabShape = remember { RoundedCornerShape(17.dp) }
    val selectedIndex = remember(tabs, selectedRoute) {
        tabs.indexOfFirst { it.route == selectedRoute }.coerceAtLeast(0)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        bgCanvas.copy(alpha = 0.72f),
                        bgCanvas.copy(alpha = 0.96f)
                    )
                )
            )
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .clip(outerShape)
                .background(palette.pillBackground)
                .border(width = 1.dp, color = palette.hairline, shape = outerShape)
                .padding(4.dp)
        ) {
            val count = tabs.size.coerceAtLeast(1)
            val tabWidth = maxWidth / count
            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * selectedIndex,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 520f),
                label = "dockActivePillX"
            )

            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(tabWidth)
                    .height(48.dp)
                    .clip(tabShape)
                    .background(palette.invertedSurface)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    val selected = tab.route == selectedRoute
                    val tintColor by animateColorAsState(
                        targetValue = if (selected) palette.invertedText else palette.mutedText,
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 520f),
                        label = "tabTint"
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(tabShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    if (!selected) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelect(tab.route)
                                    }
                                }
                            )
                            .testTag("nav_tab_${tab.route}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = tintColor,
                                modifier = Modifier.size(18.dp)
                            )
                            if (tab.badgeCount > 0 && !selected) {
                                Box(
                                    modifier = Modifier
                                        .offset(x = 5.dp, y = (-2).dp)
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(palette.amber)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = tab.label.uppercase(),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.sp,
                                letterSpacing = 0.6.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = tintColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun StatusBadgePill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    val shape = remember { RoundedCornerShape(8.dp) }
    Row(
        modifier = modifier
            .clip(shape)
            .background(palette.surfaceElevated)
            .border(1.dp, color.copy(alpha = if (palette.isDark) 0.45f else 0.40f), shape)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                letterSpacing = 0.7.sp,
                fontWeight = FontWeight.Bold
            ),
            color = palette.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun LiquidSectionHeader(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val palette = LocalLiquidGlass.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    letterSpacing = 1.2.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = palette.primaryText
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun TactileMetricCell(
    value: String,
    label: String,
    valueColor: Color = LocalLiquidGlass.current.primaryText,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    val shape = remember { RoundedCornerShape(14.dp) }
    Column(
        modifier = modifier
            .clip(shape)
            .background(palette.surfaceElevated)
            .border(1.dp, palette.hairline, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = DotoDisplayFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                lineHeight = 24.sp
            ),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 9.5.sp,
                letterSpacing = 0.8.sp
            ),
            color = palette.mutedText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Razor-sharp QR code renderer using a pure white quiet-zone container and single-pass Canvas drawing.
 */
@Composable
fun QrCodeCanvas(
    matrix: QrMatrix,
    modifier: Modifier = Modifier
) {
    val shape = remember { RoundedCornerShape(16.dp) }
    Box(
        modifier = modifier
            .clip(shape)
            .background(Color.White)
            .border(1.dp, LocalLiquidGlass.current.hairline, shape)
            .padding(14.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
        ) {
            if (matrix.size <= 0) return@Canvas
            val cellSize = size.minDimension / matrix.size.toFloat()
            val offsetX = (size.width - cellSize * matrix.size) / 2f
            val offsetY = (size.height - cellSize * matrix.size) / 2f
            for (y in 0 until matrix.size) {
                for (x in 0 until matrix.size) {
                    if (matrix[x, y]) {
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(offsetX + x * cellSize, offsetY + y * cellSize),
                            size = Size(cellSize + 0.4f, cellSize + 0.4f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun liquidSwitchColors(accent: Color = LocalLiquidGlass.current.signalRed): SwitchColors {
    val palette = LocalLiquidGlass.current
    val checkedThumb = if (accent.luminance() > 0.55f) Color(0xFF09090B) else Color.White
    return SwitchDefaults.colors(
        checkedThumbColor = checkedThumb,
        checkedTrackColor = accent,
        checkedBorderColor = accent,
        uncheckedThumbColor = if (palette.isDark) Color(0xFF8E8E98) else Color(0xFF71717A),
        uncheckedTrackColor = if (palette.isDark) Color(0xFF18181D) else Color(0xFFE4E4DD),
        uncheckedBorderColor = palette.hairline
    )
}

@Composable
fun liquidTextFieldColors(): TextFieldColors {
    val palette = LocalLiquidGlass.current
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = palette.primaryText,
        unfocusedTextColor = palette.primaryText,
        focusedContainerColor = palette.inputSurface,
        unfocusedContainerColor = palette.inputSurface,
        focusedBorderColor = palette.primaryText,
        unfocusedBorderColor = palette.hairline,
        focusedLabelColor = palette.primaryText,
        unfocusedLabelColor = palette.mutedText,
        focusedPlaceholderColor = palette.mutedText.copy(alpha = 0.65f),
        unfocusedPlaceholderColor = palette.mutedText.copy(alpha = 0.65f),
        focusedLeadingIconColor = palette.primaryText,
        unfocusedLeadingIconColor = palette.mutedText,
        cursorColor = palette.signalRed
    )
}
