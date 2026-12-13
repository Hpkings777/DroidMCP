package com.droidmcp.agent.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.domain.PillAnchorPosition
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LiquidGlassPalette
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * Overlay anchor geometry supplied by [com.droidmcp.agent.service.DynamicAgentOverlayController].
 * Positions the ultra-compact OLED pill cleanly below the status bar with optional horizontal
 * alignment (Top-Center / Top-Left / Top-Right).
 */
@Immutable
data class CutoutAnchorGeometry(
    val topOffsetPx: Int = 0,
    val horizontalOffsetPx: Int = 0,
    val cutoutWidthDp: Float = 0f,
    val cutoutHeightDp: Float = 0f,
    val idleCapsuleHeightDp: Float = 22f,
    val hasCenterCutout: Boolean = false,
    val anchorPosition: PillAnchorPosition = PillAnchorPosition.TOP_CENTER
) {
    /** Ultra-compact circular micro-chip width in Idle (`22.dp` by default). */
    val idleCapsuleWidthDp: Float
        get() = idleCapsuleHeightDp.coerceIn(18f, 24f)

    companion object {
        val Default = CutoutAnchorGeometry()
    }
}

/**
 * Hardware-native OLED Island palette anchored to true `#000000` OLED black with luminous optical
 * accents so the compact pill remains crisp over both dark and bright third-party apps.
 */
@Immutable
data class PillColors(
    val islandSurface: Color,
    val rimNeutral: Color,
    val topSpecular: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val codeBackground: Color,
    val codeBorder: Color,
    val codeText: Color,
    val idleOnline: Color,
    val idleStandby: Color,
    val idleConnecting: Color,
    val idleOffline: Color,
    val executingCyan: Color,
    val executingIndigo: Color,
    val executingOrchid: Color,
    val doneAccent: Color,
    val hitlAccent: Color,
    val errorAccent: Color,
    val allowOnceContainer: Color,
    val allowOnceContent: Color,
    val allow5MinContainer: Color,
    val allow5MinBorder: Color,
    val allow5MinContent: Color,
    val denyContainer: Color,
    val denyBorder: Color,
    val denyContent: Color,
    val ringTrack: Color
)

object PillTheme {
    val CapsuleCornerDp = 16.dp
    val ExpandedCornerDp = 24.dp
    val MaxPillWidthDp = 336.dp

    fun resolve(@Suppress("UNUSED_PARAMETER") palette: LiquidGlassPalette): PillColors {
        return PillColors(
            islandSurface = Color(0xFF000000),
            rimNeutral = Color(0xFFFFFFFF).copy(alpha = 0.14f),
            topSpecular = Color(0xFFFFFFFF).copy(alpha = 0.10f),
            primaryText = Color(0xFFF5F5F7),
            secondaryText = Color(0xFF9A9AA3),
            codeBackground = Color(0xFF101114),
            codeBorder = Color(0xFFFFFFFF).copy(alpha = 0.09f),
            codeText = Color(0xFFC4C5CE),
            idleOnline = Color(0xFF10B981),
            idleStandby = Color(0xFF71717A),
            idleConnecting = Color(0xFFF59E0B),
            idleOffline = Color(0xFFFF3B30),
            executingCyan = Color(0xFF5AC8FA),
            executingIndigo = Color(0xFF7B74FF),
            executingOrchid = Color(0xFFE668FF),
            doneAccent = Color(0xFF10B981),
            hitlAccent = Color(0xFFF59E0B),
            errorAccent = Color(0xFFFF3B30),
            allowOnceContainer = Color(0xFFF5F5F7),
            allowOnceContent = Color(0xFF000000),
            allow5MinContainer = Color(0xFF092218),
            allow5MinBorder = Color(0xFF10B981).copy(alpha = 0.42f),
            allow5MinContent = Color(0xFF34D399),
            denyContainer = Color(0xFF1D0C0E),
            denyBorder = Color(0xFFFF453A).copy(alpha = 0.34f),
            denyContent = Color(0xFFFF6961),
            ringTrack = Color(0xFFFFFFFF).copy(alpha = 0.14f)
        )
    }

    fun isReducedMotionEnabled(context: Context): Boolean {
        return runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) <= 0.05f
        }.getOrDefault(false)
    }
}

private fun AgentPillState.expansionRank(): Int = when (this) {
    AgentPillState.Idle -> 0
    is AgentPillState.Done -> 1
    is AgentPillState.Executing -> 2
    is AgentPillState.Error -> 2
    is AgentPillState.AwaitingHitl -> 3
}

/**
 * Ultra-compact, hardware-native OLED Agent Pill rendered identically in both the system overlay
 * ([com.droidmcp.agent.service.DynamicAgentOverlayController]) and the in-app fallback.
 *
 * Footprint & Motion Craft:
 * - `Idle`: Tiny `22.dp` circular OLED micro-chip with a jewel-like breathing status orb.
 * - `Executing`: Slim `28.dp` single-line capsule with a living organic orbital/waveform indicator
 *   and zero-jitter tabular elapsed timer.
 * - `Done`: Slim `28.dp` single-line capsule with a self-drawing `PathMeasure` checkmark and
 *   expanding emerald halo pulse.
 * - `Error`: Slim `30.dp` crimson-accented capsule with a damped micro-shake (`translationX`).
 * - `AwaitingHitl`: Tight, high-clarity OLED approval card with tactile `0.95f` spring buttons.
 */
@Composable
fun AgentPill(
    state: AgentPillState,
    modifier: Modifier = Modifier,
    tunnelState: TunnelState = TunnelState.Disconnected,
    tunnelProvider: TunnelProviderType = TunnelProviderType.NGROK,
    isVisible: Boolean = true,
    reducedMotionOverride: Boolean? = null,
    cutoutGeometry: CutoutAnchorGeometry = CutoutAnchorGeometry.Default
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current
    val colors = remember(palette) { PillTheme.resolve(palette) }
    val reducedMotion = reducedMotionOverride ?: remember(context) {
        PillTheme.isReducedMotionEnabled(context)
    }

    val isTunnelOfflineMicroState = state is AgentPillState.Idle &&
        tunnelProvider != TunnelProviderType.LOCALHOST_ONLY &&
        (tunnelState is TunnelState.Error || tunnelState is TunnelState.BinaryMissing)

    var hitlAnswered by remember(state) { mutableStateOf(false) }

    val targetAccent = when (state) {
        AgentPillState.Idle -> when {
            isTunnelOfflineMicroState -> colors.idleOffline
            tunnelState is TunnelState.Online -> colors.idleOnline
            tunnelState is TunnelState.Connecting -> colors.idleConnecting
            else -> colors.idleStandby
        }
        is AgentPillState.Executing -> colors.executingCyan
        is AgentPillState.Done -> colors.doneAccent
        is AgentPillState.AwaitingHitl -> colors.hitlAccent
        is AgentPillState.Error -> colors.errorAccent
    }

    val accentColorState: State<Color> = animateColorAsState(
        targetValue = targetAccent,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 200),
        label = "islandAccentColor"
    )

    val isActiveHitl = state is AgentPillState.AwaitingHitl && !hitlAnswered
    val isExecutingState = state is AgentPillState.Executing
    val isDoneState = state is AgentPillState.Done
    val isErrorState = state is AgentPillState.Error
    val isIdleState = state is AgentPillState.Idle

    // Crisp damped micro-shake on Error arrival (translationX only, zero layout shift)
    val errorShakeProgress = remember { Animatable(1f) }
    LaunchedEffect(state, reducedMotion) {
        if (state is AgentPillState.Error && !reducedMotion) {
            errorShakeProgress.snapTo(0f)
            errorShakeProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 380, easing = LinearEasing)
            )
        } else {
            errorShakeProgress.snapTo(1f)
        }
    }

    val targetCornerDp = when (state) {
        is AgentPillState.AwaitingHitl -> PillTheme.ExpandedCornerDp
        AgentPillState.Idle -> 12.dp
        else -> PillTheme.CapsuleCornerDp
    }
    val cornerRadiusState: State<Dp> = animateDpAsState(
        targetValue = targetCornerDp,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.82f, stiffness = 460f),
        label = "islandCornerRadius"
    )

    val attentionGlowActive = (isActiveHitl || isExecutingState) && isVisible && !reducedMotion
    val attentionPulseState: State<Float> = if (attentionGlowActive) {
        val transition = rememberInfiniteTransition(label = "pillRimPulse")
        transition.animateFloat(
            initialValue = if (isActiveHitl) 0.36f else 0.24f,
            targetValue = if (isActiveHitl) 0.78f else 0.56f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = if (isActiveHitl) 1_100 else 1_300,
                    easing = FastOutSlowInEasing
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pillRimAlpha"
        )
    } else {
        val staticAlpha = when {
            isActiveHitl -> 0.65f
            isExecutingState -> 0.40f
            else -> 0f
        }
        remember(staticAlpha) { mutableFloatStateOf(staticAlpha) }
    }

    val contentAlign = when (cutoutGeometry.anchorPosition) {
        PillAnchorPosition.TOP_LEFT -> Alignment.TopStart
        PillAnchorPosition.TOP_RIGHT -> Alignment.TopEnd
        PillAnchorPosition.TOP_CENTER -> Alignment.TopCenter
    }

    BoxWithConstraints(
        modifier = modifier
            .widthIn(max = PillTheme.MaxPillWidthDp + 20.dp)
            .graphicsLayer { clip = false }
            .padding(start = 8.dp, end = 8.dp, top = 0.dp, bottom = 6.dp)
            .testTag("agent_pill_root"),
        contentAlignment = contentAlign
    ) {
        val hitlCardWidth = if (maxWidth.value.isFinite() && maxWidth > 0.dp) {
            (maxWidth - 4.dp).coerceAtMost(320.dp).coerceAtLeast(248.dp)
        } else {
            320.dp
        }

        Box(
            modifier = Modifier
                .widthIn(max = PillTheme.MaxPillWidthDp)
                .graphicsLayer {
                    val cr = cornerRadiusState.value
                    val shakeT = errorShakeProgress.value
                    translationX = if (shakeT < 1f) {
                        val damp = (1f - shakeT).pow(1.6f)
                        (sin(shakeT * 5f * PI).toFloat() * damp) * 5.dp.toPx()
                    } else {
                        0f
                    }
                    shadowElevation = when {
                        isActiveHitl -> 16.dp.toPx()
                        isIdleState -> 4.dp.toPx()
                        else -> 10.dp.toPx()
                    }
                    shape = RoundedCornerShape(cr)
                    clip = true
                    ambientShadowColor = Color.Black.copy(alpha = 0.42f)
                    spotShadowColor = Color.Black.copy(alpha = 0.56f)
                }
                .drawBehind {
                    // Draw-phase-only OLED shell + luminous rim (zero per-frame Brush allocs)
                    if (size.width <= 1f || size.height <= 1f) return@drawBehind
                    val cornerPx = cornerRadiusState.value.toPx().coerceAtMost(size.minDimension / 2f)
                    val cr = CornerRadius(cornerPx, cornerPx)
                    drawRoundRect(
                        color = colors.islandSurface,
                        cornerRadius = cr
                    )

                    val strokeDp = when {
                        isActiveHitl -> 1.15.dp
                        isDoneState || isErrorState || isExecutingState -> 0.95.dp
                        else -> 0.75.dp
                    }
                    val strokePx = strokeDp.toPx()
                    val inset = strokePx / 2f
                    val rimColor = when {
                        isActiveHitl -> accentColorState.value.copy(alpha = attentionPulseState.value)
                        isExecutingState -> colors.executingCyan.copy(alpha = attentionPulseState.value)
                        isDoneState -> colors.doneAccent.copy(alpha = 0.58f)
                        isErrorState -> colors.errorAccent.copy(alpha = 0.72f)
                        isIdleState -> colors.rimNeutral.copy(alpha = 0.14f)
                        else -> colors.rimNeutral
                    }
                    drawRoundRect(
                        color = rimColor,
                        topLeft = Offset(inset, inset),
                        size = Size((size.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f)),
                        cornerRadius = CornerRadius((cornerPx - inset).coerceAtLeast(0f)),
                        style = Stroke(width = strokePx)
                    )
                }
        ) {
            AnimatedContent(
                targetState = state,
                contentKey = { pill ->
                    when (pill) {
                        AgentPillState.Idle -> "idle"
                        is AgentPillState.Executing -> "executing:${pill.toolName}"
                        is AgentPillState.Done -> "done:${pill.toolName}:${pill.timestampMs}"
                        is AgentPillState.AwaitingHitl -> "hitl:${pill.request.requestId}"
                        is AgentPillState.Error -> "error:${pill.code}:${pill.timestampMs}"
                    }
                },
                transitionSpec = {
                    val isExpanding = targetState.expansionRank() > initialState.expansionRank()
                    val contentTransition = if (reducedMotion) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        (fadeIn(animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)) +
                            scaleIn(
                                initialScale = if (isExpanding) 0.95f else 0.97f,
                                animationSpec = tween(
                                    durationMillis = 175,
                                    easing = FastOutSlowInEasing
                                )
                            )) togetherWith fadeOut(animationSpec = tween(durationMillis = 95))
                    }
                    // Snap window container bounds immediately (zero per-frame WindowManager relayout jitter)
                    // while the inner content fades and scales cleanly at 60/120fps.
                    contentTransition.using(
                        SizeTransform(clip = false) { _, _ -> snap() }
                    )
                },
                contentAlignment = contentAlign,
                label = "dynamicIslandContent"
            ) { pill ->
                when (pill) {
                    AgentPillState.Idle -> {
                        IdleMicroOrbContent(
                            accentColorState = accentColorState,
                            tunnelState = tunnelState,
                            isTunnelOffline = isTunnelOfflineMicroState,
                            cutoutGeometry = cutoutGeometry,
                            animate = isVisible && !reducedMotion
                        )
                    }

                    is AgentPillState.Executing -> {
                        ExecutingCompactCapsuleContent(
                            pill = pill,
                            colors = colors,
                            animate = isVisible && !reducedMotion,
                            reducedMotion = reducedMotion
                        )
                    }

                    is AgentPillState.Done -> {
                        DonePulseCompactCapsuleContent(
                            pill = pill,
                            colors = colors,
                            reducedMotion = reducedMotion
                        )
                    }

                    is AgentPillState.AwaitingHitl -> {
                        AwaitingHitlCompactCardContent(
                            request = pill.request,
                            colors = colors,
                            accentColor = targetAccent,
                            cardWidth = hitlCardWidth,
                            reducedMotion = reducedMotion,
                            onDecision = { decision ->
                                hitlAnswered = true
                                pill.onDecision(decision)
                            }
                        )
                    }

                    is AgentPillState.Error -> {
                        ErrorCompactCapsuleContent(
                            pill = pill,
                            colors = colors
                        )
                    }
                }
            }
        }
    }
}

/**
 * Ultra-compact `22.dp` OLED idle micro-chip carrying a single breathing jewel status orb.
 */
@Composable
private fun IdleMicroOrbContent(
    accentColorState: State<Color>,
    tunnelState: TunnelState,
    isTunnelOffline: Boolean,
    cutoutGeometry: CutoutAnchorGeometry,
    animate: Boolean
) {
    val breathState: State<Float> = if (animate) {
        val transition = rememberInfiniteTransition(label = "idleAmbientPulse")
        transition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2_400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "idleDotBreath"
        )
    } else {
        remember { mutableFloatStateOf(0.92f) }
    }

    val a11yStatus = when {
        isTunnelOffline -> "DroidMCP Tunnel Offline"
        tunnelState is TunnelState.Online -> "DroidMCP Live"
        tunnelState is TunnelState.Connecting -> "DroidMCP Connecting"
        else -> "DroidMCP Standby"
    }

    val chipSize = cutoutGeometry.idleCapsuleHeightDp.coerceIn(18f, 24f).dp

    Box(
        modifier = Modifier
            .size(chipSize)
            .semantics(mergeDescendants = true) {
                contentDescription = a11yStatus
            }
            .testTag("agent_pill_idle"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(16.dp)) {
            val accent = accentColorState.value
            val pulse = breathState.value
            val center = Offset(size.width / 2f, size.height / 2f)

            // Layer 1: Wide soft ambient bloom
            drawCircle(
                color = accent.copy(alpha = 0.24f * pulse),
                radius = 5.6.dp.toPx() * (0.90f + 0.14f * pulse),
                center = center
            )
            // Layer 2: Crisp jewel-like chromatic core
            drawCircle(
                color = accent.copy(alpha = 0.80f + 0.20f * pulse),
                radius = 2.8.dp.toPx(),
                center = center
            )
            // Layer 3: Optical specular catchlight
            drawCircle(
                color = Color.White.copy(alpha = 0.50f * pulse),
                radius = 1.0.dp.toPx(),
                center = Offset(center.x - 0.65.dp.toPx(), center.y - 0.65.dp.toPx()),
                blendMode = BlendMode.Screen
            )
        }
    }
}

/**
 * Ultra-slim `28.dp` single-line Executing capsule featuring a living organic orbital/waveform
 * indicator, mono tool name, and zero-jitter tabular elapsed timer.
 */
@Composable
private fun ExecutingCompactCapsuleContent(
    pill: AgentPillState.Executing,
    colors: PillColors,
    animate: Boolean,
    reducedMotion: Boolean
) {
    val phaseState: State<Float> = if (animate) {
        val transition = rememberInfiniteTransition(label = "execOrbitalPhase")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_250, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "orbitalAngle"
        )
    } else {
        remember { mutableFloatStateOf(1.1f) }
    }

    val compactArg = remember(pill.argsOneLiner) {
        pill.argsOneLiner.trim().take(20)
    }

    Row(
        modifier = Modifier
            .widthIn(min = 164.dp, max = 296.dp)
            .height(28.dp)
            .padding(horizontal = 10.dp)
            .testTag("agent_pill_executing"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Living organic orbital + harmonic waveform indicator (layered light, zero allocs)
        Canvas(modifier = Modifier.size(16.dp)) {
            val phase = phaseState.value
            val cx = size.width / 2f
            val cy = size.height / 2f
            val orbitR = size.minDimension * 0.30f

            // Ambient bloom core
            drawCircle(
                color = colors.executingIndigo.copy(alpha = 0.22f),
                radius = size.minDimension * 0.48f,
                center = Offset(cx, cy)
            )

            // 3 orbiting harmonic luminous nodes (cyan -> indigo -> orchid)
            for (i in 0 until 3) {
                val angle = phase + i * (2.0 * PI / 3.0).toFloat()
                val breathe = 0.82f + 0.18f * sin(phase * 2f + i * 1.1f)
                val nx = cx + cos(angle) * orbitR * breathe
                val ny = cy + sin(angle) * orbitR * breathe
                val nodeColor = when (i) {
                    0 -> colors.executingCyan
                    1 -> colors.executingIndigo
                    else -> colors.executingOrchid
                }
                val dotR = (1.6f + 0.55f * ((sin(phase + i * 2.1f) + 1f) * 0.5f)).dp.toPx()
                drawCircle(
                    color = nodeColor.copy(alpha = 0.34f),
                    radius = dotR * 2.1f,
                    center = Offset(nx, ny)
                )
                drawCircle(
                    color = nodeColor.copy(alpha = 0.94f),
                    radius = dotR,
                    center = Offset(nx, ny)
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.72f),
                    radius = dotR * 0.42f,
                    center = Offset(nx, ny),
                    blendMode = BlendMode.Screen
                )
            }
        }

        Spacer(modifier = Modifier.width(7.dp))

        Text(
            text = pill.toolName,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp,
                letterSpacing = (-0.2).sp
            ),
            color = colors.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )

        if (compactArg.isNotBlank()) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = compactArg,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp
                ),
                color = colors.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 92.dp)
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        ExecutingElapsedTicker(
            startedAtMs = pill.startedAtMs,
            textColor = colors.secondaryText,
            activeColor = colors.primaryText,
            reducedMotion = reducedMotion
        )
    }
}

@Composable
private fun ExecutingElapsedTicker(
    startedAtMs: Long,
    textColor: Color,
    activeColor: Color,
    reducedMotion: Boolean
) {
    var elapsedMs by remember(startedAtMs) {
        mutableLongStateOf((System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L))
    }

    LaunchedEffect(startedAtMs) {
        while (true) {
            elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
            delay(200L)
        }
    }

    val visible = elapsedMs >= 1_000L
    val tickerAlphaState: State<Float> = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 150),
        label = "elapsedTickerAlpha"
    )

    val secs = elapsedMs / 1_000L
    val tenths = (elapsedMs % 1_000L) / 100L
    Text(
        text = if (visible) "${secs}.${tenths}s" else "0.0s",
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 10.5.sp,
            fontFeatureSettings = "tnum"
        ),
        color = if (visible) activeColor else textColor,
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = Modifier
            .widthIn(min = 34.dp)
            .graphicsLayer { alpha = tickerAlphaState.value }
            .testTag("agent_pill_elapsed_ticker")
    )
}

/**
 * Slim `28.dp` completion capsule with a self-drawing `PathMeasure` vector checkmark and an
 * expanding soft emerald halo pulse before gracefully retracting to the idle micro-orb.
 */
@Composable
private fun DonePulseCompactCapsuleContent(
    pill: AgentPillState.Done,
    colors: PillColors,
    reducedMotion: Boolean
) {
    val checkProgress = remember(pill.timestampMs) {
        Animatable(if (reducedMotion) 1f else 0f)
    }
    val haloProgress = remember(pill.timestampMs) {
        Animatable(if (reducedMotion) 1f else 0f)
    }
    LaunchedEffect(pill.timestampMs, reducedMotion) {
        if (!reducedMotion) {
            checkProgress.snapTo(0f)
            haloProgress.snapTo(0f)
            // Drive check draw + emerald halo pulse in crisp staggered harmony
            checkProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 320, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
            )
            haloProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 380, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))
            )
        } else {
            checkProgress.snapTo(1f)
            haloProgress.snapTo(1f)
        }
    }

    val checkPath = remember { Path() }
    val segmentPath = remember { Path() }
    val pathMeasure = remember { PathMeasure() }

    val durationLabel = remember(pill.durationMs) {
        when {
            pill.durationMs <= 0L -> "Done"
            pill.durationMs < 1_000L -> "${pill.durationMs}ms"
            else -> "${pill.durationMs / 1000L}.${(pill.durationMs % 1000L) / 100L}s"
        }
    }

    Row(
        modifier = Modifier
            .widthIn(min = 140.dp, max = 248.dp)
            .height(28.dp)
            .padding(horizontal = 10.dp)
            .testTag("agent_pill_done"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(modifier = Modifier.size(18.dp)) {
            val progress = checkProgress.value
            val halo = haloProgress.value
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.44f

            // Expanding soft emerald halo pulse
            if (halo < 1f) {
                val pulseFade = (1f - halo).pow(1.6f)
                drawCircle(
                    color = colors.doneAccent.copy(alpha = 0.28f * pulseFade),
                    radius = baseRadius * (1.0f + 0.55f * halo),
                    center = center
                )
                drawCircle(
                    color = colors.doneAccent.copy(alpha = 0.65f * pulseFade),
                    radius = baseRadius * (1.0f + 0.42f * halo),
                    center = center,
                    style = Stroke(width = 1.2.dp.toPx())
                )
            }

            // Soft inner emerald disc
            drawCircle(
                color = colors.doneAccent.copy(alpha = 0.18f),
                radius = baseRadius,
                center = center
            )

            // Self-drawing vector checkmark via reusable PathMeasure
            checkPath.reset()
            checkPath.moveTo(size.width * 0.26f, size.height * 0.52f)
            checkPath.lineTo(size.width * 0.43f, size.height * 0.69f)
            checkPath.lineTo(size.width * 0.75f, size.height * 0.33f)

            segmentPath.reset()
            pathMeasure.setPath(checkPath, forceClosed = false)
            pathMeasure.getSegment(0f, pathMeasure.length * progress, segmentPath, startWithMoveTo = true)
            drawPath(
                path = segmentPath,
                color = colors.doneAccent,
                style = Stroke(
                    width = 2.0.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
            // Specular highlight pass along the checkmark core
            drawPath(
                path = segmentPath,
                color = Color.White.copy(alpha = 0.48f * progress),
                style = Stroke(
                    width = 0.85.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                ),
                blendMode = BlendMode.Screen
            )
        }

        Spacer(modifier = Modifier.width(7.dp))

        Text(
            text = pill.toolName,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp
            ),
            color = colors.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )

        Spacer(modifier = Modifier.width(7.dp))

        Text(
            text = durationLabel,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 10.sp,
                fontFeatureSettings = "tnum"
            ),
            color = colors.doneAccent,
            maxLines = 1
        )
    }
}

/**
 * Tight, clean interactive Awaiting-HITL OLED approval card with tabular countdown ring,
 * concise summary/args, and tactile `0.95f` spring-scale action buttons.
 */
@Composable
private fun AwaitingHitlCompactCardContent(
    request: HitlRequest,
    colors: PillColors,
    accentColor: Color,
    cardWidth: Dp,
    reducedMotion: Boolean,
    onDecision: (HitlDecision) -> Unit
) {
    Column(
        modifier = Modifier
            .width(cardWidth)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("agent_pill_hitl")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.14f))
                    .border(0.75.dp, accentColor.copy(alpha = 0.34f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = "Approval Required",
                    tint = accentColor,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(modifier = Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "APPROVAL REQUIRED",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        letterSpacing = 1.0.sp
                    ),
                    color = accentColor,
                    maxLines = 1
                )
                Text(
                    text = request.toolName,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp,
                        letterSpacing = (-0.2).sp
                    ),
                    color = colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            HitlCountdownRing(
                requestId = request.requestId,
                timeoutSec = request.timeoutSec,
                accentColor = accentColor,
                trackColor = colors.ringTrack,
                reducedMotion = reducedMotion
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = request.summary,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
                lineHeight = 17.sp
            ),
            color = colors.primaryText.copy(alpha = 0.92f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (request.argsPreview.isNotBlank() && request.argsPreview != "{}") {
            Spacer(modifier = Modifier.height(7.dp))
            Text(
                text = request.argsPreview,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp
                ),
                color = colors.codeText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.codeBackground)
                    .border(0.75.dp, colors.codeBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            )
        }

        Spacer(modifier = Modifier.height(11.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            IslandActionPillButton(
                label = "Deny",
                icon = Icons.Default.Close,
                contentDescription = "Deny action",
                containerColor = colors.denyContainer,
                contentColor = colors.denyContent,
                borderColor = colors.denyBorder,
                reducedMotion = reducedMotion,
                hapticType = HapticFeedbackType.TextHandleMove,
                onClick = { onDecision(HitlDecision.DENY) },
                modifier = Modifier
                    .weight(0.92f)
                    .testTag("hitl_deny_button")
            )
            IslandActionPillButton(
                label = "Allow once",
                icon = Icons.Default.Check,
                contentDescription = "Allow once",
                containerColor = colors.allowOnceContainer,
                contentColor = colors.allowOnceContent,
                borderColor = Color.Transparent,
                reducedMotion = reducedMotion,
                hapticType = HapticFeedbackType.LongPress,
                onClick = { onDecision(HitlDecision.ALLOW_ONCE) },
                modifier = Modifier
                    .weight(1.28f)
                    .testTag("hitl_allow_once_button")
            )
            IslandActionPillButton(
                label = "5 min",
                icon = Icons.Default.Timer,
                contentDescription = "Allow for 5 minutes",
                containerColor = colors.allow5MinContainer,
                contentColor = colors.allow5MinContent,
                borderColor = colors.allow5MinBorder,
                reducedMotion = reducedMotion,
                hapticType = HapticFeedbackType.LongPress,
                onClick = { onDecision(HitlDecision.ALLOW_5_MIN) },
                modifier = Modifier
                    .weight(0.96f)
                    .testTag("hitl_allow_5min_button")
            )
        }
    }
}

/**
 * Custom hardware-native pill button with spring press-scale (`0.95f`), subtle haptics, ripple
 * feedback, and guaranteed 48dp minimum interactive height.
 */
@Composable
private fun IslandActionPillButton(
    label: String,
    icon: ImageVector,
    contentDescription: String,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
    reducedMotion: Boolean,
    hapticType: HapticFeedbackType,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scaleState: State<Float> = animateFloatAsState(
        targetValue = if (isPressed && !reducedMotion) 0.95f else 1f,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.60f, stiffness = 720f),
        label = "islandBtnPressScale"
    )
    val pillShape = remember { RoundedCornerShape(22.dp) }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(48.dp)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(pillShape)
            .background(containerColor)
            .then(
                if (borderColor != Color.Transparent) {
                    Modifier.border(0.75.dp, borderColor, pillShape)
                } else {
                    Modifier
                }
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = contentColor.copy(alpha = 0.22f)),
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = {
                    runCatching { haptics.performHapticFeedback(hapticType) }
                    onClick()
                }
            )
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(13.5.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.5.sp,
                    letterSpacing = (-0.1).sp
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HitlCountdownRing(
    requestId: String,
    timeoutSec: Int,
    accentColor: Color,
    trackColor: Color,
    reducedMotion: Boolean
) {
    val clampedTimeoutSec = timeoutSec.coerceAtLeast(1)
    // Native 60/120fps draw-phase-only arc animation (0 recompositions during countdown)
    val sweepFraction = remember(requestId, clampedTimeoutSec) { Animatable(1f) }
    var remainingSeconds by remember(requestId, clampedTimeoutSec) {
        mutableIntStateOf(clampedTimeoutSec)
    }

    LaunchedEffect(requestId, clampedTimeoutSec, reducedMotion) {
        sweepFraction.snapTo(1f)
        if (!reducedMotion) {
            sweepFraction.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = clampedTimeoutSec * 1_000,
                    easing = LinearEasing
                )
            )
        }
    }

    // Text label updates strictly at most once per second (1Hz)
    LaunchedEffect(requestId, clampedTimeoutSec, reducedMotion) {
        remainingSeconds = clampedTimeoutSec
        val started = System.currentTimeMillis()
        while (remainingSeconds > 0) {
            delay(1_000L)
            val elapsedSec = ((System.currentTimeMillis() - started) / 1_000L).toInt()
            val next = (clampedTimeoutSec - elapsedSec).coerceAtLeast(0)
            remainingSeconds = next
            if (reducedMotion) {
                sweepFraction.snapTo(next.toFloat() / clampedTimeoutSec.toFloat())
            }
        }
    }

    Box(
        modifier = Modifier
            .size(32.dp)
            .testTag("hitl_countdown_ring"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (size.width <= 1f || size.height <= 1f) return@Canvas
            val strokePx = 2.4.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size((size.width - strokePx).coerceAtLeast(0f), (size.height - strokePx).coerceAtLeast(0f))
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            drawArc(
                color = accentColor,
                startAngle = -90f,
                sweepAngle = 360f * sweepFraction.value.coerceIn(0f, 1f),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
        Text(
            text = "${remainingSeconds}s",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                fontFeatureSettings = "tnum"
            ),
            textAlign = TextAlign.Center,
            maxLines = 1,
            color = accentColor
        )
    }
}

/**
 * Slim `30.dp` single-line crimson-accented error capsule (micro-shake driven by parent graphicsLayer).
 */
@Composable
private fun ErrorCompactCapsuleContent(
    pill: AgentPillState.Error,
    colors: PillColors
) {
    Row(
        modifier = Modifier
            .widthIn(min = 180.dp, max = 304.dp)
            .height(30.dp)
            .padding(horizontal = 10.dp)
            .testTag("agent_pill_error"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(colors.errorAccent.copy(alpha = 0.20f)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(colors.errorAccent)
            )
        }
        Spacer(modifier = Modifier.width(7.dp))
        Text(
            text = "ERR ${pill.code}",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                letterSpacing = 0.3.sp
            ),
            color = colors.errorAccent,
            maxLines = 1
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = pill.message,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp
            ),
            color = colors.primaryText.copy(alpha = 0.92f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}
