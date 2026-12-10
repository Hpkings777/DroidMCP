package com.droidmcp.agent.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.LiquidAmber
import com.example.ui.theme.LiquidBlue
import com.example.ui.theme.LiquidCoral
import com.example.ui.theme.LiquidCyan
import com.example.ui.theme.LiquidEmerald
import com.example.ui.theme.LiquidIndigo
import com.example.ui.theme.LiquidMint
import com.example.ui.theme.LiquidTeal
import com.example.ui.theme.LiquidViolet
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

@Composable
fun LiquidAmbientBackdrop(
    orbMode: OrbMode,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val palette = LocalLiquidGlass.current

    val auraPrimary by animateColorAsState(
        targetValue = when (orbMode) {
            OrbMode.IDLE -> LiquidIndigo
            OrbMode.LOCAL_ACTIVE -> LiquidCyan
            OrbMode.TUNNEL_LIVE -> LiquidEmerald
            OrbMode.AGENT_ACTIVE -> LiquidAmber
        },
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 300f),
        label = "auraPrimary"
    )
    val auraSecondary by animateColorAsState(
        targetValue = when (orbMode) {
            OrbMode.IDLE -> LiquidViolet
            OrbMode.LOCAL_ACTIVE -> LiquidBlue
            OrbMode.TUNNEL_LIVE -> LiquidTeal
            OrbMode.AGENT_ACTIVE -> LiquidCoral
        },
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 300f),
        label = "auraSecondary"
    )

    val infinite = rememberInfiniteTransition(label = "auroraDrift")
    val drift by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 14_000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "driftPhase"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Lush Apple-style optical liquid-silk wallpaper layer
        Image(
            painter = painterResource(
                id = if (palette.isDark) {
                    R.drawable.img_liquid_aurora_dark_1796908117580
                } else {
                    R.drawable.img_liquid_aurora_light_1796908121817
                }
            ),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = if (palette.isDark) 0.72f else 0.88f,
            modifier = Modifier.fillMaxSize()
        )

        // Atmospheric readability scrim + live state-reactive radial glow
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Soft top/bottom vignette to guarantee crystal-clear header & pill bar legibility
            drawRect(
                brush = Brush.verticalGradient(
                    colors = if (palette.isDark) {
                        listOf(
                            Color(0xA6040711),
                            Color(0x52040711),
                            Color(0x78040711),
                            Color(0xCC040711)
                        )
                    } else {
                        listOf(
                            Color(0x55EEF5FF),
                            Color(0x28EEF5FF),
                            Color(0x45E5EFFC),
                            Color(0x88DCE9FA)
                        )
                    }
                )
            )

            // Reactive breathing status glow behind hero area
            val cx1 = w * (0.5f + 0.12f * cos(drift))
            val cy1 = h * (0.18f + 0.04f * sin(drift))
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        auraPrimary.copy(alpha = if (palette.isDark) 0.24f else 0.16f),
                        Color.Transparent
                    ),
                    center = Offset(cx1, cy1),
                    radius = w * 0.82f
                ),
                radius = w * 0.82f,
                center = Offset(cx1, cy1)
            )

            val cx2 = w * (0.2f - 0.08f * sin(drift))
            val cy2 = h * (0.72f + 0.05f * cos(drift))
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        auraSecondary.copy(alpha = if (palette.isDark) 0.18f else 0.12f),
                        Color.Transparent
                    ),
                    center = Offset(cx2, cy2),
                    radius = w * 0.72f
                ),
                radius = w * 0.72f,
                center = Offset(cx2, cy2)
            )
        }

        CompositionLocalProvider(LocalContentColor provides palette.primaryText) {
            content()
        }
    }
}

@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    accentBorder: Color? = null,
    contentPadding: Dp = 18.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalLiquidGlass.current
    val shape = RoundedCornerShape(cornerRadius)

    val surfaceBrush = Brush.verticalGradient(
        colors = listOf(palette.glassTop, palette.glassBottom)
    )
    val rimBrush = Brush.linearGradient(
        colors = listOf(
            accentBorder?.copy(alpha = 0.80f) ?: palette.rimHighlight,
            if (palette.isDark) Color(0x24FFFFFF) else Color(0x88FFFFFF),
            accentBorder?.copy(alpha = 0.35f) ?: palette.rimSecondary
        )
    )

    val clickableModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = ripple(bounded = true, color = accentBorder ?: palette.cyan),
            onClick = onClick
        )
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(surfaceBrush)
            .drawBehind {
                // Hydrated top specular glass reflection sheen (Apple VisionOS refractive edge)
                val sheenHeight = (size.height * 0.34f).coerceAtMost(72.dp.toPx())
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(palette.specularTop, Color.Transparent),
                        startY = 0f,
                        endY = sheenHeight
                    ),
                    size = Size(size.width, sheenHeight),
                    cornerRadius = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
                )
                // Optional subtle inner accent tint along the top rim
                if (accentBorder != null) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                accentBorder.copy(alpha = if (palette.isDark) 0.14f else 0.10f),
                                Color.Transparent
                            ),
                            startY = 0f,
                            endY = sheenHeight * 1.4f
                        )
                    )
                }
            }
            .border(width = 1.dp, brush = rimBrush, shape = shape)
            .then(clickableModifier)
            .padding(contentPadding)
    ) {
        CompositionLocalProvider(LocalContentColor provides palette.primaryText) {
            content()
        }
    }
}

@Composable
fun LiquidStatusOrb(
    mode: OrbMode,
    size: Dp = 152.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val coreStart by animateColorAsState(
        targetValue = when (mode) {
            OrbMode.IDLE -> Color(0xFF6366F1)
            OrbMode.LOCAL_ACTIVE -> LiquidCyan
            OrbMode.TUNNEL_LIVE -> LiquidMint
            OrbMode.AGENT_ACTIVE -> LiquidAmber
        },
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 350f),
        label = "orbCoreStart"
    )
    val coreEnd by animateColorAsState(
        targetValue = when (mode) {
            OrbMode.IDLE -> Color(0xFF1E293B)
            OrbMode.LOCAL_ACTIVE -> Color(0xFF1D4ED8)
            OrbMode.TUNNEL_LIVE -> Color(0xFF047857)
            OrbMode.AGENT_ACTIVE -> Color(0xFFE11D48)
        },
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 350f),
        label = "orbCoreEnd"
    )
    val scaleTarget = when (mode) {
        OrbMode.IDLE -> 0.95f
        OrbMode.LOCAL_ACTIVE -> 1.01f
        OrbMode.TUNNEL_LIVE -> 1.04f
        OrbMode.AGENT_ACTIVE -> 1.07f
    }
    val springScale by animateFloatAsState(
        targetValue = scaleTarget,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 350f),
        label = "orbSpringScale"
    )

    val infinite = rememberInfiniteTransition(label = "orbPulse")
    val breath by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (mode == OrbMode.AGENT_ACTIVE) 950 else 2_400,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orbBreath"
    )
    val orbitAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7_500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbitAngle"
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
                indication = ripple(bounded = false, radius = size / 2, color = coreStart),
                onClick = onClick
            )
            .testTag("liquid_status_orb"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val baseRadius = (this.size.minDimension / 2f) * 0.66f * springScale
            val pulseRadius = baseRadius * (1.0f + 0.045f * breath)

            // Outer translucent glowing caustic aura
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreStart.copy(alpha = 0.45f + 0.16f * breath),
                        coreEnd.copy(alpha = 0.14f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = this.size.minDimension / 2f
                ),
                radius = this.size.minDimension / 2f,
                center = center
            )

            // Outer frosted orbital ring track
            val ringRadius = pulseRadius * 1.18f
            drawCircle(
                color = Color.White.copy(alpha = 0.16f),
                radius = ringRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )

            // Rotating luminous orbital arc
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        Color.Transparent,
                        coreStart.copy(alpha = 0.85f),
                        Color.White.copy(alpha = 0.95f),
                        coreStart.copy(alpha = 0.50f),
                        Color.Transparent
                    ),
                    center = center
                ),
                startAngle = orbitAngle,
                sweepAngle = 210f,
                useCenter = false,
                topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                size = Size(ringRadius * 2, ringRadius * 2),
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            )

            // Deep jewel crystal sphere body
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.70f),
                        coreStart,
                        coreEnd
                    ),
                    center = Offset(center.x - pulseRadius * 0.28f, center.y - pulseRadius * 0.30f),
                    radius = pulseRadius * 1.38f
                ),
                radius = pulseRadius,
                center = center
            )

            // Bottom internal caustic bounce glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreStart.copy(alpha = 0.72f),
                        Color.Transparent
                    ),
                    center = Offset(center.x + pulseRadius * 0.22f, center.y + pulseRadius * 0.36f),
                    radius = pulseRadius * 0.55f
                ),
                radius = pulseRadius * 0.55f,
                center = Offset(center.x + pulseRadius * 0.22f, center.y + pulseRadius * 0.36f)
            )

            // Glossy top-left specular crescent highlight
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.78f),
                        Color.White.copy(alpha = 0.0f)
                    ),
                    center = Offset(center.x - pulseRadius * 0.30f, center.y - pulseRadius * 0.34f),
                    radius = pulseRadius * 0.44f
                ),
                radius = pulseRadius * 0.44f,
                center = Offset(center.x - pulseRadius * 0.30f, center.y - pulseRadius * 0.34f)
            )

            // Crisp specular glass rim
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.90f),
                        Color.White.copy(alpha = 0.16f),
                        coreStart.copy(alpha = 0.70f)
                    )
                ),
                radius = pulseRadius,
                center = center,
                style = Stroke(width = 1.8.dp.toPx())
            )
        }

        // Crisp luminous icon centered inside the glass orb
        Icon(
            imageVector = centerIcon,
            contentDescription = "Toggle MCP Server",
            tint = Color.White,
            modifier = Modifier.size(34.dp)
        )
    }
}

data class NavTabItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0
)

@Composable
fun LiquidGlassBottomPillBar(
    tabs: List<NavTabItem>,
    selectedRoute: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    val shape = RoundedCornerShape(28.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(palette.pillBackground)
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(palette.rimHighlight, palette.rimSecondary)
                    ),
                    shape = shape
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { tab ->
                val selected = tab.route == selectedRoute
                val activeBg by animateColorAsState(
                    targetValue = if (selected) {
                        palette.cyan.copy(alpha = if (palette.isDark) 0.24f else 0.16f)
                    } else {
                        Color.Transparent
                    },
                    animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
                    label = "tabBg"
                )
                val activeBorder by animateColorAsState(
                    targetValue = if (selected) {
                        palette.cyan.copy(alpha = if (palette.isDark) 0.65f else 0.45f)
                    } else {
                        Color.Transparent
                    },
                    label = "tabBorder"
                )
                val tintColor by animateColorAsState(
                    targetValue = if (selected) palette.cyan else palette.mutedText,
                    label = "tabTint"
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(22.dp))
                        .background(activeBg)
                        .border(1.dp, activeBorder, RoundedCornerShape(22.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(bounded = true, color = palette.cyan),
                            onClick = { onSelect(tab.route) }
                        )
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                        .testTag("nav_tab_${tab.route}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = tintColor,
                        modifier = Modifier.size(21.dp)
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelMedium.copy(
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

@Composable
fun StatusBadgePill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = if (palette.isDark) 0.22f else 0.14f))
            .border(1.dp, color.copy(alpha = if (palette.isDark) 0.58f else 0.45f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = color,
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
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = palette.primaryText
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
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
fun liquidSwitchColors(accent: Color = LocalLiquidGlass.current.cyan): SwitchColors {
    val palette = LocalLiquidGlass.current
    return SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = accent,
        checkedBorderColor = accent,
        uncheckedThumbColor = if (palette.isDark) Color(0xFFCBD5E1) else Color(0xFF64748B),
        uncheckedTrackColor = if (palette.isDark) Color(0xFF1E293B) else Color(0xFFE2E8F0),
        uncheckedBorderColor = if (palette.isDark) Color(0xFF475569) else Color(0xFF94A3B8)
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
        focusedBorderColor = palette.cyan,
        unfocusedBorderColor = palette.divider,
        focusedLabelColor = palette.cyan,
        unfocusedLabelColor = palette.mutedText,
        focusedPlaceholderColor = palette.mutedText.copy(alpha = 0.7f),
        unfocusedPlaceholderColor = palette.mutedText.copy(alpha = 0.7f),
        focusedLeadingIconColor = palette.cyan,
        unfocusedLeadingIconColor = palette.mutedText,
        cursorColor = palette.cyan
    )
}
