package com.droidmcp.agent.ui.screens

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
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
import kotlin.math.abs
import kotlin.math.sin

// Restrained, hardware-native dark glass palette (Apple iOS-26 inspired — zero neon halos)
internal val VoiceObsidianTop = Color(0xFF0C1017)
internal val VoiceObsidianBase = Color(0xFF07090D)
internal val VoiceObsidianBottom = Color(0xFF030406)
internal val VoiceSilverText = Color(0xFFF3F6FA)
internal val VoiceMutedText = Color(0x99D6DFEC)
internal val VoiceAccentBlue = Color(0xFF60A5FA)
internal val VoiceAccentTeal = Color(0xFF38D4C4)
internal val VoiceAccentMint = Color(0xFF34D399)
internal val VoiceAccentAmber = Color(0xFFF5B74F)
internal val VoiceAccentRed = Color(0xFFFF5A65)
internal val VoiceGlassDarkFill = Color(0xFF141923)

/**
 * AGSL (Android 13+ / API 33+) physical Liquid Glass refraction shader:
 * Computes a rounded-box Signed Distance Field (SDF), surface bevel normal, smooth Snell-like UV
 * refraction along the curved meniscus edge, subtle chromatic micro-dispersion strictly on the
 * rim, and a neutral top-left directional specular sheen.
 */
private const val LIQUID_GLASS_AGSL_SRC = """
    uniform shader content;
    uniform float2 resolution;
    uniform float cornerRadius;
    uniform float bezelWidth;
    uniform float refractionStrength;

    float sdRoundedBox(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + float2(r);
        return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
    }

    half4 main(float2 fragCoord) {
        float2 safeRes = max(resolution, float2(2.0));
        float2 halfSize = safeRes * 0.5;
        float r = clamp(cornerRadius, 1.0, min(halfSize.x, halfSize.y));
        float2 p = fragCoord - halfSize;

        float d = sdRoundedBox(p, halfSize, r);
        float bezel = max(bezelWidth, 2.0);

        // Smooth normal via finite difference inside the curved glass meniscus
        float eps = 1.5;
        float gx = sdRoundedBox(p + float2(eps, 0.0), halfSize, r) - sdRoundedBox(p - float2(eps, 0.0), halfSize, r);
        float gy = sdRoundedBox(p + float2(0.0, eps), halfSize, r) - sdRoundedBox(p - float2(0.0, eps), halfSize, r);
        float2 normal = normalize(float2(gx, gy) + float2(0.0001));

        // 0 in flat center, rises smoothly toward 1 along the curved meniscus edge
        float edgeMask = smoothstep(-bezel, 0.0, d);
        float refractCurve = edgeMask * edgeMask * refractionStrength;

        float2 baseUv = clamp(fragCoord - normal * refractCurve, float2(0.0), safeRes - float2(1.0));
        // Subtle optical dispersion strictly at the bevel rim (max ~1.1px)
        float2 disp = normal * (edgeMask * 1.1);
        half rCh = content.eval(clamp(baseUv + disp, float2(0.0), safeRes - float2(1.0))).r;
        half gCh = content.eval(baseUv).g;
        half bCh = content.eval(clamp(baseUv - disp, float2(0.0), safeRes - float2(1.0))).b;
        half4 refracted = half4(rCh, gCh, bCh, 1.0);

        // Gentle vibrancy boost behind glass so underlying gradients read with physical depth
        half luma = dot(refracted.rgb, half3(0.299, 0.587, 0.114));
        half3 vibrant = mix(half3(luma), refracted.rgb, 1.16);

        // Top-left directional specular meniscus highlight
        float specAlign = max(0.0, dot(normal, normalize(float2(-0.68, -0.73))));
        float rimSpec = pow(edgeMask, 2.4) * (0.06 + 0.14 * specAlign);

        half3 outRgb = clamp(vibrant + half3(rimSpec), half3(0.0), half3(1.0));
        return half4(outRgb, 1.0);
    }
"""

/**
 * Shared backdrop capture state for real AGSL Liquid Glass refraction inside [GeminiLiveScreen].
 */
@Stable
class LiquidGlassBackdropState(
    val graphicsLayer: GraphicsLayer
) {
    var rootOffsetInWindow by mutableStateOf(Offset.Zero)
        internal set
}

@Composable
fun rememberLiquidGlassBackdrop(): LiquidGlassBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { LiquidGlassBackdropState(layer) }
}

/**
 * Marks a background composable as the live refraction source sampled by foreground Liquid Glass
 * surfaces via [liquidGlassSurface].
 */
fun Modifier.liquidGlassBackdropSource(state: LiquidGlassBackdropState): Modifier =
    this
        .onGloballyPositioned { coords ->
            state.rootOffsetInWindow = coords.positionInWindow()
        }
        .drawWithContent {
            if (size.width > 1f && size.height > 1f) {
                state.graphicsLayer.record {
                    this@drawWithContent.drawContent()
                }
                drawLayer(state.graphicsLayer)
            } else {
                drawContent()
            }
        }

/**
 * Renders a real Android 13+ AGSL blurred & refracted Liquid Glass surface when [backdrop] is
 * provided, or a hardware-blur-ready translucent dark-glass surface when rendered inside a
 * `TYPE_APPLICATION_OVERLAY` window (where Android 12+ `FLAG_BLUR_BEHIND` blurs behind the window).
 *
 * Strictly guarded against <=1px layout/collapse frames so it can never throw during transitions.
 */
fun Modifier.liquidGlassSurface(
    cornerRadius: Dp,
    backdrop: LiquidGlassBackdropState? = null,
    tintColor: Color = VoiceGlassDarkFill,
    tintAlpha: Float = 0.56f,
    highlightAccent: Color? = null,
    highlightStrength: Float = 0.28f,
    blurRadiusDp: Dp = 18.dp,
    refractionDp: Dp = 9.dp
): Modifier = composed {
    val localGlassLayer = rememberGraphicsLayer()
    var itemOffsetInWindow by remember { mutableStateOf(Offset.Zero) }
    val runtimeShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(LIQUID_GLASS_AGSL_SRC) }.getOrNull()
        } else {
            null
        }
    }

    this
        .onGloballyPositioned { coords ->
            itemOffsetInWindow = coords.positionInWindow()
        }
        .drawWithContent {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) {
                drawContent()
                return@drawWithContent
            }

            val radiusPx = cornerRadius.toPx().coerceIn(0f, minOf(w, h) / 2f)
            val cr = CornerRadius(radiusPx, radiusPx)
            val clipShapePath = Path().apply {
                addRoundRect(RoundRect(0f, 0f, w, h, cr, cr))
            }

            // 1. Live refracted & blurred backdrop sampling (API 33+ AGSL RenderEffect)
            if (backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val relOffset = itemOffsetInWindow - backdrop.rootOffsetInWindow
                val blurPx = blurRadiusDp.toPx().coerceAtLeast(1f)
                val refractPx = refractionDp.toPx().coerceAtLeast(1f)
                val bezelPx = (minOf(w, h) * 0.24f).coerceIn(8f, 28f)

                val effect = runCatching {
                    val blurEffect = RenderEffect.createBlurEffect(
                        blurPx,
                        blurPx,
                        Shader.TileMode.CLAMP
                    )
                    if (runtimeShader != null) {
                        runtimeShader.setFloatUniform("resolution", w, h)
                        runtimeShader.setFloatUniform("cornerRadius", radiusPx.coerceAtLeast(1f))
                        runtimeShader.setFloatUniform("bezelWidth", bezelPx)
                        runtimeShader.setFloatUniform("refractionStrength", refractPx)
                        val lensEffect = RenderEffect.createRuntimeShaderEffect(runtimeShader, "content")
                        RenderEffect.createChainEffect(lensEffect, blurEffect).asComposeRenderEffect()
                    } else {
                        blurEffect.asComposeRenderEffect()
                    }
                }.getOrNull()

                if (effect != null) {
                    localGlassLayer.renderEffect = effect
                    localGlassLayer.record {
                        translate(left = -relOffset.x, top = -relOffset.y) {
                            drawLayer(backdrop.graphicsLayer)
                        }
                    }
                    clipPath(clipShapePath) {
                        drawLayer(localGlassLayer)
                    }
                }
            }

            // 2. Refined frosted glass body tint (subtle vertical depth gradient — zero neon wash)
            val topTint = tintColor.copy(alpha = (tintAlpha * 0.88f).coerceIn(0.08f, 0.94f))
            val bottomTint = tintColor.copy(alpha = (tintAlpha * 1.12f).coerceIn(0.12f, 0.96f))
            drawRoundRect(
                brush = Brush.verticalGradient(colors = listOf(topTint, bottomTint)),
                cornerRadius = cr
            )

            // Optional whisper of semantic tint when a control is active (never neon)
            if (highlightAccent != null) {
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            highlightAccent.copy(alpha = 0.16f),
                            highlightAccent.copy(alpha = 0.05f)
                        )
                    ),
                    cornerRadius = cr
                )
            }

            // 3. Top internal glass depth sheen (subtle white bounce along upper lip)
            val sheenBrush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = (highlightStrength * 0.32f).coerceIn(0.03f, 0.16f)),
                    Color.Transparent
                ),
                startY = 0f,
                endY = (h * 0.42f).coerceAtLeast(1f)
            )
            drawRoundRect(brush = sheenBrush, cornerRadius = cr)

            // 4. Crisp 1px directional specular rim (top-left bright white -> bottom-right subtle)
            val strokePx = 1.dp.toPx()
            val rimTopLeft = highlightAccent?.copy(alpha = (highlightStrength * 1.25f).coerceIn(0.22f, 0.56f))
                ?: Color.White.copy(alpha = highlightStrength.coerceIn(0.16f, 0.44f))
            val rimBrush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = (highlightStrength * 1.15f).coerceIn(0.18f, 0.48f)),
                    rimTopLeft.copy(alpha = (highlightStrength * 0.42f).coerceIn(0.06f, 0.24f)),
                    Color.White.copy(alpha = 0.06f),
                    Color.White.copy(alpha = (highlightStrength * 0.55f).coerceIn(0.08f, 0.22f))
                ),
                start = Offset(0f, 0f),
                end = Offset(w, h)
            )
            drawRoundRect(
                brush = rimBrush,
                topLeft = Offset(strokePx / 2f, strokePx / 2f),
                size = Size((w - strokePx).coerceAtLeast(1f), (h - strokePx).coerceAtLeast(1f)),
                cornerRadius = CornerRadius(
                    (radiusPx - strokePx / 2f).coerceAtLeast(0f),
                    (radiusPx - strokePx / 2f).coerceAtLeast(0f)
                ),
                style = Stroke(width = strokePx)
            )

            // 5. Foreground content
            drawContent()
        }
}

/**
 * Restrained, tactile Liquid Glass circular button with directional 1px specular rim and crisp icon.
 */
@Composable
fun LiquidGlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    size: Dp = 54.dp,
    iconSize: Dp = 21.dp,
    tintColor: Color = VoiceSilverText,
    accentColor: Color = VoiceAccentBlue,
    active: Boolean = false,
    enabled: Boolean = true,
    backdrop: LiquidGlassBackdropState? = null,
    hardwareBlurEnabled: Boolean = false,
    testTag: String? = null
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val animatedTint by animateColorAsState(
        targetValue = if (active) tintColor else tintColor.copy(alpha = 0.86f),
        animationSpec = tween(180),
        label = "glassBtnTint"
    )
    val contentAlpha = if (enabled) 1f else 0.36f
    val baseFillAlpha = when {
        backdrop != null -> if (active) 0.46f else 0.38f
        hardwareBlurEnabled -> if (active) 0.50f else 0.42f
        else -> if (active) 0.72f else 0.64f
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .tactilePressScale(pressedScale = 0.92f, interactionSource = interaction)
                .minimumInteractiveComponentSize()
                .size(size)
                .clip(CircleShape)
                .liquidGlassSurface(
                    cornerRadius = size / 2f,
                    backdrop = backdrop,
                    tintColor = VoiceGlassDarkFill,
                    tintAlpha = baseFillAlpha,
                    highlightAccent = if (active) accentColor else null,
                    highlightStrength = if (active) 0.38f else 0.24f,
                    blurRadiusDp = 16.dp,
                    refractionDp = 8.dp
                )
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
                .semantics { this.contentDescription = contentDescription }
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    interactionSource = interaction,
                    indication = ripple(bounded = true, color = Color.White.copy(alpha = 0.45f)),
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
                tint = animatedTint.copy(alpha = contentAlpha),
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
                    letterSpacing = 0.5.sp
                ),
                color = VoiceSilverText.copy(alpha = if (active) 0.92f else 0.56f),
                maxLines = 1
            )
        }
    }
}

/**
 * Restrained Liquid Glass capsule action button.
 */
@Composable
fun LiquidGlassPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    accentColor: Color = VoiceAccentBlue,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    backdrop: LiquidGlassBackdropState? = null,
    hardwareBlurEnabled: Boolean = false,
    testTag: String? = null
) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val shape = remember { RoundedCornerShape(999.dp) }
    val fillAlpha = when {
        backdrop != null -> if (highlighted) 0.50f else 0.40f
        hardwareBlurEnabled -> if (highlighted) 0.56f else 0.46f
        else -> if (highlighted) 0.80f else 0.72f
    }

    Box(
        modifier = modifier
            .tactilePressScale(0.96f, interaction)
            .minimumInteractiveComponentSize()
            .clip(shape)
            .liquidGlassSurface(
                cornerRadius = 999.dp,
                backdrop = backdrop,
                tintColor = VoiceGlassDarkFill,
                tintAlpha = fillAlpha,
                highlightAccent = if (highlighted) accentColor else null,
                highlightStrength = if (highlighted) 0.36f else 0.22f,
                blurRadiusDp = 16.dp,
                refractionDp = 7.dp
            )
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interaction,
                indication = ripple(bounded = true, color = Color.White.copy(alpha = 0.40f)),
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
                    tint = if (highlighted) accentColor else VoiceSilverText.copy(alpha = if (enabled) 0.88f else 0.38f),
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
                color = VoiceSilverText.copy(alpha = if (enabled) 0.94f else 0.40f),
                maxLines = 1
            )
        }
    }
}

/**
 * Architectural Liquid Glass container card with live AGSL refraction (or cross-window blur in overlays).
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 22.dp,
    accentColor: Color? = null,
    backdrop: LiquidGlassBackdropState? = null,
    hardwareBlurEnabled: Boolean = false,
    tintAlphaOverride: Float? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val tintAlpha = tintAlphaOverride ?: when {
        backdrop != null -> 0.56f
        hardwareBlurEnabled -> 0.62f
        else -> 0.88f
    }

    Box(
        modifier = modifier
            .clip(shape)
            .liquidGlassSurface(
                cornerRadius = cornerRadius,
                backdrop = backdrop,
                tintColor = VoiceGlassDarkFill,
                tintAlpha = tintAlpha,
                highlightAccent = accentColor,
                highlightStrength = if (accentColor != null) 0.32f else 0.24f,
                blurRadiusDp = 22.dp,
                refractionDp = 10.dp
            ),
        content = content
    )
}

/**
 * Minimal, restrained Apple-inspired audio-reactive Voice Control visualizer.
 *
 * Strictly crash-proof at every size (including 0px collapse animation frames):
 * - Early-returns when `size.width <= 1f || size.height <= 1f`
 * - Clamps all radial gradient radii with `.coerceAtLeast(1f)`
 * - Ensures `minBarH <= maxBarH` before calling `coerceIn(...)`
 */
@Composable
fun VoiceControlVisualizer(
    status: LiveSessionStatus,
    inputLevel: Float,
    outputLevel: Float,
    activeToolName: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    backdrop: LiquidGlassBackdropState? = null,
    compact: Boolean = false
) {
    val infinite = rememberInfiniteTransition(label = "voiceVisualizer")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "voicePhase"
    )
    val breathe by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "voiceBreathe"
    )

    val rawEnergy = when (status) {
        LiveSessionStatus.SPEAKING -> (0.24f + outputLevel * 0.90f).coerceIn(0.18f, 1f)
        LiveSessionStatus.LISTENING -> (0.12f + inputLevel * 0.88f).coerceIn(0.08f, 1f)
        LiveSessionStatus.EXECUTING_TOOL -> 0.42f
        LiveSessionStatus.CONNECTING -> 0.34f
        LiveSessionStatus.PAUSED -> 0.04f
        LiveSessionStatus.ERROR -> 0.14f
        LiveSessionStatus.IDLE -> 0.04f
    }
    val smoothEnergy by animateFloatAsState(
        targetValue = rawEnergy,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
        label = "voiceEnergy"
    )

    val statusTint by animateColorAsState(
        targetValue = when (status) {
            LiveSessionStatus.SPEAKING -> VoiceAccentTeal
            LiveSessionStatus.LISTENING -> VoiceAccentBlue
            LiveSessionStatus.EXECUTING_TOOL -> VoiceAccentMint
            LiveSessionStatus.CONNECTING -> VoiceSilverText
            LiveSessionStatus.PAUSED -> VoiceAccentAmber
            LiveSessionStatus.ERROR -> VoiceAccentRed
            LiveSessionStatus.IDLE -> VoiceSilverText
        },
        animationSpec = tween(260),
        label = "voiceStatusTint"
    )

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        val discSize = (size * 0.80f).coerceAtLeast(24.dp)
        Box(
            modifier = Modifier
                .size(discSize)
                .clip(CircleShape)
                .liquidGlassSurface(
                    cornerRadius = discSize / 2f,
                    backdrop = backdrop,
                    tintColor = VoiceGlassDarkFill,
                    tintAlpha = if (compact) 0.56f else 0.48f,
                    highlightAccent = if (status != LiveSessionStatus.IDLE) statusTint else null,
                    highlightStrength = if (status != LiveSessionStatus.IDLE) 0.36f else 0.24f,
                    blurRadiusDp = if (compact) 12.dp else 24.dp,
                    refractionDp = if (compact) 6.dp else 12.dp
                )
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val cx = w / 2f
            val cy = h / 2f
            val minDim = minOf(w, h)
            val discRadius = (minDim * 0.40f).coerceAtLeast(1f)

            // 1. Subtle monochrome acoustic breath ring (strictly guarded radius >= 1f)
            if (status == LiveSessionStatus.LISTENING || status == LiveSessionStatus.SPEAKING) {
                val breathR = (discRadius * (1.06f + smoothEnergy * 0.14f + breathe * 0.03f))
                    .coerceAtMost(minDim * 0.48f)
                    .coerceAtLeast(1f)
                drawCircle(
                    color = statusTint.copy(alpha = (0.12f + smoothEnergy * 0.22f).coerceIn(0.06f, 0.36f)),
                    radius = breathR,
                    center = Offset(cx, cy),
                    style = Stroke(width = if (compact) 1.dp.toPx() else 1.25.dp.toPx())
                )
            }

            // 2. Subtle precision orbital indicator when connecting or running a tool
            if (status == LiveSessionStatus.EXECUTING_TOOL || status == LiveSessionStatus.CONNECTING) {
                val orbitR = (discRadius * 1.08f).coerceAtMost(minDim * 0.47f).coerceAtLeast(1f)
                val startDeg = Math.toDegrees(phase.toDouble()).toFloat() * 1.8f
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            Color.Transparent,
                            statusTint.copy(alpha = 0.72f),
                            Color.White.copy(alpha = 0.90f),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy)
                    ),
                    startAngle = startDeg,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(cx - orbitR, cy - orbitR),
                    size = Size((orbitR * 2f).coerceAtLeast(1f), (orbitR * 2f).coerceAtLeast(1f)),
                    style = Stroke(width = if (compact) 1.4.dp.toPx() else 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // 3. Soft internal radial sheen inside the glass disc (never neon)
            val sheenRadius = (discRadius * 0.95f).coerceAtLeast(1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        statusTint.copy(alpha = (0.08f + smoothEnergy * 0.14f).coerceIn(0.04f, 0.24f)),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = sheenRadius
                ),
                radius = discRadius,
                center = Offset(cx, cy)
            )

            // 4. Clean symmetrical audio-reactive voice waveform bars (crash-safe bounds)
            val barCount = if (compact || minDim < 180f) 5 else 7
            val centerIdx = (barCount - 1) / 2f
            val barSpacing = (discRadius * (if (barCount == 5) 0.26f else 0.20f)).coerceAtLeast(2f)
            val totalWidth = (barCount - 1) * barSpacing
            val maxBarH = (discRadius * 0.88f).coerceAtLeast(2f)
            val rawBarW = (discRadius * (if (compact) 0.12f else 0.085f))
                .coerceIn(2.dp.toPx(), 4.5.dp.toPx())
            val barWidth = rawBarW.coerceAtMost(maxBarH)
            val minBarH = barWidth.coerceAtMost(maxBarH)

            for (i in 0 until barCount) {
                val dist = abs(i - centerIdx) / centerIdx.coerceAtLeast(1f)
                val envelope = (1f - dist * 0.56f).coerceIn(0.28f, 1f)
                val motion = when (status) {
                    LiveSessionStatus.SPEAKING,
                    LiveSessionStatus.LISTENING -> {
                        val wave = sin(phase * 3.0f + i * 0.95f) * 0.5f + 0.5f
                        (0.14f + (smoothEnergy * 0.72f + wave * 0.18f) * envelope)
                    }
                    LiveSessionStatus.CONNECTING,
                    LiveSessionStatus.EXECUTING_TOOL -> {
                        val wave = sin(phase * 2.2f + i * 0.8f) * 0.5f + 0.5f
                        0.16f + wave * 0.28f * envelope
                    }
                    LiveSessionStatus.PAUSED,
                    LiveSessionStatus.ERROR,
                    LiveSessionStatus.IDLE -> {
                        0.14f + breathe * 0.06f * envelope
                    }
                }
                val barHeight = (maxBarH * motion).coerceIn(minBarH, maxBarH)
                val bx = cx - totalWidth / 2f + i * barSpacing
                val barColor = if (status == LiveSessionStatus.SPEAKING || status == LiveSessionStatus.LISTENING) {
                    if (abs(i - centerIdx) <= 1f) Color.White.copy(alpha = 0.96f)
                    else statusTint.copy(alpha = 0.82f)
                } else {
                    statusTint.copy(alpha = if (status == LiveSessionStatus.IDLE) 0.58f else 0.84f)
                }
                drawLine(
                    color = barColor,
                    start = Offset(bx, cy - barHeight / 2f),
                    end = Offset(bx, cy + barHeight / 2f),
                    strokeWidth = barWidth,
                    cap = StrokeCap.Round
                )
            }
        }

        if (!compact && status == LiveSessionStatus.EXECUTING_TOOL && !activeToolName.isNullOrBlank()) {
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
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.4.sp
                    ),
                    color = VoiceAccentMint
                )
            }
        }
    }
}
