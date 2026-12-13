package com.droidmcp.agent.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPasteSearch
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveRedEye
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.live.AudioLevelSnapshot
import com.droidmcp.agent.live.GeminiLiveUiState
import com.droidmcp.agent.live.InstantScreenAction
import com.droidmcp.agent.live.LiveSessionStatus
import com.droidmcp.agent.ui.theme.tactilePressScale
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Crisp frosted optical-glass Floating Voice Control HUD rendered over a sharp, unblurred screen.
 *
 * Features:
 * - Subtle 1-line auto-fading Live Caption & tool status chip above the dock.
 * - Vision (Eye) control: 1-tap "See Screen" frame stream; long-press toggles Live Watch (~0.5 FPS).
 * - Hands-Free VAD mute toggle OR Hold-to-Talk Push-to-Talk gesture when PTT mode is enabled.
 * - Collapsed mini-orb long-press opens a compact frosted Instant Screen Actions menu
 *   (Summarize, Translate, Draft Reply, Extract Details).
 * - Every clickable/combinedClickable specifies explicit `interactionSource` + `indication`.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun FloatingGeminiLiveDockContent(
    liveState: GeminiLiveUiState,
    collapsed: Boolean,
    textInputExpanded: Boolean,
    audioLevelsFlow: StateFlow<AudioLevelSnapshot>? = null,
    pendingHitl: AgentPillState.AwaitingHitl? = null,
    onToggleCollapsed: () -> Unit,
    onSetTextInputExpanded: (Boolean) -> Unit,
    onToggleMicMute: () -> Unit,
    onPttPressChange: (Boolean) -> Unit = {},
    onTogglePause: () -> Unit,
    onStopOrReconnect: () -> Unit,
    onToggleSpeakerMute: () -> Unit,
    onInterrupt: () -> Unit,
    onCaptureScreen: () -> Unit = {},
    onToggleLiveWatch: () -> Unit = {},
    onRunInstantAction: (InstantScreenAction) -> Unit = {},
    onSendText: (String) -> Unit,
    onOpenLiveScreen: () -> Unit,
    onDragBy: (dxPx: Float, dyPx: Float) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    var draftPrompt by remember { mutableStateOf("") }
    var miniActionsMenuOpen by remember { mutableStateOf(false) }

    // Auto-fading 1-line live caption state
    var captionVisible by remember { mutableStateOf(false) }
    LaunchedEffect(liveState.lastCaptionUpdatedMs, liveState.activeToolName) {
        if (liveState.activeToolName != null) {
            captionVisible = true
        } else if (liveState.lastCaptionLine.isNotBlank() && liveState.lastCaptionUpdatedMs > 0L) {
            captionVisible = true
            delay(4_500L)
            captionVisible = false
        } else {
            captionVisible = false
        }
    }

    LaunchedEffect(collapsed) {
        if (!collapsed) miniActionsMenuOpen = false
    }

    LaunchedEffect(textInputExpanded) {
        if (textInputExpanded) {
            delay(80L)
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }

    val voicePalette = rememberVoiceGlassPalette()
    val statusAccent = when {
        liveState.isPttHolding -> voicePalette.accentTeal
        liveState.liveWatchEnabled -> voicePalette.accentTeal
        liveState.status == LiveSessionStatus.SPEAKING -> voicePalette.accentTeal
        liveState.status == LiveSessionStatus.LISTENING -> voicePalette.accentBlue
        liveState.status == LiveSessionStatus.EXECUTING_TOOL -> voicePalette.accentMint
        liveState.status == LiveSessionStatus.CONNECTING -> voicePalette.primaryText
        liveState.status == LiveSessionStatus.PAUSED -> voicePalette.accentAmber
        liveState.status == LiveSessionStatus.ERROR -> voicePalette.accentRed
        else -> voicePalette.primaryText
    }

    val hudTintAlpha = if (voicePalette.isDark) 0.88f else 0.94f

    AnimatedContent(
        targetState = collapsed,
        transitionSpec = {
            (fadeIn() + scaleIn(initialScale = 0.90f, animationSpec = spring(stiffness = Spring.StiffnessMedium))) togetherWith
                (fadeOut() + scaleOut(targetScale = 0.90f))
        },
        label = "floatingHudCollapse",
        modifier = modifier
    ) { isCollapsed ->
        if (isCollapsed) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(4.dp)
            ) {
                if (pendingHitl != null) {
                    FloatingHitlApprovalPill(hitl = pendingHitl)
                }

                // Context-Aware Mini-Orb Long-Press ("Instant Screen Actions")
                AnimatedVisibility(
                    visible = miniActionsMenuOpen,
                    enter = fadeIn() + scaleIn(initialScale = 0.92f) + expandVertically(),
                    exit = fadeOut() + scaleOut(targetScale = 0.92f) + shrinkVertically()
                ) {
                    LiquidGlassCard(
                        cornerRadius = 20.dp,
                        accentColor = voicePalette.accentBlue,
                        tintAlphaOverride = if (voicePalette.isDark) 0.92f else 0.96f,
                        modifier = Modifier
                            .widthIn(min = 216.dp, max = 264.dp)
                            .testTag("floating_instant_actions_menu")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.widthIn(min = 196.dp)
                            ) {
                                Text(
                                    text = "SCREEN ACTIONS",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.7.sp
                                    ),
                                    color = voicePalette.mutedText
                                )
                                val openFullInteraction = remember { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .combinedClickable(
                                            role = Role.Button,
                                            interactionSource = openFullInteraction,
                                            indication = ripple(bounded = true, color = voicePalette.rippleColor),
                                            onClick = {
                                                miniActionsMenuOpen = false
                                                onOpenLiveScreen()
                                            }
                                        )
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                        .testTag("floating_instant_open_app")
                                ) {
                                    Text(
                                        text = "OPEN APP",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 8.5.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = voicePalette.accentBlue
                                    )
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                InstantActionPill(
                                    icon = Icons.Default.AutoAwesome,
                                    label = InstantScreenAction.SUMMARIZE.label,
                                    accent = voicePalette.accentBlue,
                                    testTag = "instant_action_summarize",
                                    onClick = {
                                        miniActionsMenuOpen = false
                                        onRunInstantAction(InstantScreenAction.SUMMARIZE)
                                    }
                                )
                                InstantActionPill(
                                    icon = Icons.Default.Translate,
                                    label = InstantScreenAction.TRANSLATE.label,
                                    accent = voicePalette.accentTeal,
                                    testTag = "instant_action_translate",
                                    onClick = {
                                        miniActionsMenuOpen = false
                                        onRunInstantAction(InstantScreenAction.TRANSLATE)
                                    }
                                )
                                InstantActionPill(
                                    icon = Icons.AutoMirrored.Filled.Reply,
                                    label = InstantScreenAction.DRAFT_REPLY.label,
                                    accent = voicePalette.accentMint,
                                    testTag = "instant_action_draft_reply",
                                    onClick = {
                                        miniActionsMenuOpen = false
                                        onRunInstantAction(InstantScreenAction.DRAFT_REPLY)
                                    }
                                )
                                InstantActionPill(
                                    icon = Icons.Default.ContentPasteSearch,
                                    label = InstantScreenAction.EXTRACT_DETAILS.label,
                                    accent = voicePalette.accentAmber,
                                    testTag = "instant_action_extract",
                                    onClick = {
                                        miniActionsMenuOpen = false
                                        onRunInstantAction(InstantScreenAction.EXTRACT_DETAILS)
                                    }
                                )
                            }
                        }
                    }
                }

                // Collapsed Mini-Orb
                val miniInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .tactilePressScale(0.92f, miniInteraction)
                        .size(54.dp)
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() }
                            ) { change, dragAmount ->
                                change.consume()
                                onDragBy(dragAmount.x, dragAmount.y)
                            }
                        }
                        .clip(CircleShape)
                        .liquidGlassSurface(
                            cornerRadius = 27.dp,
                            tintColor = voicePalette.glassFill,
                            tintAlpha = hudTintAlpha,
                            highlightAccent = statusAccent,
                            highlightStrength = 0.36f
                        )
                        .semantics { contentDescription = "Expand Voice Control HUD. Long press for Instant Screen Actions." }
                        .combinedClickable(
                            role = Role.Button,
                            interactionSource = miniInteraction,
                            indication = ripple(bounded = true, color = voicePalette.rippleColor),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (miniActionsMenuOpen) {
                                    miniActionsMenuOpen = false
                                } else {
                                    onToggleCollapsed()
                                }
                            },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                miniActionsMenuOpen = !miniActionsMenuOpen
                            }
                        )
                        .testTag("floating_live_mini_orb"),
                    contentAlignment = Alignment.Center
                ) {
                    VoiceControlVisualizer(
                        status = liveState.status,
                        inputLevel = liveState.inputAudioLevel,
                        outputLevel = liveState.outputAudioLevel,
                        activeToolName = null,
                        size = 42.dp,
                        compact = true,
                        audioLevelsFlow = audioLevelsFlow
                    )
                    if (liveState.liveWatchEnabled) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(voicePalette.accentTeal)
                        )
                    }
                }
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .testTag("floating_live_dock")
            ) {
                // Fallback HITL Approval Pill (only shown when top AgentPill overlay is disabled/detached)
                AnimatedVisibility(
                    visible = pendingHitl != null,
                    enter = fadeIn(tween(150, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.95f, animationSpec = tween(165, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(100)) +
                        scaleOut(targetScale = 0.95f, animationSpec = tween(100))
                ) {
                    pendingHitl?.let { FloatingHitlApprovalPill(hitl = it) }
                }

                // Subtle 1-Line Live Caption & Tool Status Chip (auto-fades after idle)
                AnimatedVisibility(
                    visible = captionVisible && liveState.lastCaptionLine.isNotBlank() && !textInputExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    LiquidGlassCard(
                        cornerRadius = 999.dp,
                        accentColor = if (liveState.activeToolName != null) voicePalette.accentMint else voicePalette.accentBlue,
                        tintAlphaOverride = if (voicePalette.isDark) 0.86f else 0.94f,
                        modifier = Modifier
                            .widthIn(max = 312.dp)
                            .testTag("floating_live_caption_chip")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (liveState.activeToolName != null) voicePalette.accentMint else voicePalette.accentTeal)
                            )
                            Text(
                                text = liveState.lastCaptionLine,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = voicePalette.primaryText.copy(alpha = 0.92f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Instant Barge-In pill when speaking
                AnimatedVisibility(
                    visible = liveState.status == LiveSessionStatus.SPEAKING && !textInputExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    LiquidGlassPillButton(
                        text = "INTERRUPT",
                        leadingIcon = Icons.Default.StopCircle,
                        onClick = onInterrupt,
                        accentColor = voicePalette.accentAmber,
                        highlighted = true,
                        testTag = "floating_live_interrupt_button"
                    )
                }

                // Inline quick silent prompt field
                AnimatedVisibility(
                    visible = textInputExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    LiquidGlassCard(
                        cornerRadius = 24.dp,
                        accentColor = voicePalette.accentBlue,
                        tintAlphaOverride = if (voicePalette.isDark) 0.92f else 0.96f,
                        modifier = Modifier
                            .widthIn(min = 276.dp, max = 330.dp)
                            .testTag("floating_live_text_bar")
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BasicTextField(
                                value = draftPrompt,
                                onValueChange = { draftPrompt = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    color = voicePalette.primaryText,
                                    fontSize = 13.sp
                                ),
                                cursorBrush = SolidColor(voicePalette.accentBlue),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(
                                    onSend = {
                                        val clean = draftPrompt.trim()
                                        if (clean.isNotEmpty()) {
                                            onSendText(clean)
                                            draftPrompt = ""
                                            onSetTextInputExpanded(false)
                                        }
                                    }
                                ),
                                decorationBox = { inner ->
                                    if (draftPrompt.isEmpty()) {
                                        Text(
                                            text = "Send silent command…",
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                            color = voicePalette.mutedText
                                        )
                                    }
                                    inner()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(focusRequester)
                                    .testTag("floating_live_text_input")
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            LiquidGlassIconButton(
                                icon = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send command to Voice Control",
                                onClick = {
                                    val clean = draftPrompt.trim()
                                    if (clean.isNotEmpty()) {
                                        onSendText(clean)
                                        draftPrompt = ""
                                        onSetTextInputExpanded(false)
                                    }
                                },
                                size = 34.dp,
                                iconSize = 15.dp,
                                active = draftPrompt.isNotBlank(),
                                enabled = draftPrompt.isNotBlank(),
                                accentColor = voicePalette.accentBlue,
                                testTag = "floating_live_send_button"
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            LiquidGlassIconButton(
                                icon = Icons.Default.Close,
                                contentDescription = "Dismiss command input",
                                onClick = { onSetTextInputExpanded(false) },
                                size = 34.dp,
                                iconSize = 15.dp,
                                accentColor = voicePalette.primaryText,
                                testTag = "floating_live_text_close_button"
                            )
                        }
                    }
                }

                // Main Compact Frosted-Glass Capsule HUD
                LiquidGlassCard(
                    cornerRadius = 28.dp,
                    accentColor = null,
                    tintAlphaOverride = hudTintAlpha,
                    modifier = Modifier
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() }
                            ) { change, dragAmount ->
                                change.consume()
                                onDragBy(dragAmount.x, dragAmount.y)
                            }
                        }
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        // Top micro header: open full screen | handle + status | collapse
                        val openInteraction = remember { MutableInteractionSource() }
                        val collapseInteraction = remember { MutableInteractionSource() }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(bottom = 5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .semantics { contentDescription = "Open full Voice Control screen" }
                                    .combinedClickable(
                                        role = Role.Button,
                                        interactionSource = openInteraction,
                                        indication = ripple(bounded = true, color = voicePalette.rippleColor),
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onOpenLiveScreen()
                                        }
                                    )
                                    .testTag("floating_live_open_app_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.OpenInFull,
                                    contentDescription = null,
                                    tint = voicePalette.primaryText.copy(alpha = 0.68f),
                                    modifier = Modifier.size(13.dp)
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(statusAccent)
                                )
                                val statusText = when {
                                    liveState.isReconnecting -> "RECONNECTING"
                                    liveState.liveWatchEnabled -> "WATCH LIVE"
                                    liveState.isPttHolding -> "TALKING"
                                    liveState.pushToTalkEnabled -> "HOLD MIC"
                                    else -> liveState.activeToolName ?: liveState.status.label
                                }
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.6.sp
                                    ),
                                    color = voicePalette.primaryText.copy(alpha = 0.88f),
                                    maxLines = 1
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .semantics { contentDescription = "Minimize Voice Control HUD" }
                                    .combinedClickable(
                                        role = Role.Button,
                                        interactionSource = collapseInteraction,
                                        indication = ripple(bounded = true, color = voicePalette.rippleColor),
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onSetTextInputExpanded(false)
                                            onToggleCollapsed()
                                        }
                                    )
                                    .testTag("floating_live_collapse_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = voicePalette.primaryText.copy(alpha = 0.74f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        // 6 Crisp Minimal Liquid Glass Controls: Mic/PTT, Vision, Center Orb, Pause, Text, Speaker
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (liveState.pushToTalkEnabled) {
                                // Push-to-Talk Hold Mic button
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .liquidGlassSurface(
                                            cornerRadius = 20.dp,
                                            tintColor = voicePalette.glassFill,
                                            tintAlpha = 0.82f,
                                            highlightAccent = if (liveState.isPttHolding) voicePalette.accentTeal else voicePalette.accentBlue,
                                            highlightStrength = if (liveState.isPttHolding) 0.56f else 0.24f
                                        )
                                        .semantics { contentDescription = "Hold to talk" }
                                        .pointerInput(liveState.isConnected, liveState.isPaused) {
                                            detectTapGestures(
                                                onPress = {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onPttPressChange(true)
                                                    try {
                                                        tryAwaitRelease()
                                                    } finally {
                                                        onPttPressChange(false)
                                                    }
                                                }
                                            )
                                        }
                                        .testTag("floating_live_ptt_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Mic,
                                        contentDescription = null,
                                        tint = if (liveState.isPttHolding) voicePalette.accentTeal else voicePalette.primaryText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else {
                                LiquidGlassIconButton(
                                    icon = if (liveState.micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                    contentDescription = if (liveState.micMuted) "Unmute Microphone" else "Mute Microphone",
                                    onClick = onToggleMicMute,
                                    size = 40.dp,
                                    iconSize = 18.dp,
                                    active = liveState.isConnected && !liveState.micMuted && !liveState.isPaused,
                                    accentColor = if (liveState.micMuted) voicePalette.accentAmber else voicePalette.accentBlue,
                                    tintColor = if (liveState.micMuted) voicePalette.accentAmber else voicePalette.primaryText,
                                    testTag = "floating_live_mic_button"
                                )
                            }

                            // Vision (Eye): Tap = See Screen once; Long-press = Toggle Live Watch (~0.5 FPS)
                            val visionInteraction = remember { MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .tactilePressScale(0.92f, visionInteraction)
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .liquidGlassSurface(
                                        cornerRadius = 20.dp,
                                        tintColor = voicePalette.glassFill,
                                        tintAlpha = 0.80f,
                                        highlightAccent = if (liveState.liveWatchEnabled) voicePalette.accentTeal else voicePalette.accentBlue,
                                        highlightStrength = if (liveState.liveWatchEnabled) 0.52f else 0.22f
                                    )
                                    .semantics {
                                        contentDescription = if (liveState.liveWatchEnabled) {
                                            "Live Watch enabled. Tap to send screen frame, long press to disable Live Watch."
                                        } else {
                                            "See screen. Tap once to share screen, long press to toggle Live Watch."
                                        }
                                    }
                                    .combinedClickable(
                                        role = Role.Button,
                                        interactionSource = visionInteraction,
                                        indication = ripple(bounded = true, color = voicePalette.rippleColor),
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onCaptureScreen()
                                        },
                                        onLongClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onToggleLiveWatch()
                                        }
                                    )
                                    .testTag("floating_live_vision_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.RemoveRedEye,
                                    contentDescription = null,
                                    tint = if (liveState.liveWatchEnabled) voicePalette.accentTeal else voicePalette.primaryText,
                                    modifier = Modifier.size(18.dp)
                                )
                                if (liveState.liveWatchEnabled) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(voicePalette.accentTeal)
                                    )
                                }
                            }

                            // Center reactive waveform button (tap to stop/reconnect, long-press to collapse)
                            val centerInteraction = remember { MutableInteractionSource() }
                            val isActive = liveState.isConnected || liveState.status == LiveSessionStatus.CONNECTING
                            Box(
                                modifier = Modifier
                                    .tactilePressScale(0.91f, centerInteraction)
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .liquidGlassSurface(
                                        cornerRadius = 23.dp,
                                        tintColor = voicePalette.glassFill,
                                        tintAlpha = 0.80f,
                                        highlightAccent = if (isActive) voicePalette.accentRed else voicePalette.accentBlue,
                                        highlightStrength = if (isActive) 0.42f else 0.34f
                                    )
                                    .semantics {
                                        contentDescription = if (isActive) {
                                            "Stop Voice Control session. Long press to minimize HUD."
                                        } else {
                                            "Reconnect Voice Control session"
                                        }
                                    }
                                    .combinedClickable(
                                        role = Role.Button,
                                        interactionSource = centerInteraction,
                                        indication = ripple(bounded = true, color = voicePalette.rippleColor),
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onStopOrReconnect()
                                        },
                                        onLongClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onSetTextInputExpanded(false)
                                            onToggleCollapsed()
                                        }
                                    )
                                    .testTag("floating_live_center_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                VoiceControlVisualizer(
                                    status = liveState.status,
                                    inputLevel = liveState.inputAudioLevel,
                                    outputLevel = liveState.outputAudioLevel,
                                    activeToolName = null,
                                    size = 38.dp,
                                    compact = true,
                                    audioLevelsFlow = audioLevelsFlow
                                )
                            }

                            LiquidGlassIconButton(
                                icon = if (liveState.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = if (liveState.isPaused) "Resume Voice Control" else "Pause Voice Control",
                                onClick = onTogglePause,
                                size = 40.dp,
                                iconSize = 18.dp,
                                active = liveState.isPaused,
                                enabled = liveState.isConnected,
                                accentColor = voicePalette.accentAmber,
                                tintColor = if (liveState.isPaused) voicePalette.accentAmber else voicePalette.primaryText,
                                testTag = "floating_live_pause_button"
                            )

                            LiquidGlassIconButton(
                                icon = Icons.Default.Keyboard,
                                contentDescription = "Toggle silent text input",
                                onClick = { onSetTextInputExpanded(!textInputExpanded) },
                                size = 40.dp,
                                iconSize = 18.dp,
                                active = textInputExpanded,
                                accentColor = voicePalette.accentBlue,
                                testTag = "floating_live_text_button"
                            )

                            LiquidGlassIconButton(
                                icon = if (liveState.speakerMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (liveState.speakerMuted) "Unmute Speaker" else "Mute Speaker",
                                onClick = onToggleSpeakerMute,
                                size = 40.dp,
                                iconSize = 18.dp,
                                active = liveState.speakerMuted,
                                accentColor = voicePalette.accentAmber,
                                tintColor = if (liveState.speakerMuted) voicePalette.accentAmber else voicePalette.primaryText,
                                testTag = "floating_live_speaker_button"
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InstantActionPill(
    icon: ImageVector,
    label: String,
    accent: Color,
    testTag: String,
    onClick: () -> Unit
) {
    val voicePalette = rememberVoiceGlassPalette()
    val interaction = remember { MutableInteractionSource() }
    val shape = remember { RoundedCornerShape(12.dp) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .tactilePressScale(0.94f, interaction)
            .clip(shape)
            .background(accent.copy(alpha = if (voicePalette.isDark) 0.14f else 0.12f))
            .border(1.dp, accent.copy(alpha = 0.34f), shape)
            .combinedClickable(
                role = Role.Button,
                interactionSource = interaction,
                indication = ripple(bounded = true, color = accent.copy(alpha = 0.45f)),
                onClick = onClick
            )
            .padding(horizontal = 9.dp, vertical = 6.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = voicePalette.primaryText
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FloatingHitlApprovalPill(
    hitl: AgentPillState.AwaitingHitl
) {
    val voicePalette = rememberVoiceGlassPalette()
    val haptics = LocalHapticFeedback.current
    val approveInteraction = remember { MutableInteractionSource() }
    val blockInteraction = remember { MutableInteractionSource() }
    val btnShape = remember { RoundedCornerShape(12.dp) }

    LiquidGlassCard(
        cornerRadius = 20.dp,
        accentColor = voicePalette.accentAmber,
        tintAlphaOverride = if (voicePalette.isDark) 0.94f else 0.97f,
        modifier = Modifier
            .width(308.dp)
            .testTag("floating_hitl_approval_pill")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = "Approval required",
                    tint = voicePalette.accentAmber,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "APPROVAL REQUIRED • ${hitl.request.toolName}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp
                    ),
                    color = voicePalette.accentAmber,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = hitl.request.summary,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = voicePalette.primaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .tactilePressScale(0.95f, blockInteraction)
                        .clip(btnShape)
                        .background(voicePalette.accentRed.copy(alpha = if (voicePalette.isDark) 0.18f else 0.12f))
                        .border(1.dp, voicePalette.accentRed.copy(alpha = 0.45f), btnShape)
                        .combinedClickable(
                            role = Role.Button,
                            interactionSource = blockInteraction,
                            indication = ripple(bounded = true, color = voicePalette.accentRed.copy(alpha = 0.45f)),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                hitl.onDecision(HitlDecision.DENY)
                            }
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("floating_hitl_deny_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = null,
                        tint = voicePalette.accentRed,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "BLOCK",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = voicePalette.accentRed
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .tactilePressScale(0.95f, approveInteraction)
                        .clip(btnShape)
                        .background(voicePalette.accentMint.copy(alpha = if (voicePalette.isDark) 0.22f else 0.14f))
                        .border(1.dp, voicePalette.accentMint.copy(alpha = 0.50f), btnShape)
                        .combinedClickable(
                            role = Role.Button,
                            interactionSource = approveInteraction,
                            indication = ripple(bounded = true, color = voicePalette.accentMint.copy(alpha = 0.45f)),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                hitl.onDecision(HitlDecision.ALLOW_ONCE)
                            }
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("floating_hitl_approve_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = voicePalette.accentMint,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "APPROVE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = voicePalette.accentMint
                    )
                }
            }
        }
    }
}

