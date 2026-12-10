package com.droidmcp.agent.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LiquidGlassPalette
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.coroutines.delay

/**
 * Single source of truth for AgentPill colors across all states (Idle, Executing, AwaitingHitl,
 * Error, and Tunnel sub-status), adapting seamlessly to Dark Obsidian Glass and Light Crystal themes.
 */
@Immutable
data class PillColors(
    val surfaceTop: Color,
    val surfaceBottom: Color,
    val topLightSheen: Color,
    val rimBase: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val codeBackground: Color,
    val codeBorder: Color,
    val idleAccent: Color,
    val tunnelOfflineAccent: Color,
    val executingAccent: Color,
    val hitlAccent: Color,
    val errorAccent: Color,
    val allowOnceContainer: Color,
    val allowOnceContent: Color,
    val allow5MinContainer: Color,
    val allow5MinContent: Color,
    val denyBorder: Color,
    val denyContent: Color,
    val ringTrack: Color
)

object PillTheme {
    val CornerRadiusDp = 28.dp

    fun resolve(palette: LiquidGlassPalette): PillColors {
        return if (palette.isDark) {
            PillColors(
                surfaceTop = palette.glassTop.copy(alpha = 0.94f),
                surfaceBottom = palette.glassBottom.copy(alpha = 0.97f),
                topLightSheen = palette.specularTop,
                rimBase = palette.rimHighlight,
                primaryText = palette.primaryText,
                secondaryText = palette.mutedText,
                codeBackground = palette.codeSurface,
                codeBorder = palette.divider,
                idleAccent = palette.emerald,
                tunnelOfflineAccent = palette.slate,
                executingAccent = palette.cyan,
                hitlAccent = palette.amber,
                errorAccent = palette.coral,
                allowOnceContainer = palette.cyan,
                allowOnceContent = Color(0xFF04101D),
                allow5MinContainer = palette.emerald,
                allow5MinContent = Color(0xFF041A12),
                denyBorder = palette.coral.copy(alpha = 0.65f),
                denyContent = palette.coral,
                ringTrack = palette.primaryText.copy(alpha = 0.16f)
            )
        } else {
            PillColors(
                surfaceTop = palette.glassTop.copy(alpha = 0.96f),
                surfaceBottom = palette.glassBottom.copy(alpha = 0.98f),
                topLightSheen = palette.specularTop,
                rimBase = palette.rimHighlight,
                primaryText = palette.primaryText,
                secondaryText = palette.mutedText,
                codeBackground = palette.codeSurface,
                codeBorder = palette.divider,
                idleAccent = palette.emerald,
                tunnelOfflineAccent = palette.slate,
                executingAccent = palette.cyan,
                hitlAccent = palette.amber,
                errorAccent = palette.coral,
                allowOnceContainer = palette.cyan,
                allowOnceContent = Color.White,
                allow5MinContainer = palette.emerald,
                allow5MinContent = Color.White,
                denyBorder = palette.coral.copy(alpha = 0.65f),
                denyContent = palette.coral,
                ringTrack = palette.primaryText.copy(alpha = 0.14f)
            )
        }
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

/**
 * Unified, single-source-of-truth Agent Pill rendered identically in both the system overlay
 * (`DynamicAgentOverlayController`) and the in-app fallback (`MainActivity`).
 */
@Composable
fun AgentPill(
    state: AgentPillState,
    modifier: Modifier = Modifier,
    tunnelState: TunnelState = TunnelState.Disconnected,
    tunnelProvider: TunnelProviderType = TunnelProviderType.NGROK,
    isVisible: Boolean = true,
    reducedMotionOverride: Boolean? = null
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
            isTunnelOfflineMicroState -> colors.tunnelOfflineAccent
            tunnelState is TunnelState.Connecting -> colors.hitlAccent
            else -> colors.idleAccent
        }
        is AgentPillState.Executing -> colors.executingAccent
        is AgentPillState.AwaitingHitl -> colors.hitlAccent
        is AgentPillState.Error -> colors.errorAccent
    }

    val accentColor by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 200),
        label = "pillAccentColor"
    )

    val attentionGlowActive = state is AgentPillState.AwaitingHitl && !hitlAnswered && isVisible && !reducedMotion
    val attentionPulse = if (attentionGlowActive) {
        val transition = rememberInfiniteTransition(label = "hitlAttentionGlow")
        val value by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.90f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 950, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "hitlGlowAlpha"
        )
        value
    } else if (state is AgentPillState.AwaitingHitl && !hitlAnswered) {
        0.75f
    } else {
        0f
    }

    val shape = remember { RoundedCornerShape(PillTheme.CornerRadiusDp) }
    val contentSizeSpec = remember(reducedMotion) {
        if (reducedMotion) {
            snap()
        } else {
            spring<androidx.compose.ui.unit.IntSize>(
                dampingRatio = 0.72f,
                stiffness = Spring.StiffnessMedium
            )
        }
    }

    // Consistent top-center anchor wrapper prevents position jumps across state morphs
    Box(
        modifier = modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("agent_pill_root"),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = 132.dp, max = 352.dp)
                .graphicsLayer {
                    shadowElevation = 14.dp.toPx()
                    this.shape = shape
                    clip = true
                    ambientShadowColor = accentColor.copy(alpha = 0.30f)
                    spotShadowColor = accentColor.copy(alpha = 0.42f)
                }
                .drawWithCache {
                    val cornerPx = PillTheme.CornerRadiusDp.toPx()
                    val surfaceBrush = Brush.verticalGradient(
                        colors = listOf(colors.surfaceTop, colors.surfaceBottom)
                    )
                    val sheenHeight = (size.height * 0.42f).coerceAtMost(48.dp.toPx())
                    val sheenBrush = Brush.verticalGradient(
                        colors = listOf(colors.topLightSheen, Color.Transparent),
                        startY = 0f,
                        endY = sheenHeight
                    )
                    val accentWashAlpha = when {
                        state is AgentPillState.Error -> 0.16f
                        state is AgentPillState.AwaitingHitl -> 0.12f + (0.08f * attentionPulse)
                        state is AgentPillState.Executing -> 0.10f
                        else -> 0.05f
                    }
                    val accentWashBrush = Brush.verticalGradient(
                        colors = listOf(accentColor.copy(alpha = accentWashAlpha), Color.Transparent),
                        startY = 0f,
                        endY = (size.height * 0.65f).coerceAtLeast(24.dp.toPx())
                    )
                    onDrawBehind {
                        drawRoundRect(
                            brush = surfaceBrush,
                            cornerRadius = CornerRadius(cornerPx, cornerPx)
                        )
                        drawRoundRect(
                            brush = accentWashBrush,
                            cornerRadius = CornerRadius(cornerPx, cornerPx)
                        )
                        drawRoundRect(
                            brush = sheenBrush,
                            size = Size(size.width, sheenHeight),
                            cornerRadius = CornerRadius(cornerPx, cornerPx)
                        )
                    }
                }
                .border(
                    width = if (state is AgentPillState.AwaitingHitl && !hitlAnswered) 1.5.dp else 1.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            accentColor.copy(alpha = if (attentionPulse > 0f) attentionPulse else 0.72f),
                            colors.rimBase.copy(alpha = 0.45f),
                            accentColor.copy(alpha = 0.32f)
                        )
                    ),
                    shape = shape
                )
                .animateContentSize(
                    animationSpec = contentSizeSpec,
                    alignment = Alignment.TopCenter
                )
        ) {
            AnimatedContent(
                targetState = state,
                contentKey = { pill ->
                    when (pill) {
                        AgentPillState.Idle -> "idle"
                        is AgentPillState.Executing -> "executing:${pill.toolName}"
                        is AgentPillState.AwaitingHitl -> "hitl:${pill.request.requestId}"
                        is AgentPillState.Error -> "error:${pill.code}"
                    }
                },
                transitionSpec = {
                    if (reducedMotion) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        fadeIn(animationSpec = tween(durationMillis = 200)) togetherWith
                            fadeOut(animationSpec = tween(durationMillis = 180))
                    }
                },
                contentAlignment = Alignment.TopCenter,
                label = "agentPillStateContent"
            ) { pill ->
                when (pill) {
                    AgentPillState.Idle -> {
                        IdlePillContent(
                            colors = colors,
                            accentColor = accentColor,
                            tunnelState = tunnelState,
                            isTunnelOffline = isTunnelOfflineMicroState,
                            animate = isVisible && !reducedMotion
                        )
                    }

                    is AgentPillState.Executing -> {
                        ExecutingPillContent(
                            pill = pill,
                            colors = colors,
                            accentColor = accentColor,
                            animate = isVisible && !reducedMotion
                        )
                    }

                    is AgentPillState.AwaitingHitl -> {
                        AwaitingHitlPillContent(
                            request = pill.request,
                            colors = colors,
                            accentColor = accentColor,
                            reducedMotion = reducedMotion,
                            onDecision = { decision ->
                                hitlAnswered = true
                                pill.onDecision(decision)
                            }
                        )
                    }

                    is AgentPillState.Error -> {
                        ErrorPillContent(
                            pill = pill,
                            colors = colors
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IdlePillContent(
    colors: PillColors,
    accentColor: Color,
    tunnelState: TunnelState,
    isTunnelOffline: Boolean,
    animate: Boolean
) {
    val breathAlpha = if (animate) {
        val transition = rememberInfiniteTransition(label = "idlePulse")
        val value by transition.animateFloat(
            initialValue = 0.65f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2_400, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "idleBreathAlpha"
        )
        value
    } else {
        0.92f
    }

    val label = when {
        isTunnelOffline -> "Tunnel Offline"
        tunnelState is TunnelState.Online -> "DroidMCP Live"
        tunnelState is TunnelState.Connecting -> "Connecting"
        else -> "DroidMCP"
    }

    Row(
        modifier = Modifier
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("agent_pill_idle"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .graphicsLayer { alpha = breathAlpha }
                .clip(CircleShape)
                .background(accentColor)
        )
        Spacer(modifier = Modifier.width(7.dp))
        Icon(
            imageVector = Icons.Default.SmartToy,
            contentDescription = "DroidMCP Agent Idle",
            tint = accentColor,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ExecutingPillContent(
    pill: AgentPillState.Executing,
    colors: PillColors,
    accentColor: Color,
    animate: Boolean
) {
    val sweepStartAngle = if (animate) {
        val transition = rememberInfiniteTransition(label = "execArc")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_050, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "execArcAngle"
        )
        angle
    } else {
        270f
    }

    val subtitle = pill.argsOneLiner.ifBlank { pill.summary }

    Row(
        modifier = Modifier
            .widthIn(min = 200.dp, max = 336.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("agent_pill_executing"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Rotating indeterminate progress arc (zero allocations in draw phase)
        Canvas(modifier = Modifier.size(20.dp)) {
            val strokePx = 2.2.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            drawArc(
                color = colors.ringTrack,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            drawArc(
                color = accentColor,
                startAngle = sweepStartAngle,
                sweepAngle = 115f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = pill.toolName,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        // Isolated elapsed-time ticker subcomposable so outer pill never recomposes on tick
        ExecutingElapsedTicker(
            startedAtMs = pill.startedAtMs,
            textColor = accentColor
        )
    }
}

@Composable
private fun ExecutingElapsedTicker(
    startedAtMs: Long,
    textColor: Color
) {
    var elapsedMs by remember(startedAtMs) {
        mutableLongStateOf((System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L))
    }

    LaunchedEffect(startedAtMs) {
        while (true) {
            elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
            delay(250L)
        }
    }

    if (elapsedMs >= 1_000L) {
        val secs = elapsedMs / 1_000L
        val tenths = (elapsedMs % 1_000L) / 100L
        Text(
            text = "${secs}.${tenths}s",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = textColor,
            modifier = Modifier.testTag("agent_pill_elapsed_ticker")
        )
    }
}

@Composable
private fun AwaitingHitlPillContent(
    request: HitlRequest,
    colors: PillColors,
    accentColor: Color,
    reducedMotion: Boolean,
    onDecision: (HitlDecision) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp)
            .testTag("agent_pill_hitl")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = "Approval Required",
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Approve MCP Action",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = request.toolName,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            // Isolated countdown ring so remaining time ticks do not recompose the buttons
            HitlCountdownRing(
                requestId = request.requestId,
                timeoutSec = request.timeoutSec,
                accentColor = accentColor,
                trackColor = colors.ringTrack,
                reducedMotion = reducedMotion
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = request.summary,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = colors.primaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (request.argsPreview.isNotBlank() && request.argsPreview != "{}") {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = request.argsPreview,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                color = colors.executingAccent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.codeBackground)
                    .border(1.dp, colors.codeBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { onDecision(HitlDecision.DENY) },
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 48.dp)
                    .testTag("hitl_deny_button"),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                shape = RoundedCornerShape(14.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, colors.denyBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.denyContent)
            ) {
                Icon(Icons.Default.Close, contentDescription = "Deny", modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Deny", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Button(
                onClick = { onDecision(HitlDecision.ALLOW_ONCE) },
                modifier = Modifier
                    .weight(1.15f)
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 48.dp)
                    .testTag("hitl_allow_once_button"),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.allowOnceContainer,
                    contentColor = colors.allowOnceContent
                )
            ) {
                Icon(Icons.Default.Check, contentDescription = "Allow once", modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Allow once", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Button(
                onClick = { onDecision(HitlDecision.ALLOW_5_MIN) },
                modifier = Modifier
                    .weight(1.15f)
                    .minimumInteractiveComponentSize()
                    .heightIn(min = 48.dp)
                    .testTag("hitl_allow_5min_button"),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.allow5MinContainer,
                    contentColor = colors.allow5MinContent
                )
            ) {
                Icon(Icons.Default.Timer, contentDescription = "Allow 5 minutes", modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("5 min", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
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
    var remainingFraction by remember(requestId) { mutableFloatStateOf(1f) }
    val clampedTimeoutSec = timeoutSec.coerceAtLeast(1)

    LaunchedEffect(requestId) {
        val totalMs = clampedTimeoutSec * 1_000L
        val started = System.currentTimeMillis()
        val tickMs = if (reducedMotion) 250L else 60L
        while (remainingFraction > 0f) {
            val elapsed = System.currentTimeMillis() - started
            remainingFraction = (1f - elapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
            delay(tickMs)
        }
    }

    val remainingSeconds = kotlin.math.ceil(remainingFraction * clampedTimeoutSec).toInt().coerceAtLeast(0)

    Box(
        modifier = Modifier
            .size(38.dp)
            .testTag("hitl_countdown_ring"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 3.dp.toPx()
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
                sweepAngle = 360f * remainingFraction,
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
                fontWeight = FontWeight.Bold
            ),
            color = accentColor
        )
    }
}

@Composable
private fun ErrorPillContent(
    pill: AgentPillState.Error,
    colors: PillColors
) {
    Row(
        modifier = Modifier
            .widthIn(min = 200.dp, max = 336.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("agent_pill_error"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.ErrorOutline,
            contentDescription = "Agent Error",
            tint = colors.errorAccent,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "ERR ${pill.code}",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = colors.errorAccent,
                maxLines = 1
            )
            Text(
                text = pill.message,
                style = MaterialTheme.typography.labelSmall,
                color = colors.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
