package com.droidmcp.agent.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.StopCircle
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.live.GeminiLiveUiState
import com.droidmcp.agent.live.LiveSessionStatus
import com.droidmcp.agent.ui.theme.tactilePressScale
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.delay

/**
 * Hardware-native, draggable, collapsible Liquid Glass Floating Voice Control HUD rendered over
 * other apps during an active Voice Control session.
 *
 * Crash-safety guarantees:
 * - Every `clickable` / `combinedClickable` supplies explicit `interactionSource` + `indication`.
 * - [VoiceControlVisualizer] and [liquidGlassSurface] guard against `<= 1px` frames during collapse.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FloatingGeminiLiveDockContent(
    liveState: GeminiLiveUiState,
    collapsed: Boolean,
    textInputExpanded: Boolean,
    hardwareBlurEnabled: Boolean = false,
    onToggleCollapsed: () -> Unit,
    onSetTextInputExpanded: (Boolean) -> Unit,
    onToggleMicMute: () -> Unit,
    onTogglePause: () -> Unit,
    onStopOrReconnect: () -> Unit,
    onToggleSpeakerMute: () -> Unit,
    onInterrupt: () -> Unit,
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

    LaunchedEffect(textInputExpanded) {
        if (textInputExpanded) {
            delay(80L)
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }

    val statusAccent = when (liveState.status) {
        LiveSessionStatus.SPEAKING -> VoiceAccentTeal
        LiveSessionStatus.LISTENING -> VoiceAccentBlue
        LiveSessionStatus.EXECUTING_TOOL -> VoiceAccentMint
        LiveSessionStatus.CONNECTING -> VoiceSilverText
        LiveSessionStatus.PAUSED -> VoiceAccentAmber
        LiveSessionStatus.ERROR -> VoiceAccentRed
        LiveSessionStatus.IDLE -> VoiceSilverText
    }

    val hudTintAlpha = if (hardwareBlurEnabled) 0.54f else 0.86f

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
            val miniInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .padding(4.dp)
                    .tactilePressScale(0.92f, miniInteraction)
                    .size(52.dp)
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
                        cornerRadius = 26.dp,
                        tintColor = VoiceGlassDarkFill,
                        tintAlpha = hudTintAlpha,
                        highlightAccent = statusAccent,
                        highlightStrength = 0.34f
                    )
                    .semantics { contentDescription = "Expand Voice Control floating controls" }
                    .combinedClickable(
                        role = Role.Button,
                        interactionSource = miniInteraction,
                        indication = ripple(bounded = true, color = Color.White.copy(alpha = 0.45f)),
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleCollapsed()
                        },
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onOpenLiveScreen()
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
                    compact = true
                )
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .testTag("floating_live_dock")
            ) {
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
                        accentColor = VoiceAccentAmber,
                        highlighted = true,
                        hardwareBlurEnabled = hardwareBlurEnabled,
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
                        accentColor = VoiceAccentBlue,
                        hardwareBlurEnabled = hardwareBlurEnabled,
                        tintAlphaOverride = if (hardwareBlurEnabled) 0.64f else 0.90f,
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
                                    color = VoiceSilverText,
                                    fontSize = 13.sp
                                ),
                                cursorBrush = SolidColor(VoiceAccentBlue),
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
                                            color = VoiceMutedText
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
                                accentColor = VoiceAccentBlue,
                                hardwareBlurEnabled = hardwareBlurEnabled,
                                testTag = "floating_live_send_button"
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            LiquidGlassIconButton(
                                icon = Icons.Default.Close,
                                contentDescription = "Dismiss command input",
                                onClick = { onSetTextInputExpanded(false) },
                                size = 34.dp,
                                iconSize = 15.dp,
                                accentColor = VoiceSilverText,
                                hardwareBlurEnabled = hardwareBlurEnabled,
                                testTag = "floating_live_text_close_button"
                            )
                        }
                    }
                }

                // Main Compact Frosted-Glass Capsule HUD
                LiquidGlassCard(
                    cornerRadius = 28.dp,
                    accentColor = null,
                    hardwareBlurEnabled = hardwareBlurEnabled,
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
                                        indication = ripple(bounded = true, color = Color.White.copy(alpha = 0.35f)),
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
                                    tint = VoiceSilverText.copy(alpha = 0.64f),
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
                                Text(
                                    text = liveState.activeToolName ?: liveState.status.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.6.sp
                                    ),
                                    color = VoiceSilverText.copy(alpha = 0.86f),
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
                                        indication = ripple(bounded = true, color = Color.White.copy(alpha = 0.35f)),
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
                                    tint = VoiceSilverText.copy(alpha = 0.72f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        // 5 Crisp Minimal Liquid Glass Controls
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LiquidGlassIconButton(
                                icon = if (liveState.micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                contentDescription = if (liveState.micMuted) "Unmute Microphone" else "Mute Microphone",
                                onClick = onToggleMicMute,
                                size = 42.dp,
                                iconSize = 18.dp,
                                active = liveState.isConnected && !liveState.micMuted && !liveState.isPaused,
                                accentColor = if (liveState.micMuted) VoiceAccentAmber else VoiceAccentBlue,
                                tintColor = if (liveState.micMuted) VoiceAccentAmber else VoiceSilverText,
                                hardwareBlurEnabled = hardwareBlurEnabled,
                                testTag = "floating_live_mic_button"
                            )

                            LiquidGlassIconButton(
                                icon = if (liveState.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = if (liveState.isPaused) "Resume Voice Control" else "Pause Voice Control",
                                onClick = onTogglePause,
                                size = 42.dp,
                                iconSize = 18.dp,
                                active = liveState.isPaused,
                                enabled = liveState.isConnected,
                                accentColor = VoiceAccentAmber,
                                tintColor = if (liveState.isPaused) VoiceAccentAmber else VoiceSilverText,
                                hardwareBlurEnabled = hardwareBlurEnabled,
                                testTag = "floating_live_pause_button"
                            )

                            // Center reactive waveform button (tap to stop/reconnect, long-press to collapse)
                            val centerInteraction = remember { MutableInteractionSource() }
                            val isActive = liveState.isConnected || liveState.status == LiveSessionStatus.CONNECTING
                            Box(
                                modifier = Modifier
                                    .tactilePressScale(0.91f, centerInteraction)
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .liquidGlassSurface(
                                        cornerRadius = 24.dp,
                                        tintColor = VoiceGlassDarkFill,
                                        tintAlpha = if (hardwareBlurEnabled) 0.56f else 0.78f,
                                        highlightAccent = if (isActive) VoiceAccentRed else VoiceAccentBlue,
                                        highlightStrength = 0.36f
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
                                        indication = ripple(bounded = true, color = Color.White.copy(alpha = 0.45f)),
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
                                    size = 40.dp,
                                    compact = true
                                )
                                if (isActive) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(3.dp)
                                            .size(14.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xD60C1018)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = null,
                                            tint = VoiceAccentRed,
                                            modifier = Modifier.size(9.dp)
                                        )
                                    }
                                }
                            }

                            LiquidGlassIconButton(
                                icon = Icons.Default.Keyboard,
                                contentDescription = "Toggle silent text input",
                                onClick = { onSetTextInputExpanded(!textInputExpanded) },
                                size = 42.dp,
                                iconSize = 18.dp,
                                active = textInputExpanded,
                                accentColor = VoiceAccentBlue,
                                hardwareBlurEnabled = hardwareBlurEnabled,
                                testTag = "floating_live_text_button"
                            )

                            LiquidGlassIconButton(
                                icon = if (liveState.speakerMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (liveState.speakerMuted) "Unmute Speaker" else "Mute Speaker",
                                onClick = onToggleSpeakerMute,
                                size = 42.dp,
                                iconSize = 18.dp,
                                active = liveState.speakerMuted,
                                accentColor = VoiceAccentAmber,
                                tintColor = if (liveState.speakerMuted) VoiceAccentAmber else VoiceSilverText,
                                hardwareBlurEnabled = hardwareBlurEnabled,
                                testTag = "floating_live_speaker_button"
                            )
                        }
                    }
                }
            }
        }
    }
}
