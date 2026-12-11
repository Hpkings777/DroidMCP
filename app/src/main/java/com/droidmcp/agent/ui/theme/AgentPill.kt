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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LiquidGlassPalette
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/**
 * Physical top display cutout & status-bar anchor metrics supplied by [DynamicAgentOverlayController].
 * Enables the OLED Island to hug the device's front-camera punch-hole seamlessly when centered,
 * or float cleanly inside the status bar on devices without a centered cutout.
 */
@Immutable
data class CutoutAnchorGeometry(
    val topOffsetPx: Int = 0,
    val horizontalOffsetPx: Int = 0,
    val cutoutWidthDp: Float = 0f,
    val cutoutHeightDp: Float = 0f,
    val idleCapsuleHeightDp: Float = 26f,
    val hasCenterCutout: Boolean = false
) {
    val idleCapsuleWidthDp: Float
        get() = if (hasCenterCutout) {
            (cutoutWidthDp + 34f).coerceIn(56f, 154f)
        } else {
            48f
        }

    companion object {
        val Default = CutoutAnchorGeometry()
    }
}

/**
 * Hardware-native OLED Island palette.
 *
 * Intentionally anchors the physical Island body to true `#000000` OLED black across both light
 * and dark system themes so it fuses visually with the device's front-camera glass lens while
 * preserving razor-sharp specular contrast over bright apps.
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
    val executingAccent: Color,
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
    val CapsuleCornerDp = 24.dp
    val ExpandedCornerDp = 30.dp
    val MaxPillWidthDp = 348.dp

    fun resolve(@Suppress("UNUSED_PARAMETER") palette: LiquidGlassPalette): PillColors {
        return PillColors(
            islandSurface = Color(0xFF000000),
            rimNeutral = Color(0xFFFFFFFF).copy(alpha = 0.11f),
            topSpecular = Color(0xFFFFFFFF).copy(alpha = 0.08f),
            primaryText = Color(0xFFF5F5F7),
            secondaryText = Color(0xFF9A9AA3),
            codeBackground = Color(0xFF111215),
            codeBorder = Color(0xFFFFFFFF).copy(alpha = 0.09f),
            codeText = Color(0xFFC4C5CE),
            idleOnline = Color(0xFF10B981),
            idleStandby = Color(0xFF6B7280),
            idleConnecting = Color(0xFFF59E0B),
            idleOffline = Color(0xFFFF3B30),
            executingAccent = Color(0xFFF5F5F7),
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
            ) == 0f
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
 * Hardware-native, Dynamic Island-inspired Agent Pill rendered identically in both the system
 * overlay ([com.droidmcp.agent.service.DynamicAgentOverlayController]) and the in-app fallback.
 *
 * Craft & Zero-Jank guarantees:
 * - True `#000000` OLED shell with draw-phase-only specular rim & status glow (zero per-frame
 *   `Brush` allocations or layout invalidations).
 * - Asymmetric Apple-style spring physics: fluid, slightly bouncy bloom on expand; crisp, tight
 *   settle on collapse; staggered content reveal so text never squishes or wraps mid-morph.
 * - Camera-hugging minimal idle micro-capsule that stays visually quiet until needed.
 * - Custom tactile pill buttons for HITL approvals with spring press-scale (`0.96f`) & haptics.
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
        is AgentPillState.Executing -> colors.executingAccent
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
    val isDoneState = state is AgentPillState.Done
    val isErrorState = state is AgentPillState.Error
    val isIdleState = state is AgentPillState.Idle

    val targetCornerDp = if (state is AgentPillState.AwaitingHitl) {
        PillTheme.ExpandedCornerDp
    } else {
        PillTheme.CapsuleCornerDp
    }
    val cornerRadiusState: State<Dp> = animateDpAsState(
        targetValue = targetCornerDp,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.82f, stiffness = 420f),
        label = "islandCornerRadius"
    )

    val attentionGlowActive = isActiveHitl && isVisible && !reducedMotion
    val attentionPulseState: State<Float> = if (attentionGlowActive) {
        val transition = rememberInfiniteTransition(label = "hitlAttentionRim")
        transition.animateFloat(
            initialValue = 0.36f,
            targetValue = 0.78f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "hitlRimAlpha"
        )
    } else {
        val staticAlpha = if (isActiveHitl) 0.65f else 0f
        remember(staticAlpha) { mutableFloatStateOf(staticAlpha) }
    }

    val expandSpring = remember(reducedMotion) {
        if (reducedMotion) {
            snap<IntSize>()
        } else {
            spring<IntSize>(
                dampingRatio = 0.72f,
                stiffness = 380f
            )
        }
    }
    val collapseSpring = remember(reducedMotion) {
        if (reducedMotion) {
            snap<IntSize>()
        } else {
            spring<IntSize>(
                dampingRatio = 0.88f,
                stiffness = 520f
            )
        }
    }

    // Outer top-center container with clip = false so ambient elevation shadow breathes smoothly
    Box(
        modifier = modifier
            .widthIn(max = PillTheme.MaxPillWidthDp + 24.dp)
            .graphicsLayer { clip = false }
            .padding(start = 10.dp, end = 10.dp, top = 0.dp, bottom = 8.dp)
            .testTag("agent_pill_root"),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = PillTheme.MaxPillWidthDp)
                .graphicsLayer {
                    val cr = cornerRadiusState.value
                    shadowElevation = when {
                        isActiveHitl -> 18.dp.toPx()
                        isIdleState -> 4.dp.toPx()
                        else -> 12.dp.toPx()
                    }
                    shape = RoundedCornerShape(cr)
                    clip = true
                    ambientShadowColor = Color.Black.copy(alpha = 0.42f)
                    spotShadowColor = Color.Black.copy(alpha = 0.56f)
                }
                .drawBehind {
                    // Draw-phase-only OLED shell + razor-thin specular rim (zero per-frame Brush allocs)
                    val cornerPx = cornerRadiusState.value.toPx().coerceAtMost(size.minDimension / 2f)
                    val cr = CornerRadius(cornerPx, cornerPx)
                    drawRoundRect(
                        color = colors.islandSurface,
                        cornerRadius = cr
                    )

                    val strokeDp = when {
                        isActiveHitl -> 1.15.dp
                        isDoneState || isErrorState -> 1.0.dp
                        else -> 0.75.dp
                    }
                    val strokePx = strokeDp.toPx()
                    val inset = strokePx / 2f
                    val rimColor = when {
                        isActiveHitl -> accentColorState.value.copy(alpha = attentionPulseState.value)
                        isDoneState -> colors.doneAccent.copy(alpha = 0.52f)
                        isErrorState -> colors.errorAccent.copy(alpha = 0.65f)
                        isIdleState -> colors.rimNeutral.copy(alpha = 0.08f)
                        else -> colors.rimNeutral
                    }
                    drawRoundRect(
                        color = rimColor,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - strokePx, size.height - strokePx),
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
                        // Staggered choreography: let container morph start first, then reveal inner content cleanly
                        val enterDelay = if (isExpanding) 65 else 35
                        (fadeIn(animationSpec = tween(durationMillis = 165, delayMillis = enterDelay)) +
                            scaleIn(
                                initialScale = if (isExpanding) 0.94f else 0.97f,
                                animationSpec = tween(
                                    durationMillis = 190,
                                    delayMillis = enterDelay,
                                    easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
                                )
                            )) togetherWith fadeOut(animationSpec = tween(durationMillis = 85))
                    }
                    contentTransition.using(
                        SizeTransform(clip = false) { _, _ ->
                            if (isExpanding) expandSpring else collapseSpring
                        }
                    )
                },
                contentAlignment = Alignment.TopCenter,
                label = "dynamicIslandContent"
            ) { pill ->
                when (pill) {
                    AgentPillState.Idle -> {
                        IdleCameraDotContent(
                            colors = colors,
                            accentColorState = accentColorState,
                            tunnelState = tunnelState,
                            isTunnelOffline = isTunnelOfflineMicroState,
                            cutoutGeometry = cutoutGeometry,
                            animate = isVisible && !reducedMotion
                        )
                    }

                    is AgentPillState.Executing -> {
                        ExecutingSplitIslandContent(
                            pill = pill,
                            colors = colors,
                            accentColorState = accentColorState,
                            animate = isVisible && !reducedMotion,
                            reducedMotion = reducedMotion
                        )
                    }

                    is AgentPillState.Done -> {
                        DonePulseIslandContent(
                            pill = pill,
                            colors = colors,
                            reducedMotion = reducedMotion
                        )
                    }

                    is AgentPillState.AwaitingHitl -> {
                        AwaitingHitlIslandContent(
                            request = pill.request,
                            colors = colors,
                            accentColor = targetAccent,
                            reducedMotion = reducedMotion,
                            onDecision = { decision ->
                                hitlAnswered = true
                                pill.onDecision(decision)
                            }
                        )
                    }

                    is AgentPillState.Error -> {
                        ErrorIslandContent(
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
 * Minimal, hardware-native Camera-Hugging Idle Micro-Capsule.
 *
 * Replaces the bulky `"DroidMCP Live"` Material badge with a whisper-quiet OLED black halo that
 * hugs the front-camera cutout and carries a single luminous status dot (emerald when live,
 * amber when connecting, crimson when tunnel offline, muted slate on local standby).
 */
@Composable
private fun IdleCameraDotContent(
    colors: PillColors,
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
                animation = tween(durationMillis = 2_600, easing = FastOutSlowInEasing),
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

    val capsuleWidth = cutoutGeometry.idleCapsuleWidthDp.dp
    val capsuleHeight = cutoutGeometry.idleCapsuleHeightDp.coerceIn(22f, 36f).dp

    Box(
        modifier = Modifier
            .width(capsuleWidth)
            .height(capsuleHeight)
            .semantics(mergeDescendants = true) {
                contentDescription = a11yStatus
            }
            .testTag("agent_pill_idle"),
        contentAlignment = if (cutoutGeometry.hasCenterCutout) Alignment.CenterEnd else Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .padding(end = if (cutoutGeometry.hasCenterCutout) 8.dp else 0.dp)
                .size(16.dp)
        ) {
            val accent = accentColorState.value
            val pulse = breathState.value
            val center = Offset(size.width / 2f, size.height / 2f)

            // Soft ambient halo glow (draw-phase alpha only)
            drawCircle(
                color = accent.copy(alpha = 0.22f * pulse),
                radius = (5.4.dp.toPx()) * (0.90f + 0.14f * pulse),
                center = center
            )
            // Crisp jewel-like core status dot
            drawCircle(
                color = accent.copy(alpha = 0.78f + 0.22f * pulse),
                radius = 2.6.dp.toPx(),
                center = center
            )
            // Subtle specular highlight pixel inside the dot
            drawCircle(
                color = Color.White.copy(alpha = 0.35f * pulse),
                radius = 0.9.dp.toPx(),
                center = Offset(center.x - 0.6.dp.toPx(), center.y - 0.6.dp.toPx())
            )
        }
    }
}

/**
 * Split-Island Executing Capsule: smoothly blooms horizontally from the camera cutout with a
 * custom hardware 3-bar pulse waveform on the left, clean mono tool identifier in the center,
 * and a zero-jitter tabular elapsed timer on the right.
 */
@Composable
private fun ExecutingSplitIslandContent(
    pill: AgentPillState.Executing,
    colors: PillColors,
    accentColorState: State<Color>,
    animate: Boolean,
    reducedMotion: Boolean
) {
    val phaseState: State<Float> = if (animate) {
        val transition = rememberInfiniteTransition(label = "execWavePhase")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_150, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "waveAngle"
        )
    } else {
        remember { mutableFloatStateOf(1.2f) }
    }

    val compactArg = remember(pill.argsOneLiner) {
        pill.argsOneLiner.trim().take(28)
    }

    Row(
        modifier = Modifier
            .widthIn(min = 232.dp, max = 328.dp)
            .heightIn(min = 38.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("agent_pill_executing"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left wing: custom hardware 3-bar signal equalizer (draw-phase only, zero allocations)
        Canvas(modifier = Modifier.size(width = 16.dp, height = 14.dp)) {
            val phase = phaseState.value
            val barWidth = 2.4.dp.toPx()
            val gap = 3.2.dp.toPx()
            val totalW = barWidth * 3f + gap * 2f
            val startX = (size.width - totalW) / 2f
            val maxH = size.height
            val minH = maxH * 0.28f
            val accent = accentColorState.value

            for (i in 0 until 3) {
                val wave = ((sin(phase + i * 1.35f) + 1f) * 0.5f)
                val barH = minH + (maxH - minH) * wave
                val left = startX + i * (barWidth + gap)
                val top = (maxH - barH) / 2f
                drawRoundRect(
                    color = accent.copy(alpha = 0.65f + 0.35f * wave),
                    topLeft = Offset(left, top),
                    size = Size(barWidth, barH),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = pill.toolName,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.5.sp,
                    letterSpacing = (-0.2).sp
                ),
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (compactArg.isNotBlank()) {
                Text(
                    text = compactArg,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp
                    ),
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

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
            fontSize = 11.sp,
            fontFeatureSettings = "tnum"
        ),
        color = if (visible) activeColor else textColor,
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = Modifier
            .widthIn(min = 38.dp)
            .graphicsLayer { alpha = tickerAlphaState.value }
            .testTag("agent_pill_elapsed_ticker")
    )
}

/**
 * Brief (~720ms) completion confirmation capsule with an animated stroke-drawn emerald checkmark
 * before gracefully retracting back into the camera-hugging idle dot.
 */
@Composable
private fun DonePulseIslandContent(
    pill: AgentPillState.Done,
    colors: PillColors,
    reducedMotion: Boolean
) {
    val checkProgress = remember(pill.timestampMs) {
        Animatable(if (reducedMotion) 1f else 0f)
    }
    LaunchedEffect(pill.timestampMs, reducedMotion) {
        if (!reducedMotion) {
            checkProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 260, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
            )
        } else {
            checkProgress.snapTo(1f)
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
            .widthIn(min = 168.dp, max = 264.dp)
            .heightIn(min = 36.dp)
            .padding(horizontal = 13.dp, vertical = 7.dp)
            .testTag("agent_pill_done"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(modifier = Modifier.size(20.dp)) {
            val progress = checkProgress.value
            val radius = size.minDimension / 2f
            drawCircle(
                color = colors.doneAccent.copy(alpha = 0.18f),
                radius = radius
            )
            checkPath.reset()
            checkPath.moveTo(size.width * 0.27f, size.height * 0.52f)
            checkPath.lineTo(size.width * 0.44f, size.height * 0.68f)
            checkPath.lineTo(size.width * 0.74f, size.height * 0.34f)

            segmentPath.reset()
            pathMeasure.setPath(checkPath, forceClosed = false)
            pathMeasure.getSegment(0f, pathMeasure.length * progress, segmentPath, startWithMoveTo = true)
            drawPath(
                path = segmentPath,
                color = colors.doneAccent,
                style = Stroke(
                    width = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }

        Spacer(modifier = Modifier.width(9.dp))

        Text(
            text = pill.toolName,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp
            ),
            color = colors.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = durationLabel,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 10.5.sp,
                fontFeatureSettings = "tnum"
            ),
            color = colors.doneAccent,
            maxLines = 1
        )
    }
}

/**
 * Interactive Awaiting-HITL Dynamic Island card: expands downward from the cutout with refined
 * optical spacing, tabular countdown ring, inset monospace args preview, and custom tactile
 * pill action buttons with spring press-scale & haptics.
 */
@Composable
private fun AwaitingHitlIslandContent(
    request: HitlRequest,
    colors: PillColors,
    accentColor: Color,
    reducedMotion: Boolean,
    onDecision: (HitlDecision) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("agent_pill_hitl")
    ) {
        // Header row: emblem + tracked micro-kicker / mono tool name + countdown ring
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.14f))
                    .border(0.75.dp, accentColor.copy(alpha = 0.32f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = "Approval Required",
                    tint = accentColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "APPROVAL REQUIRED",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.5.sp,
                        letterSpacing = 1.1.sp
                    ),
                    color = accentColor,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = request.toolName,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        letterSpacing = (-0.2).sp
                    ),
                    color = colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            HitlCountdownRing(
                requestId = request.requestId,
                timeoutSec = request.timeoutSec,
                accentColor = accentColor,
                trackColor = colors.ringTrack,
                reducedMotion = reducedMotion
            )
        }

        Spacer(modifier = Modifier.height(11.dp))

        Text(
            text = request.summary,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Normal,
                fontSize = 13.5.sp,
                lineHeight = 18.sp
            ),
            color = colors.primaryText.copy(alpha = 0.92f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (request.argsPreview.isNotBlank() && request.argsPreview != "{}") {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = request.argsPreview,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                ),
                color = colors.codeText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.codeBackground)
                    .border(0.75.dp, colors.codeBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Custom tactile pill action row (clear visual hierarchy, zero chunky Material button slabs)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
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
 * Custom hardware-native pill button with spring press-scale (`~0.96f`), subtle haptics, ripple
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
        targetValue = if (isPressed && !reducedMotion) 0.96f else 1f,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.62f, stiffness = 700f),
        label = "islandBtnPressScale"
    )
    val pillShape = remember { RoundedCornerShape(24.dp) }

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
            .padding(horizontal = 10.dp),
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
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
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
    val remainingFractionState = remember(requestId) { mutableFloatStateOf(1f) }
    val clampedTimeoutSec = timeoutSec.coerceAtLeast(1)

    LaunchedEffect(requestId) {
        val totalMs = clampedTimeoutSec * 1_000L
        val started = System.currentTimeMillis()
        val tickMs = if (reducedMotion) 250L else 50L
        while (remainingFractionState.floatValue > 0f) {
            val elapsed = System.currentTimeMillis() - started
            remainingFractionState.floatValue = (1f - elapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
            delay(tickMs)
        }
    }

    val remainingSeconds by remember(requestId, clampedTimeoutSec) {
        derivedStateOf {
            kotlin.math.ceil(remainingFractionState.floatValue * clampedTimeoutSec).toInt().coerceAtLeast(0)
        }
    }

    Box(
        modifier = Modifier
            .size(36.dp)
            .testTag("hitl_countdown_ring"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 2.5.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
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
                sweepAngle = 360f * remainingFractionState.floatValue,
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
                fontSize = 10.5.sp,
                fontFeatureSettings = "tnum"
            ),
            textAlign = TextAlign.Center,
            maxLines = 1,
            color = accentColor
        )
    }
}

/**
 * Concise, high-contrast crimson-accented error capsule that surfaces the error code & summary
 * clearly and retracts gracefully back into the camera dot.
 */
@Composable
private fun ErrorIslandContent(
    pill: AgentPillState.Error,
    colors: PillColors
) {
    Row(
        modifier = Modifier
            .widthIn(min = 220.dp, max = 328.dp)
            .heightIn(min = 40.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("agent_pill_error"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(colors.errorAccent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(colors.errorAccent)
            )
        }
        Spacer(modifier = Modifier.width(9.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "ERR ${pill.code}",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.5.sp,
                    letterSpacing = 0.4.sp
                ),
                color = colors.errorAccent,
                maxLines = 1
            )
            Text(
                text = pill.message,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 11.5.sp
                ),
                color = colors.primaryText.copy(alpha = 0.92f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
