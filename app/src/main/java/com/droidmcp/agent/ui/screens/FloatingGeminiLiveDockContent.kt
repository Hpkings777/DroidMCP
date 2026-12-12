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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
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
 * Compact, draggable, collapsible optical-glass floating control dock rendered over other apps
 * while a Gemini Live session is active. Matches the exact refraction glass language of
 * [GeminiLiveScreen].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FloatingGeminiLiveDockContent(
    liveState: GeminiLiveUiState,
    collapsed: Boolean,
    textInputExpanded: Boolean,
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
        LiveSessionStatus.SPEAKING -> GeminiCyan
        LiveSessionStatus.LISTENING -> GeminiBlue
        LiveSessionStatus.EXECUTING_TOOL -> GeminiEmerald
        LiveSessionStatus.CONNECTING -> GeminiViolet
        LiveSessionStatus.PAUSED -> GeminiAmber
        LiveSessionStatus.ERROR -> GeminiCrimson
        LiveSessionStatus.IDLE -> GeminiBlue
    }

    AnimatedContent(
        targetState = collapsed,
        transitionSpec = {
            (fadeIn() + scaleIn(initialScale = 0.88f, animationSpec = spring(stiffness = Spring.StiffnessMedium))) togetherWith
                (fadeOut() + scaleOut(targetScale = 0.88f))
        },
        label = "floatingDockCollapse",
        modifier = modifier
    ) { isCollapsed ->
        if (isCollapsed) {
            // Tiny draggable optical-glass Live Mini Orb chip (never blocks underlying app nav bars)
            val miniInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .padding(6.dp)
                    .tactilePressScale(0.92f, miniInteraction)
                    .size(56.dp)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragEnd = { onDragEnd() },
                            onDragCancel = { onDragEnd() }
                        ) { change, dragAmount ->
                            change.consume()
                            onDragBy(dragAmount.x, dragAmount.y)
                        }
                    }
                    .drawWithCache {
                        val r = size.minDimension / 2f
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val glassBg = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF152038).copy(alpha = 0.88f),
                                Color(0xFF060912).copy(alpha = 0.92f)
                            ),
                            center = c,
                            radius = r
                        )
                        val fresnel = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.72f),
                                statusAccent.copy(alpha = 0.65f),
                                GeminiViolet.copy(alpha = 0.40f),
                                Color.White.copy(alpha = 0.32f)
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height)
                        )
                        val strokePx = 1.3.dp.toPx()
                        onDrawBehind {
                            drawCircle(brush = glassBg, radius = r, center = c)
                            drawCircle(
                                brush = fresnel,
                                radius = r - strokePx / 2f,
                                center = c,
                                style = Stroke(width = strokePx)
                            )
                        }
                    }
                    .clip(CircleShape)
                    .semantics { contentDescription = "Expand Gemini Live Floating Controls" }
                    .combinedClickable(
                        interactionSource = miniInteraction,
                        indication = ripple(bounded = true, color = statusAccent),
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
                GeminiLiveFluidOrb(
                    status = liveState.status,
                    inputLevel = liveState.inputAudioLevel,
                    outputLevel = liveState.outputAudioLevel,
                    activeToolName = null,
                    size = 46.dp
                )
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("floating_live_dock")
            ) {
                // Instant Barge-In chip when Gemini is actively speaking
                AnimatedVisibility(
                    visible = liveState.status == LiveSessionStatus.SPEAKING && !textInputExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    OpticalGlassPillButton(
                        text = "INTERRUPT",
                        leadingIcon = Icons.Default.StopCircle,
                        onClick = onInterrupt,
                        accentColor = GeminiAmber,
                        highlighted = true,
                        testTag = "floating_live_interrupt_button"
                    )
                }

                // Quick 1-line optical glass TEXT prompt field (requests window focus only while visible)
                AnimatedVisibility(
                    visible = textInputExpanded,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    OpticalGlassCard(
                        cornerRadius = 999.dp,
                        accentColor = GeminiViolet,
                        modifier = Modifier
                            .widthIn(min = 280.dp, max = 336.dp)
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
                                    color = Color.White,
                                    fontSize = 13.sp
                                ),
                                cursorBrush = SolidColor(GeminiCyan),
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
                                            text = "Tell Gemini silently…",
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                            color = Color.White.copy(alpha = 0.48f)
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
                            OpticalGlassLensButton(
                                icon = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send prompt to Gemini Live",
                                onClick = {
                                    val clean = draftPrompt.trim()
                                    if (clean.isNotEmpty()) {
                                        onSendText(clean)
                                        draftPrompt = ""
                                        onSetTextInputExpanded(false)
                                    }
                                },
                                size = 36.dp,
                                iconSize = 16.dp,
                                active = draftPrompt.isNotBlank(),
                                enabled = draftPrompt.isNotBlank(),
                                accentColor = GeminiCyan,
                                testTag = "floating_live_send_button"
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            OpticalGlassLensButton(
                                icon = Icons.Default.Close,
                                contentDescription = "Dismiss prompt input",
                                onClick = { onSetTextInputExpanded(false) },
                                size = 34.dp,
                                iconSize = 15.dp,
                                accentColor = Color.White,
                                testTag = "floating_live_text_close_button"
                            )
                        }
                    }
                }

                // Main Compact Floating Optical-Glass 5-Button Control Pill
                OpticalGlassCard(
                    cornerRadius = 32.dp,
                    accentColor = statusAccent,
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
                        // Subtle top header strip: open full app | drag handle + status | minimize chevron
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(bottom = 4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .semantics { contentDescription = "Open full Gemini Live screen" }
                                    .combinedClickable(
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
                                    tint = Color.White.copy(alpha = 0.62f),
                                    modifier = Modifier.size(13.dp)
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(26.dp)
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(Color.White.copy(alpha = 0.34f))
                                )
                                Text(
                                    text = liveState.activeToolName ?: liveState.status.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.5.sp
                                    ),
                                    color = statusAccent.copy(alpha = 0.92f),
                                    maxLines = 1
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .semantics { contentDescription = "Minimize floating dock to mini orb" }
                                    .combinedClickable(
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
                                    tint = Color.White.copy(alpha = 0.70f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        // 5 Optical Glass Controls: MIC, PAUSE, LIVE/STOP ORB, TEXT, AUDIO
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OpticalGlassLensButton(
                                icon = if (liveState.micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                contentDescription = if (liveState.micMuted) "Unmute Microphone" else "Mute Microphone",
                                onClick = onToggleMicMute,
                                size = 44.dp,
                                iconSize = 19.dp,
                                active = liveState.isConnected && !liveState.micMuted && !liveState.isPaused,
                                accentColor = if (liveState.micMuted) GeminiAmber else GeminiCyan,
                                tintColor = if (liveState.micMuted) GeminiAmber else Color.White,
                                testTag = "floating_live_mic_button"
                            )

                            OpticalGlassLensButton(
                                icon = if (liveState.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = if (liveState.isPaused) "Resume Gemini Live" else "Pause Gemini Live",
                                onClick = onTogglePause,
                                size = 44.dp,
                                iconSize = 19.dp,
                                active = liveState.isPaused,
                                enabled = liveState.isConnected,
                                accentColor = GeminiAmber,
                                tintColor = if (liveState.isPaused) GeminiAmber else Color.White,
                                testTag = "floating_live_pause_button"
                            )

                            // Center LIVE/STOP reactive optical-glass orb (tap to stop/reconnect, long-press to collapse)
                            val centerInteraction = remember { MutableInteractionSource() }
                            val isActive = liveState.isConnected || liveState.status == LiveSessionStatus.CONNECTING
                            Box(
                                modifier = Modifier
                                    .tactilePressScale(0.90f, centerInteraction)
                                    .size(52.dp)
                                    .drawWithCache {
                                        val r = size.minDimension / 2f
                                        val c = Offset(size.width / 2f, size.height / 2f)
                                        val rimColor = if (isActive) GeminiCrimson else GeminiCyan
                                        val rim = Brush.linearGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = 0.80f),
                                                rimColor.copy(alpha = 0.72f),
                                                statusAccent.copy(alpha = 0.48f),
                                                Color.White.copy(alpha = 0.36f)
                                            ),
                                            start = Offset(0f, 0f),
                                            end = Offset(size.width, size.height)
                                        )
                                        val strokePx = 1.4.dp.toPx()
                                        onDrawBehind {
                                            drawCircle(
                                                color = Color(0xFF0A101E).copy(alpha = 0.72f),
                                                radius = r,
                                                center = c
                                            )
                                            drawCircle(
                                                brush = rim,
                                                radius = r - strokePx / 2f,
                                                center = c,
                                                style = Stroke(width = strokePx)
                                            )
                                        }
                                    }
                                    .clip(CircleShape)
                                    .semantics {
                                        contentDescription = if (isActive) {
                                            "Stop Gemini Live session. Long press to collapse floating dock."
                                        } else {
                                            "Reconnect Gemini Live session"
                                        }
                                    }
                                    .combinedClickable(
                                        role = Role.Button,
                                        interactionSource = centerInteraction,
                                        indication = ripple(bounded = true, color = if (isActive) GeminiCrimson else GeminiCyan),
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
                                GeminiLiveFluidOrb(
                                    status = liveState.status,
                                    inputLevel = liveState.inputAudioLevel,
                                    outputLevel = liveState.outputAudioLevel,
                                    activeToolName = null,
                                    size = 44.dp
                                )
                                if (isActive) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xB8090D16)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = null,
                                            tint = GeminiCrimson,
                                            modifier = Modifier.size(11.dp)
                                        )
                                    }
                                }
                            }

                            OpticalGlassLensButton(
                                icon = Icons.Default.Keyboard,
                                contentDescription = "Toggle Quick Silent Text Input",
                                onClick = { onSetTextInputExpanded(!textInputExpanded) },
                                size = 44.dp,
                                iconSize = 18.dp,
                                active = textInputExpanded,
                                accentColor = GeminiViolet,
                                testTag = "floating_live_text_button"
                            )

                            OpticalGlassLensButton(
                                icon = if (liveState.speakerMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (liveState.speakerMuted) "Unmute Speaker" else "Mute Speaker",
                                onClick = onToggleSpeakerMute,
                                size = 44.dp,
                                iconSize = 18.dp,
                                active = liveState.speakerMuted,
                                accentColor = GeminiAmber,
                                tintColor = if (liveState.speakerMuted) GeminiAmber else Color.White,
                                testTag = "floating_live_speaker_button"
                            )
                        }
                    }
                }
            }
        }
    }
}
