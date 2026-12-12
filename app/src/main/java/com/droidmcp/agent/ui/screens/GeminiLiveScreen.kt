package com.droidmcp.agent.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.live.GeminiLiveModelInfo
import com.droidmcp.agent.live.GeminiLiveUiState
import com.droidmcp.agent.live.GeminiVoiceCatalog
import com.droidmcp.agent.live.LiveSessionStatus
import com.droidmcp.agent.live.LiveTranscriptItem
import com.droidmcp.agent.live.ToolCallPhase
import com.droidmcp.agent.live.TranscriptRole
import com.droidmcp.agent.live.VoiceOption
import com.example.ui.theme.DotoDisplayFamily
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.delay

@Composable
fun GeminiLiveScreen(
    liveState: GeminiLiveUiState,
    savedApiKey: String,
    onClose: () -> Unit,
    onConnectVoice: () -> Unit,
    onDisconnect: () -> Unit,
    onReconnect: () -> Unit = onConnectVoice,
    onToggleMicMute: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleSpeakerMute: () -> Unit,
    onInterrupt: () -> Unit,
    onSendText: (String) -> Unit,
    onSaveApiKeyAndFetchModels: (String) -> Unit,
    onRefreshModels: (String?) -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectVoice: (String) -> Unit = {},
    onClearTranscript: () -> Unit,
    floatDockEnabled: Boolean = true,
    overlayGranted: Boolean = true,
    onToggleFloatDock: (Boolean) -> Unit = {},
    onRequestOverlayPermission: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var apiKeyDraft by remember(savedApiKey) { mutableStateOf(savedApiKey) }
    var showApiKey by remember { mutableStateOf(false) }
    var setupExpanded by rememberSaveable { mutableStateOf(savedApiKey.isBlank()) }
    var textBarVisible by rememberSaveable { mutableStateOf(false) }
    var textPrompt by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(savedApiKey) {
        if (savedApiKey.isNotBlank() && liveState.availableModels.isEmpty() && !liveState.fetchingModels) {
            onRefreshModels(savedApiKey)
        }
        if (savedApiKey.isBlank()) {
            setupExpanded = true
        }
    }

    val transcriptListState = rememberLazyListState()
    LaunchedEffect(liveState.transcript.size, liveState.transcript.lastOrNull()?.text) {
        if (liveState.transcript.isNotEmpty()) {
            transcriptListState.animateScrollToItem(liveState.transcript.lastIndex)
        }
    }

    val isSessionActive = liveState.isConnected || liveState.status == LiveSessionStatus.CONNECTING
    val statusAccent = when (liveState.status) {
        LiveSessionStatus.SPEAKING -> VoiceAccentTeal
        LiveSessionStatus.LISTENING -> VoiceAccentBlue
        LiveSessionStatus.EXECUTING_TOOL -> VoiceAccentMint
        LiveSessionStatus.CONNECTING -> VoiceSilverText
        LiveSessionStatus.PAUSED -> VoiceAccentAmber
        LiveSessionStatus.ERROR -> VoiceAccentRed
        LiveSessionStatus.IDLE -> VoiceSilverText
    }

    val backdrop = rememberLiquidGlassBackdrop()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(VoiceObsidianBase)
            .testTag("gemini_live_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        // Architectural ambient backdrop layer captured live by AGSL Liquid Glass surfaces
        Box(
            modifier = Modifier
                .fillMaxSize()
                .liquidGlassBackdropSource(backdrop)
                .drawBehind {
                    if (size.width <= 1f || size.height <= 1f) return@drawBehind
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(VoiceObsidianTop, VoiceObsidianBase, VoiceObsidianBottom)
                        )
                    )
                    // Subtle architectural graphite light field so AGSL glass lenses refract real depth
                    val topRadius = (size.maxDimension * 0.58f).coerceAtLeast(1f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                statusAccent.copy(alpha = if (isSessionActive) 0.14f else 0.08f),
                                Color(0xFF1A2233).copy(alpha = 0.12f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.50f, size.height * 0.24f),
                            radius = topRadius
                        ),
                        radius = topRadius,
                        center = Offset(size.width * 0.50f, size.height * 0.24f)
                    )
                    val bottomRadius = (size.width * 0.85f).coerceAtLeast(1f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF1B2436).copy(alpha = 0.28f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.50f, size.height * 0.94f),
                            radius = bottomRadius
                        ),
                        radius = bottomRadius,
                        center = Offset(size.width * 0.50f, size.height * 0.94f)
                    )
                }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .widthIn(max = 680.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 1. Top Liquid Glass Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                LiquidGlassIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to Control",
                    onClick = onClose,
                    size = 44.dp,
                    iconSize = 19.dp,
                    backdrop = backdrop,
                    testTag = "live_close_button"
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusAccent)
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = "VOICE CONTROL",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = DotoDisplayFamily,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp,
                                letterSpacing = 1.4.sp
                            ),
                            color = VoiceSilverText
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    VoiceStatusSubtitle(
                        status = liveState.status,
                        startedAtMs = liveState.sessionStartedAtMs,
                        selectedVoiceName = liveState.selectedVoiceName,
                        enabledToolsCount = liveState.enabledToolsCount,
                        accentColor = statusAccent
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (liveState.transcript.isNotEmpty()) {
                        LiquidGlassIconButton(
                            icon = Icons.Default.DeleteSweep,
                            contentDescription = "Clear Transcript",
                            onClick = onClearTranscript,
                            size = 44.dp,
                            iconSize = 18.dp,
                            backdrop = backdrop,
                            testTag = "live_clear_transcript_button"
                        )
                    }
                    Box {
                        LiquidGlassIconButton(
                            icon = Icons.Default.Tune,
                            contentDescription = "Voice Control Settings",
                            onClick = { setupExpanded = !setupExpanded },
                            size = 44.dp,
                            iconSize = 18.dp,
                            active = setupExpanded || savedApiKey.isBlank(),
                            accentColor = if (savedApiKey.isBlank()) VoiceAccentAmber else VoiceAccentBlue,
                            backdrop = backdrop,
                            testTag = "live_settings_button"
                        )
                        if (savedApiKey.isBlank()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(3.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(VoiceAccentAmber)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 2. Collapsible Liquid Glass Settings Panel (Voice Picker + API Key + Model + Floating HUD)
            AnimatedVisibility(
                visible = setupExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                VoiceSetupGlassPanel(
                    apiKeyDraft = apiKeyDraft,
                    onApiKeyChange = { apiKeyDraft = it },
                    showApiKey = showApiKey,
                    onToggleShowApiKey = { showApiKey = !showApiKey },
                    onPasteApiKey = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                        if (!clip.isNullOrBlank()) {
                            apiKeyDraft = clip
                        }
                    },
                    onSaveAndFetch = { onSaveApiKeyAndFetchModels(apiKeyDraft) },
                    onRefreshModels = { onRefreshModels(apiKeyDraft.ifBlank { null }) },
                    availableModels = liveState.availableModels,
                    selectedModelId = liveState.selectedModelId,
                    selectedVoiceName = liveState.selectedVoiceName,
                    voiceChangedPendingReconnect = liveState.voiceChangedPendingReconnect,
                    onSelectVoice = onSelectVoice,
                    onReconnect = onReconnect,
                    fetchingModels = liveState.fetchingModels,
                    modelsError = liveState.modelsError,
                    enabledToolsCount = liveState.enabledToolsCount,
                    onSelectModel = { modelId ->
                        onSelectModel(modelId)
                    },
                    floatDockEnabled = floatDockEnabled,
                    overlayGranted = overlayGranted,
                    onToggleFloatDock = onToggleFloatDock,
                    onRequestOverlayPermission = onRequestOverlayPermission,
                    onCollapse = { setupExpanded = false },
                    backdrop = backdrop
                )
            }

            // 3. Inline Voice Changed Reconnect Banner (visible even if panel collapsed)
            AnimatedVisibility(
                visible = !setupExpanded && liveState.voiceChangedPendingReconnect && isSessionActive,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Box(modifier = Modifier.padding(top = 6.dp)) {
                    LiquidGlassPillButton(
                        text = "VOICE: ${liveState.selectedVoiceName.uppercase()} • RECONNECT TO APPLY",
                        leadingIcon = Icons.Default.Refresh,
                        onClick = onReconnect,
                        accentColor = VoiceAccentBlue,
                        highlighted = true,
                        backdrop = backdrop,
                        testTag = "voice_reconnect_banner_button"
                    )
                }
            }

            // 4. Inline Error Banner
            AnimatedVisibility(
                visible = !liveState.errorMessage.isNullOrBlank(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                LiquidGlassCard(
                    accentColor = VoiceAccentRed,
                    cornerRadius = 14.dp,
                    backdrop = backdrop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .testTag("live_error_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = VoiceAccentRed,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = liveState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = VoiceSilverText,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 5. Center Stage: Minimal Audio-Reactive Visualizer + Live Transcript Stream
            val hasTranscript = liveState.transcript.isNotEmpty()
            val visualizerSize = when {
                setupExpanded -> 92.dp
                hasTranscript -> 124.dp
                else -> 186.dp
            }

            VoiceControlVisualizer(
                status = liveState.status,
                inputLevel = liveState.inputAudioLevel,
                outputLevel = liveState.outputAudioLevel,
                activeToolName = liveState.activeToolName,
                size = visualizerSize,
                backdrop = backdrop,
                modifier = Modifier.padding(vertical = if (hasTranscript) 4.dp else 12.dp)
            )

            if (!hasTranscript) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = when {
                            savedApiKey.isBlank() -> "Add your Gemini API key in Settings to enable Voice Control"
                            isSessionActive && liveState.micMuted -> "Connected • Unmute mic or send a silent command"
                            isSessionActive -> "Speak naturally — Voice Control can inspect & operate your phone"
                            else -> "Direct hands-free Voice Control • ${liveState.enabledToolsCount} Android tools"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = VoiceMutedText,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    if (isSessionActive) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 4.dp)
                        ) {
                            LiquidGlassPillButton(
                                text = "Battery & Wi-Fi",
                                onClick = { onSendText("Check my phone's battery level, network, and current screen.") },
                                accentColor = VoiceAccentBlue,
                                backdrop = backdrop
                            )
                            LiquidGlassPillButton(
                                text = "Read screen",
                                onClick = { onSendText("Extract what is currently visible on my screen and summarize it briefly.") },
                                accentColor = VoiceAccentTeal,
                                backdrop = backdrop
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = transcriptListState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("live_transcript_list"),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = liveState.transcript, key = { it.id }) { item ->
                        TranscriptBubbleRow(item = item, backdrop = backdrop)
                    }
                }
            }

            // 6. Instant Barge-In / Interrupt Pill while speaking
            AnimatedVisibility(
                visible = liveState.status == LiveSessionStatus.SPEAKING,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Box(modifier = Modifier.padding(bottom = 8.dp)) {
                    LiquidGlassPillButton(
                        text = "INTERRUPT",
                        leadingIcon = Icons.Default.StopCircle,
                        onClick = onInterrupt,
                        accentColor = VoiceAccentAmber,
                        highlighted = true,
                        backdrop = backdrop,
                        testTag = "live_interrupt_button"
                    )
                }
            }

            // 7. Silent Text Prompt Bar
            AnimatedVisibility(
                visible = textBarVisible || (liveState.isConnected && !liveState.micPermissionGranted),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                LiquidGlassCard(
                    cornerRadius = 999.dp,
                    accentColor = VoiceAccentBlue,
                    backdrop = backdrop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicTextField(
                            value = textPrompt,
                            onValueChange = { textPrompt = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = VoiceSilverText),
                            cursorBrush = SolidColor(VoiceAccentBlue),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (textPrompt.isNotBlank()) {
                                        onSendText(textPrompt)
                                        textPrompt = ""
                                    }
                                }
                            ),
                            decorationBox = { inner ->
                                if (textPrompt.isEmpty()) {
                                    Text(
                                        text = if (liveState.isConnected) "Type a silent command…" else "Start Voice Control to send text…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = VoiceMutedText
                                    )
                                }
                                inner()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("live_text_input")
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        LiquidGlassIconButton(
                            icon = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send silent command",
                            onClick = {
                                if (textPrompt.isNotBlank()) {
                                    onSendText(textPrompt)
                                    textPrompt = ""
                                }
                            },
                            size = 40.dp,
                            iconSize = 17.dp,
                            active = textPrompt.isNotBlank() && liveState.isConnected,
                            enabled = textPrompt.isNotBlank() && liveState.isConnected,
                            accentColor = VoiceAccentBlue,
                            backdrop = backdrop,
                            testTag = "live_send_text_button"
                        )
                    }
                }
            }

            // 8. Bottom Liquid Glass Control Dock
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LiquidGlassIconButton(
                    icon = if (liveState.micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                    contentDescription = if (liveState.micMuted) "Unmute Microphone" else "Mute Microphone",
                    label = if (liveState.micMuted) "MUTED" else "MIC",
                    onClick = onToggleMicMute,
                    size = 52.dp,
                    iconSize = 20.dp,
                    active = liveState.isConnected && !liveState.micMuted && !liveState.isPaused,
                    accentColor = if (liveState.micMuted) VoiceAccentAmber else VoiceAccentBlue,
                    tintColor = if (liveState.micMuted) VoiceAccentAmber else VoiceSilverText,
                    backdrop = backdrop,
                    testTag = "live_mic_button"
                )

                LiquidGlassIconButton(
                    icon = if (liveState.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = if (liveState.isPaused) "Resume Voice Control" else "Pause Voice Control",
                    label = if (liveState.isPaused) "RESUME" else "PAUSE",
                    onClick = onTogglePause,
                    size = 52.dp,
                    iconSize = 20.dp,
                    active = liveState.isPaused,
                    enabled = liveState.isConnected,
                    accentColor = VoiceAccentAmber,
                    tintColor = if (liveState.isPaused) VoiceAccentAmber else VoiceSilverText,
                    backdrop = backdrop,
                    testTag = "live_pause_button"
                )

                LiquidGlassIconButton(
                    icon = if (isSessionActive) Icons.Default.Close else Icons.Default.GraphicEq,
                    contentDescription = if (isSessionActive) "End Voice Control Session" else "Start Voice Control Session",
                    label = when (liveState.status) {
                        LiveSessionStatus.CONNECTING -> "CANCEL"
                        else -> if (isSessionActive) "END" else "START"
                    },
                    onClick = {
                        if (isSessionActive) onDisconnect() else onConnectVoice()
                    },
                    size = 64.dp,
                    iconSize = 26.dp,
                    active = true,
                    accentColor = if (isSessionActive) VoiceAccentRed else VoiceAccentBlue,
                    tintColor = if (isSessionActive) VoiceAccentRed else VoiceSilverText,
                    backdrop = backdrop,
                    testTag = "live_connect_button"
                )

                LiquidGlassIconButton(
                    icon = Icons.Default.Keyboard,
                    contentDescription = "Toggle Silent Text Input",
                    label = "TEXT",
                    onClick = { textBarVisible = !textBarVisible },
                    size = 52.dp,
                    iconSize = 20.dp,
                    active = textBarVisible,
                    accentColor = VoiceAccentBlue,
                    backdrop = backdrop,
                    testTag = "live_keyboard_button"
                )

                LiquidGlassIconButton(
                    icon = if (liveState.speakerMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (liveState.speakerMuted) "Unmute Speaker" else "Mute Speaker",
                    label = if (liveState.speakerMuted) "SILENT" else "AUDIO",
                    onClick = onToggleSpeakerMute,
                    size = 52.dp,
                    iconSize = 20.dp,
                    active = liveState.speakerMuted,
                    accentColor = VoiceAccentAmber,
                    tintColor = if (liveState.speakerMuted) VoiceAccentAmber else VoiceSilverText,
                    backdrop = backdrop,
                    testTag = "live_speaker_button"
                )
            }
        }
    }
}

@Composable
private fun VoiceStatusSubtitle(
    status: LiveSessionStatus,
    startedAtMs: Long,
    selectedVoiceName: String,
    enabledToolsCount: Int,
    accentColor: Color
) {
    var elapsedSec by remember(startedAtMs) { mutableLongStateOf(0L) }
    LaunchedEffect(startedAtMs) {
        if (startedAtMs <= 0L) {
            elapsedSec = 0L
            return@LaunchedEffect
        }
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    val clock = remember(elapsedSec) {
        if (elapsedSec <= 0L) "" else String.format("%02d:%02d", elapsedSec / 60, elapsedSec % 60)
    }
    val line = buildString {
        append(status.label)
        append(" • ").append(selectedVoiceName)
        if (clock.isNotEmpty()) append(" • ").append(clock)
        else if (enabledToolsCount > 0) append(" • $enabledToolsCount tools")
    }

    Text(
        text = line,
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            letterSpacing = 0.5.sp,
            fontFeatureSettings = "tnum"
        ),
        color = accentColor.copy(alpha = 0.88f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceSetupGlassPanel(
    apiKeyDraft: String,
    onApiKeyChange: (String) -> Unit,
    showApiKey: Boolean,
    onToggleShowApiKey: () -> Unit,
    onPasteApiKey: () -> Unit,
    onSaveAndFetch: () -> Unit,
    onRefreshModels: () -> Unit,
    availableModels: List<GeminiLiveModelInfo>,
    selectedModelId: String,
    selectedVoiceName: String,
    voiceChangedPendingReconnect: Boolean,
    onSelectVoice: (String) -> Unit,
    onReconnect: () -> Unit,
    fetchingModels: Boolean,
    modelsError: String?,
    enabledToolsCount: Int,
    onSelectModel: (String) -> Unit,
    floatDockEnabled: Boolean,
    overlayGranted: Boolean,
    onToggleFloatDock: (Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onCollapse: () -> Unit,
    backdrop: LiquidGlassBackdropState
) {
    var showAllVoices by rememberSaveable { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    LiquidGlassCard(
        cornerRadius = 22.dp,
        backdrop = backdrop,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 460.dp)
            .testTag("live_setup_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Section A: Voice Picker (Core 8 + Expandable All 30 HD Voices)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.RecordVoiceOver,
                            contentDescription = null,
                            tint = VoiceAccentBlue,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = "VOICE",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.5.sp,
                                letterSpacing = 0.8.sp
                            ),
                            color = VoiceSilverText
                        )
                    }
                    Text(
                        text = selectedVoiceName.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = VoiceAccentTeal
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    GeminiVoiceCatalog.coreVoices.forEach { voice ->
                        VoiceChoiceChip(
                            option = voice,
                            selected = selectedVoiceName.equals(voice.name, ignoreCase = true),
                            onClick = { onSelectVoice(voice.name) }
                        )
                    }
                }

                // Expandable "All 30 HD Voices" toggle
                val expandInteraction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.04f))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = expandInteraction,
                            indication = ripple(bounded = true, color = Color.White.copy(alpha = 0.3f)),
                            onClick = { showAllVoices = !showAllVoices }
                        )
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                        .testTag("voice_expand_all_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (showAllVoices) "Hide Extended HD Voices" else "All 30 HD Voices (+22 more)",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp
                        ),
                        color = VoiceMutedText
                    )
                    Icon(
                        imageVector = if (showAllVoices) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (showAllVoices) "Collapse voice list" else "Expand all 30 HD voices",
                        tint = VoiceMutedText,
                        modifier = Modifier.size(16.dp)
                    )
                }

                AnimatedVisibility(visible = showAllVoices) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        GeminiVoiceCatalog.extendedVoices.forEach { voice ->
                            VoiceChoiceChip(
                                option = voice,
                                selected = selectedVoiceName.equals(voice.name, ignoreCase = true),
                                onClick = { onSelectVoice(voice.name) }
                            )
                        }
                    }
                }

                if (voiceChangedPendingReconnect) {
                    LiquidGlassPillButton(
                        text = "RECONNECT TO APPLY ${selectedVoiceName.uppercase()}",
                        leadingIcon = Icons.Default.Refresh,
                        onClick = onReconnect,
                        accentColor = VoiceAccentBlue,
                        highlighted = true,
                        backdrop = backdrop,
                        testTag = "voice_apply_reconnect_button",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Section B: API Key & Technical Model Selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = null,
                            tint = VoiceAccentBlue,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = "API KEY & MODEL",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.5.sp,
                                letterSpacing = 0.8.sp
                            ),
                            color = VoiceSilverText
                        )
                    }
                    Text(
                        text = "$enabledToolsCount MCP TOOLS",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp
                        ),
                        color = VoiceAccentMint
                    )
                }

                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = onApiKeyChange,
                    singleLine = true,
                    label = { Text("Gemini API Key (AI Studio)", color = VoiceMutedText) },
                    placeholder = { Text("AIza…", color = Color.White.copy(alpha = 0.30f)) },
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Row {
                            IconButton(onClick = onPasteApiKey) {
                                Icon(
                                    imageVector = Icons.Default.ContentPaste,
                                    contentDescription = "Paste API Key",
                                    tint = VoiceSilverText.copy(alpha = 0.78f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = onToggleShowApiKey) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showApiKey) "Hide API Key" else "Show API Key",
                                    tint = VoiceSilverText.copy(alpha = 0.78f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = VoiceSilverText,
                        unfocusedTextColor = VoiceSilverText,
                        focusedBorderColor = VoiceAccentBlue,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.20f),
                        cursorColor = VoiceAccentBlue
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_api_key_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LiquidGlassPillButton(
                        text = if (fetchingModels) "LOADING…" else "SAVE & FETCH MODELS",
                        leadingIcon = Icons.Default.AutoAwesome,
                        onClick = onSaveAndFetch,
                        accentColor = VoiceAccentBlue,
                        highlighted = true,
                        enabled = apiKeyDraft.isNotBlank() && !fetchingModels,
                        backdrop = backdrop,
                        testTag = "live_fetch_models_button",
                        modifier = Modifier.weight(1f)
                    )
                    LiquidGlassIconButton(
                        icon = Icons.Default.Refresh,
                        contentDescription = "Refresh Voice Control Models",
                        onClick = onRefreshModels,
                        size = 42.dp,
                        iconSize = 18.dp,
                        enabled = apiKeyDraft.isNotBlank() && !fetchingModels,
                        backdrop = backdrop,
                        testTag = "live_refresh_models_button"
                    )
                }

                if (fetchingModels) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            color = VoiceAccentBlue,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Querying voice-capable models (bidiGenerateContent)…",
                            style = MaterialTheme.typography.bodySmall,
                            color = VoiceMutedText
                        )
                    }
                }

                if (!modelsError.isNullOrBlank()) {
                    Text(
                        text = modelsError,
                        style = MaterialTheme.typography.bodySmall,
                        color = VoiceAccentRed
                    )
                }

                if (availableModels.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "AVAILABLE MODELS (${availableModels.size})",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp,
                                letterSpacing = 0.6.sp
                            ),
                            color = VoiceMutedText
                        )
                        availableModels.take(5).forEach { model ->
                            val selected = model.id == selectedModelId
                            val rowInteraction = remember { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (selected) VoiceAccentBlue.copy(alpha = 0.14f)
                                        else Color.White.copy(alpha = 0.04f)
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) VoiceAccentBlue.copy(alpha = 0.54f) else Color.White.copy(alpha = 0.12f),
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable(
                                        interactionSource = rowInteraction,
                                        indication = ripple(bounded = true, color = Color.White.copy(alpha = 0.3f)),
                                        onClick = { onSelectModel(model.id) }
                                    )
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                                    .testTag("live_model_${model.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = model.displayName,
                                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = VoiceSilverText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (model.isRecommended) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "RECOMMENDED",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFamily = JetBrainsMonoFamily,
                                                    fontSize = 8.5.sp,
                                                    fontWeight = FontWeight.Bold
                                                ),
                                                color = VoiceAccentMint
                                            )
                                        }
                                    }
                                    Text(
                                        text = model.id,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.sp
                                        ),
                                        color = VoiceMutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Selected Model",
                                        tint = VoiceAccentBlue,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Section C: Floating HUD Toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.04f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Float Controls Over Apps",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = VoiceSilverText
                    )
                    Text(
                        text = if (overlayGranted) {
                            "Draggable frosted HUD outside DroidMCP (invisible to agent, auto-hides on sensitive apps)"
                        } else {
                            "Requires Overlay permission — tap to grant"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = if (overlayGranted) VoiceMutedText else VoiceAccentAmber,
                        modifier = if (!overlayGranted) Modifier.clickable(onClick = onRequestOverlayPermission) else Modifier
                    )
                }
                Switch(
                    checked = floatDockEnabled && overlayGranted,
                    onCheckedChange = { checked ->
                        if (checked && !overlayGranted) {
                            onRequestOverlayPermission()
                        } else {
                            onToggleFloatDock(checked)
                        }
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = VoiceAccentBlue.copy(alpha = 0.72f),
                        uncheckedThumbColor = Color.White.copy(alpha = 0.72f),
                        uncheckedTrackColor = Color.White.copy(alpha = 0.14f)
                    ),
                    modifier = Modifier.testTag("live_float_dock_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Encrypted on-device via Tink • Honors ACLs, Privacy Shield & HITL",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.weight(1f)
                )
                if (apiKeyDraft.isNotBlank()) {
                    Text(
                        text = "DONE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = VoiceAccentBlue,
                        modifier = Modifier
                            .clickable(onClick = onCollapse)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceChoiceChip(
    option: VoiceOption,
    selected: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = remember { RoundedCornerShape(12.dp) }
    Row(
        modifier = Modifier
            .clip(shape)
            .background(
                if (selected) VoiceAccentBlue.copy(alpha = 0.18f)
                else Color.White.copy(alpha = 0.045f)
            )
            .border(
                width = 1.dp,
                color = if (selected) VoiceAccentBlue.copy(alpha = 0.62f) else Color.White.copy(alpha = 0.12f),
                shape = shape
            )
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = Color.White.copy(alpha = 0.35f)),
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .testTag("voice_chip_${option.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = option.name,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                fontSize = 11.5.sp
            ),
            color = if (selected) VoiceSilverText else VoiceSilverText.copy(alpha = 0.86f)
        )
        Text(
            text = option.toneTag,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 9.sp
            ),
            color = if (selected) VoiceAccentTeal else Color.White.copy(alpha = 0.48f)
        )
    }
}

@Composable
private fun TranscriptBubbleRow(
    item: LiveTranscriptItem,
    backdrop: LiquidGlassBackdropState
) {
    when (item.role) {
        TranscriptRole.USER -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                LiquidGlassCard(
                    cornerRadius = 16.dp,
                    accentColor = VoiceAccentBlue,
                    backdrop = backdrop,
                    modifier = Modifier.widthIn(max = 310.dp)
                ) {
                    Text(
                        text = item.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = VoiceSilverText,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }

        TranscriptRole.ASSISTANT -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                LiquidGlassCard(
                    cornerRadius = 16.dp,
                    accentColor = null,
                    backdrop = backdrop,
                    modifier = Modifier.widthIn(max = 320.dp)
                ) {
                    Text(
                        text = item.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = VoiceSilverText.copy(alpha = 0.94f),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }

        TranscriptRole.TOOL -> {
            val phaseColor = when (item.toolPhase) {
                ToolCallPhase.RUNNING -> VoiceAccentBlue
                ToolCallPhase.SUCCEEDED -> VoiceAccentMint
                ToolCallPhase.FAILED -> VoiceAccentRed
                ToolCallPhase.CANCELLED -> VoiceAccentAmber
                null -> VoiceMutedText
            }
            val phaseIcon = when (item.toolPhase) {
                ToolCallPhase.SUCCEEDED -> Icons.Default.CheckCircle
                ToolCallPhase.FAILED -> Icons.Default.ErrorOutline
                ToolCallPhase.CANCELLED -> Icons.Default.Cancel
                ToolCallPhase.RUNNING, null -> Icons.Default.Build
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.04f))
                    .border(1.dp, phaseColor.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (item.toolPhase == ToolCallPhase.RUNNING) {
                    CircularProgressIndicator(
                        color = phaseColor,
                        strokeWidth = 1.8.dp,
                        modifier = Modifier.size(14.dp)
                    )
                } else {
                    Icon(
                        imageVector = phaseIcon,
                        contentDescription = null,
                        tint = phaseColor,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.toolName ?: "tool",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.sp
                            ),
                            color = phaseColor
                        )
                        if (item.toolDurationMs != null) {
                            Text(
                                text = "${item.toolDurationMs}ms",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.5.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = VoiceMutedText
                            )
                        }
                    }
                    if (item.text.isNotBlank()) {
                        Text(
                            text = item.text,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = VoiceSilverText.copy(alpha = 0.72f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        TranscriptRole.SYSTEM -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp
                    ),
                    color = VoiceMutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
