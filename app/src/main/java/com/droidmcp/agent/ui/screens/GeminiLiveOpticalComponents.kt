package com.droidmcp.agent.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.live.LiveSessionStatus
import com.droidmcp.agent.ui.theme.tactilePressScale
import com.example.ui.theme.JetBrainsMonoFamily
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val GeminiBlue = Color(0xFF4F8BFF)
internal val GeminiCyan = Color(0xFF22D3EE)
internal val GeminiViolet = Color(0xFF9B7BFF)
internal val GeminiMagenta = Color(0xFFF472B6)
internal val GeminiEmerald = Color(0xFF34D399)
internal val GeminiAmber = Color(0xFFFBBF24)
internal val GeminiCrimson = Color(0xFFFF4D5E)
internal val LiveObsidianBase = Color(0xFF05070D)
internal val LiveObsidianDeep = Color(0xFF0A0F1D)

/**
 * Translucent optical-glass lens button with layered light-bend refraction:
 *  - Soft outer prismatic dispersion glow
 *  - Convex radial translucent glass body
 *  - Bottom-right internal caustic light focus (simulates light bending through glass)
 *  - Curved top-left specular meniscus highlight arc
 *  - Dual-tone Fresnel rim with subtle cyan/violet chromatic dispersion
 *  - Tactile spring press scale & haptic click
 */
@Composable
fun OpticalGlassLensButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    size: Dp = 56.dp,
    iconSize: Dp = 22.dp,
    tintColor: Color = Color.White,
    accentColor: Color = GeminiCyan,
    active: Boolean = false,
    enabled: Boolean = true,
    testTag: String? = null
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val animatedAccent by animateColorAsState(
        targetValue = if (active) accentColor else Color.White,
        animationSpec = tween(220),
        label = "glassAccent"
    )
    val animatedGlowAlpha by animateFloatAsState(
        targetValue = when {
            !enabled -> 0.04f
            active -> 0.34f
            else -> 0.14f
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "glassGlowAlpha"
    )
    val contentAlpha = if (enabled) 1f else 0.38f

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .tactilePressScale(pressedScale = 0.90f, interactionSource = interaction)
                .minimumInteractiveComponentSize()
                .size(size)
                .drawWithCache {
                    val radius = this.size.minDimension / 2f
                    val center = Offset(this.size.width / 2f, this.size.height / 2f)

                    // Outer chromatic refraction halo (cyan left, violet right)
                    val outerHalo = Brush.radialGradient(
                        colors = listOf(
                            animatedAccent.copy(alpha = animatedGlowAlpha),
                            GeminiViolet.copy(alpha = animatedGlowAlpha * 0.42f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = radius * 1.42f
                    )

                    // Convex glass body fill (brighter top-left refraction, deep crystal center)
                    val glassBody = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (active) 0.24f else 0.14f),
                            animatedAccent.copy(alpha = if (active) 0.22f else 0.06f),
                            Color(0xFF0A101E).copy(alpha = if (active) 0.50f else 0.62f)
                        ),
                        center = Offset(this.size.width * 0.30f, this.size.height * 0.24f),
                        radius = radius * 1.38f
                    )

                    // Internal caustic light bend at bottom-right inner wall
                    val causticBounce = Brush.radialGradient(
                        colors = listOf(
                            animatedAccent.copy(alpha = if (active) 0.44f else 0.20f),
                            Color.White.copy(alpha = if (active) 0.18f else 0.08f),
                            Color.Transparent
                        ),
                        center = Offset(this.size.width * 0.72f, this.size.height * 0.80f),
                        radius = radius * 0.68f
                    )

                    // Prismatic Fresnel rim gradient (specular white -> cyan -> violet -> soft white)
                    val fresnelRim = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (active) 0.82f else 0.56f),
                            GeminiCyan.copy(alpha = if (active) 0.62f else 0.26f),
                            GeminiViolet.copy(alpha = if (active) 0.48f else 0.20f),
                            Color.White.copy(alpha = if (active) 0.44f else 0.28f)
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(this.size.width, this.size.height)
                    )

                    // Top-left meniscus highlight brush
                    val meniscusBrush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (active) 0.72f else 0.48f),
                            Color.White.copy(alpha = 0.06f)
                        ),
                        start = Offset(this.size.width * 0.15f, this.size.height * 0.06f),
                        end = Offset(this.size.width * 0.68f, this.size.height * 0.48f)
                    )

                    val strokePx = 1.25.dp.toPx()
                    val innerBevelPx = 0.75.dp.toPx()
                    val arcInset = 4.dp.toPx()

                    onDrawBehind {
                        // 1. Soft atmospheric optical glow
                        drawCircle(
                            brush = outerHalo,
                            radius = radius * 1.38f,
                            center = center
                        )
                        // 2. Translucent curved lens body
                        drawCircle(
                            brush = glassBody,
                            radius = radius,
                            center = center
                        )
                        // 3. Refracted caustic light pool on opposite inner wall
                        drawCircle(
                            brush = causticBounce,
                            radius = radius * 0.92f,
                            center = center
                        )
                        // 4. Inner depth shadow bevel for physical glass thickness
                        drawCircle(
                            color = Color.Black.copy(alpha = 0.34f),
                            radius = radius - strokePx * 1.4f,
                            center = center,
                            style = Stroke(width = innerBevelPx)
                        )
                        // 5. Curved specular meniscus arc (glass refraction lip)
                        drawArc(
                            brush = meniscusBrush,
                            startAngle = 202f,
                            sweepAngle = 104f,
                            useCenter = false,
                            topLeft = Offset(arcInset, arcInset),
                            size = Size(this.size.width - arcInset * 2f, this.size.height - arcInset * 2f),
                            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                        )
                        // 6. Prismatic Fresnel glass outer edge
                        drawCircle(
                            brush = fresnelRim,
                            radius = radius - strokePx / 2f,
                            center = center,
                            style = Stroke(width = strokePx)
                        )
                    }
                }
                .clip(CircleShape)
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
                .semantics { this.contentDescription = contentDescription }
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    interactionSource = interaction,
                    indication = ripple(bounded = true, color = animatedAccent),
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tintColor.copy(alpha = contentAlpha),
                modifier = Modifier.size(iconSize)
            )
        }

        if (!label.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.4.sp
                ),
                color = Color.White.copy(alpha = if (active) 0.92f else 0.58f),
                maxLines = 1
            )
        }
    }
}

/**
 * Translucent optical-glass pill button (for compact actions like Interrupt, Fetch Models, Quick Prompts).
 */
@Composable
fun OpticalGlassPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    accentColor: Color = GeminiCyan,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    testTag: String? = null
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val shape = remember { RoundedCornerShape(999.dp) }

    Box(
        modifier = modifier
            .tactilePressScale(0.95f, interaction)
            .minimumInteractiveComponentSize()
            .drawWithCache {
                val corner = CornerRadius(this.size.height / 2f, this.size.height / 2f)
                val fill = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (highlighted) 0.22f else 0.12f),
                        accentColor.copy(alpha = if (highlighted) 0.24f else 0.08f),
                        Color(0xFF0A101E).copy(alpha = 0.58f)
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(this.size.width, this.size.height)
                )
                val caustic = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = if (highlighted) 0.36f else 0.16f),
                        Color.Transparent
                    ),
                    center = Offset(this.size.width * 0.78f, this.size.height * 0.92f),
                    radius = this.size.width * 0.48f
                )
                val rim = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (highlighted) 0.78f else 0.48f),
                        accentColor.copy(alpha = if (highlighted) 0.56f else 0.24f),
                        GeminiViolet.copy(alpha = 0.24f),
                        Color.White.copy(alpha = 0.32f)
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(this.size.width, this.size.height)
                )
                val strokePx = 1.1.dp.toPx()

                onDrawBehind {
                    drawRoundRect(brush = fill, cornerRadius = corner)
                    drawRoundRect(brush = caustic, cornerRadius = corner)
                    // Specular upper refraction sheen
                    drawLine(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = if (highlighted) 0.62f else 0.38f),
                                Color.Transparent
                            )
                        ),
                        start = Offset(this.size.height * 0.4f, strokePx * 1.2f),
                        end = Offset(this.size.width - this.size.height * 0.4f, strokePx * 1.2f),
                        strokeWidth = 1.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawRoundRect(
                        brush = rim,
                        cornerRadius = corner,
                        style = Stroke(width = strokePx)
                    )
                }
            }
            .clip(shape)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interaction,
                indication = ripple(bounded = true, color = accentColor),
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            )
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (highlighted) accentColor else Color.White.copy(alpha = if (enabled) 0.90f else 0.40f),
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.4.sp
                ),
                color = Color.White.copy(alpha = if (enabled) 0.94f else 0.42f),
                maxLines = 1
            )
        }
    }
}

/**
 * Translucent optical-glass container card with top refraction edge and Fresnel rim.
 */
@Composable
fun OpticalGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    accentColor: Color = GeminiCyan,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    Box(
        modifier = modifier
            .drawWithCache {
                val radiusPx = cornerRadius.toPx()
                val cr = CornerRadius(radiusPx, radiusPx)
                val body = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF151C2E).copy(alpha = 0.74f),
                        Color(0xFF0A0F1C).copy(alpha = 0.84f)
                    )
                )
                val innerRefract = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.14f),
                        Color.Transparent
                    ),
                    center = Offset(this.size.width * 0.18f, 0f),
                    radius = this.size.maxDimension * 0.75f
                )
                val rim = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.36f),
                        accentColor.copy(alpha = 0.24f),
                        GeminiViolet.copy(alpha = 0.18f),
                        Color.White.copy(alpha = 0.16f)
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(this.size.width, this.size.height)
                )
                val strokePx = 1.dp.toPx()

                onDrawBehind {
                    drawRoundRect(brush = body, cornerRadius = cr)
                    drawRoundRect(brush = innerRefract, cornerRadius = cr)
                    drawLine(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.44f),
                                Color.Transparent
                            )
                        ),
                        start = Offset(radiusPx, strokePx),
                        end = Offset(this.size.width - radiusPx, strokePx),
                        strokeWidth = 1.1.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawRoundRect(
                        brush = rim,
                        cornerRadius = cr,
                        style = Stroke(width = strokePx)
                    )
                }
            }
            .clip(shape),
        content = content
    )
}

/**
 * Gemini Live-inspired fluid luminous orb driven by real-time mic & speaker audio RMS levels.
 */
@Composable
fun GeminiLiveFluidOrb(
    status: LiveSessionStatus,
    inputLevel: Float,
    outputLevel: Float,
    activeToolName: String?,
    size: Dp,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "geminiLiveOrb")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbPhase"
    )
    val breathe by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orbBreathe"
    )

    val rawEnergy = when (status) {
        LiveSessionStatus.SPEAKING -> (0.28f + outputLevel * 0.95f).coerceIn(0.22f, 1f)
        LiveSessionStatus.LISTENING -> (0.14f + inputLevel * 0.90f).coerceIn(0.10f, 1f)
        LiveSessionStatus.EXECUTING_TOOL -> 0.56f
        LiveSessionStatus.CONNECTING -> 0.42f
        LiveSessionStatus.PAUSED -> 0.08f
        LiveSessionStatus.ERROR -> 0.20f
        LiveSessionStatus.IDLE -> 0.06f
    }
    val smoothEnergy by animateFloatAsState(
        targetValue = rawEnergy,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "orbEnergy"
    )

    val primaryColor by animateColorAsState(
        targetValue = when (status) {
            LiveSessionStatus.SPEAKING -> GeminiCyan
            LiveSessionStatus.LISTENING -> GeminiBlue
            LiveSessionStatus.EXECUTING_TOOL -> GeminiEmerald
            LiveSessionStatus.CONNECTING -> GeminiViolet
            LiveSessionStatus.PAUSED -> GeminiAmber
            LiveSessionStatus.ERROR -> GeminiCrimson
            LiveSessionStatus.IDLE -> GeminiBlue.copy(alpha = 0.78f)
        },
        animationSpec = tween(320),
        label = "orbPrimaryColor"
    )
    val secondaryColor by animateColorAsState(
        targetValue = when (status) {
            LiveSessionStatus.SPEAKING -> GeminiMagenta
            LiveSessionStatus.LISTENING -> GeminiCyan
            LiveSessionStatus.EXECUTING_TOOL -> GeminiCyan
            LiveSessionStatus.CONNECTING -> GeminiCyan
            LiveSessionStatus.PAUSED -> GeminiViolet
            LiveSessionStatus.ERROR -> GeminiAmber
            LiveSessionStatus.IDLE -> GeminiViolet
        },
        animationSpec = tween(320),
        label = "orbSecondaryColor"
    )

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val baseRadius = (minOf(w, h) * 0.30f) * (1f + smoothEnergy * 0.16f + breathe * 0.03f)

            // 1. Wide ambient spectral aurora bloom
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = 0.36f + smoothEnergy * 0.24f),
                        secondaryColor.copy(alpha = 0.18f + smoothEnergy * 0.12f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = minOf(w, h) * (0.46f + smoothEnergy * 0.08f)
                ),
                radius = minOf(w, h) * 0.50f,
                center = Offset(cx, cy)
            )

            // 2. Dual harmonic organic wave rings (Gemini Live audio-reactive wave)
            val ringCount = 2
            val segments = 64
            for (rIdx in 0 until ringCount) {
                val path = Path()
                val ringOffset = if (rIdx == 0) 0f else (PI / 2.2).toFloat()
                val amp = baseRadius * (0.045f + smoothEnergy * (if (rIdx == 0) 0.15f else 0.11f))
                val ringBase = baseRadius * (1.06f + rIdx * 0.14f)
                for (i in 0..segments) {
                    val theta = (i.toFloat() / segments.toFloat()) * (2.0 * PI).toFloat()
                    val harmonic = sin(theta * 3f + phase * (if (rIdx == 0) 1.6f else -1.2f) + ringOffset) * 0.62f +
                        cos(theta * 5f - phase * 2.1f) * 0.38f
                    val r = ringBase + harmonic * amp
                    val px = cx + cos(theta) * r
                    val py = cy + sin(theta) * r
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                drawPath(
                    path = path,
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            primaryColor.copy(alpha = if (rIdx == 0) 0.78f else 0.42f),
                            secondaryColor.copy(alpha = if (rIdx == 0) 0.70f else 0.36f),
                            GeminiViolet.copy(alpha = if (rIdx == 0) 0.62f else 0.30f),
                            primaryColor.copy(alpha = if (rIdx == 0) 0.78f else 0.42f)
                        ),
                        center = Offset(cx, cy)
                    ),
                    style = Stroke(width = if (rIdx == 0) 2.2.dp.toPx() else 1.4.dp.toPx())
                )
            }

            // 3. Tool-execution or connecting precision orbital arc
            if (status == LiveSessionStatus.EXECUTING_TOOL || status == LiveSessionStatus.CONNECTING) {
                val orbitR = baseRadius * 1.36f
                val startDeg = Math.toDegrees(phase.toDouble()).toFloat() * 2.2f
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(Color.Transparent, primaryColor, Color.White, Color.Transparent),
                        center = Offset(cx, cy)
                    ),
                    startAngle = startDeg,
                    sweepAngle = 128f,
                    useCenter = false,
                    topLeft = Offset(cx - orbitR, cy - orbitR),
                    size = Size(orbitR * 2f, orbitR * 2f),
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // 4. Translucent crystal sphere core
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.85f),
                        primaryColor.copy(alpha = 0.82f),
                        secondaryColor.copy(alpha = 0.66f),
                        Color(0xFF0A1020).copy(alpha = 0.78f)
                    ),
                    center = Offset(cx - baseRadius * 0.24f, cy - baseRadius * 0.24f),
                    radius = baseRadius * 1.35f
                ),
                radius = baseRadius,
                center = Offset(cx, cy)
            )

            // 5. Glass meniscus specular highlight arc over the sphere
            val arcRect = Rect(
                left = cx - baseRadius * 0.84f,
                top = cy - baseRadius * 0.84f,
                right = cx + baseRadius * 0.84f,
                bottom = cy + baseRadius * 0.84f
            )
            drawArc(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.82f),
                        Color.White.copy(alpha = 0.05f)
                    ),
                    start = Offset(arcRect.left, arcRect.top),
                    end = Offset(cx, cy)
                ),
                startAngle = 205f,
                sweepAngle = 92f,
                useCenter = false,
                topLeft = arcRect.topLeft,
                size = arcRect.size,
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
            )

            // 6. Real-time 5-bar voice equalizer inside orb when Listening or Speaking
            if (status == LiveSessionStatus.LISTENING || status == LiveSessionStatus.SPEAKING) {
                val barCount = 5
                val barSpacing = baseRadius * 0.22f
                val totalWidth = (barCount - 1) * barSpacing
                val barWidth = (baseRadius * 0.10f).coerceAtLeast(3.dp.toPx())
                for (i in 0 until barCount) {
                    val distFromCenter = kotlin.math.abs(i - 2)
                    val envelope = 1f - distFromCenter * 0.22f
                    val wave = (sin(phase * 3.2f + i * 1.15f) * 0.5f + 0.5f)
                    val barHeight = (baseRadius * (0.18f + (smoothEnergy * 0.78f + wave * 0.22f) * envelope))
                        .coerceIn(barWidth, baseRadius * 0.92f)
                    val bx = cx - totalWidth / 2f + i * barSpacing
                    drawLine(
                        color = Color.White.copy(alpha = 0.94f),
                        start = Offset(bx, cy - barHeight / 2f),
                        end = Offset(bx, cy + barHeight / 2f),
                        strokeWidth = barWidth,
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        // Subtle tool caption beneath core when executing a tool
        if (status == LiveSessionStatus.EXECUTING_TOOL && !activeToolName.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
            ) {
                Text(
                    text = activeToolName,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    ),
                    color = GeminiEmerald
                )
            }
        }
    }
}
