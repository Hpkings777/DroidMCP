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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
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
import com.droidmcp.agent.live.LiveSessionStatus
import com.droidmcp.agent.live.LiveTranscriptItem
import com.droidmcp.agent.live.ToolCallPhase
import com.droidmcp.agent.live.TranscriptRole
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
    onToggleMicMute: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleSpeakerMute: () -> Unit,
    onInterrupt: () -> Unit,
    onSendText: (String) -> Unit,
    onSaveApiKeyAndFetchModels: (String) -> Unit,
    onRefreshModels: (String?) -> Unit,
    onSelectModel: (String) -> Unit,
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

    // Auto-fetch Live models on entry when an API key exists but model list hasn't loaded yet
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
        LiveSessionStatus.SPEAKING -> GeminiCyan
        LiveSessionStatus.LISTENING -> GeminiBlue
        LiveSessionStatus.EXECUTING_TOOL -> GeminiEmerald
        LiveSessionStatus.CONNECTING -> GeminiViolet
        LiveSessionStatus.PAUSED -> GeminiAmber
        LiveSessionStatus.ERROR -> GeminiCrimson
        LiveSessionStatus.IDLE -> GeminiBlue
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LiveObsidianBase)
            .drawBehind {
                // Full-bleed cosmic aurora atmospheric backdrop reacting to Live status
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(LiveObsidianDeep, LiveObsidianBase, Color(0xFF03050A))
                    )
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            statusAccent.copy(alpha = if (isSessionActive) 0.24f else 0.14f),
                            GeminiViolet.copy(alpha = 0.08f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.26f),
                        radius = size.maxDimension * 0.62f
                    ),
                    radius = size.maxDimension * 0.62f,
                    center = Offset(size.width * 0.5f, size.height * 0.26f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            GeminiCyan.copy(alpha = if (isSessionActive) 0.16f else 0.07f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.96f),
                        radius = size.width * 0.85f
                    ),
                    radius = size.width * 0.85f,
                    center = Offset(size.width * 0.5f, size.height * 0.96f)
                )
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag("gemini_live_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 1. Top Optical Glass Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OpticalGlassLensButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to Control",
                    onClick = onClose,
                    size = 46.dp,
                    iconSize = 20.dp,
                    testTag = "live_close_button"
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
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
                            text = "GEMINI LIVE",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = DotoDisplayFamily,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp,
                                letterSpacing = 1.4.sp
                            ),
                            color = Color.White
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    LiveStatusSubtitle(
                        status = liveState.status,
                        startedAtMs = liveState.sessionStartedAtMs,
                        selectedModelId = liveState.selectedModelId,
                        enabledToolsCount = liveState.enabledToolsCount,
                        accentColor = statusAccent
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (liveState.transcript.isNotEmpty()) {
                        OpticalGlassLensButton(
                            icon = Icons.Default.DeleteSweep,
                            contentDescription = "Clear Transcript",
                            onClick = onClearTranscript,
                            size = 46.dp,
                            iconSize = 19.dp,
                            testTag = "live_clear_transcript_button"
                        )
                    }
                    Box {
                        OpticalGlassLensButton(
                            icon = Icons.Default.Tune,
                            contentDescription = "API Key and Live Model Setup",
                            onClick = { setupExpanded = !setupExpanded },
                            size = 46.dp,
                            iconSize = 19.dp,
                            active = setupExpanded || savedApiKey.isBlank(),
                            accentColor = if (savedApiKey.isBlank()) GeminiAmber else GeminiCyan,
                            testTag = "live_settings_button"
                        )
                        if (savedApiKey.isBlank()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(3.dp)
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(GeminiAmber)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 2. Collapsible Optical Glass API Key & Model Selector Panel
            AnimatedVisibility(
                visible = setupExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                LiveSetupGlassPanel(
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
                    fetchingModels = liveState.fetchingModels,
                    modelsError = liveState.modelsError,
                    enabledToolsCount = liveState.enabledToolsCount,
                    onSelectModel = { modelId ->
                        onSelectModel(modelId)
                        if (apiKeyDraft.isNotBlank()) {
                            setupExpanded = false
                        }
                    },
                    floatDockEnabled = floatDockEnabled,
                    overlayGranted = overlayGranted,
                    onToggleFloatDock = onToggleFloatDock,
                    onRequestOverlayPermission = onRequestOverlayPermission,
                    onCollapse = { setupExpanded = false }
                )
            }

            // 3. Inline Error Banner
            AnimatedVisibility(
                visible = !liveState.errorMessage.isNullOrBlank(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                OpticalGlassCard(
                    accentColor = GeminiCrimson,
                    cornerRadius = 14.dp,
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
                            tint = GeminiCrimson,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = liveState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 4. Center Stage: Reactive Fluid Orb + Live Transcript Stream
            val hasTranscript = liveState.transcript.isNotEmpty()
            val orbSize = when {
                setupExpanded -> 112.dp
                hasTranscript -> 136.dp
                else -> 212.dp
            }

            GeminiLiveFluidOrb(
                status = liveState.status,
                inputLevel = liveState.inputAudioLevel,
                outputLevel = liveState.outputAudioLevel,
                activeToolName = liveState.activeToolName,
                size = orbSize,
                modifier = Modifier.padding(vertical = if (hasTranscript) 4.dp else 14.dp)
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
                            savedApiKey.isBlank() -> "Add your free Gemini API key to test live phone control"
                            isSessionActive && liveState.micMuted -> "Connected • Unmute mic or type a command below"
                            isSessionActive -> "Speak naturally — Gemini can inspect & control your phone"
                            else -> "Direct on-device Gemini Live + ${liveState.enabledToolsCount} MCP tools"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    if (isSessionActive) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 4.dp)
                        ) {
                            OpticalGlassPillButton(
                                text = "Battery & Wi-Fi",
                                onClick = { onSendText("Check my phone's battery level, network, and current screen.") },
                                accentColor = GeminiCyan
                            )
                            OpticalGlassPillButton(
                                text = "Read screen",
                                onClick = { onSendText("Extract what is currently visible on my screen and summarize it briefly.") },
                                accentColor = GeminiViolet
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
                        TranscriptBubbleRow(item = item)
                    }
                }
            }

            // 5. Instant Barge-In / Interrupt Pill while Gemini is speaking
            AnimatedVisibility(
                visible = liveState.status == LiveSessionStatus.SPEAKING,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Box(modifier = Modifier.padding(bottom = 8.dp)) {
                    OpticalGlassPillButton(
                        text = "INTERRUPT SPEAKING",
                        leadingIcon = Icons.Default.StopCircle,
                        onClick = onInterrupt,
                        accentColor = GeminiAmber,
                        highlighted = true,
                        testTag = "live_interrupt_button"
                    )
                }
            }

            // 6. Silent Text Prompt Bar (always toggleable; works even without mic permission)
            AnimatedVisibility(
                visible = textBarVisible || (liveState.isConnected && !liveState.micPermissionGranted),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                OpticalGlassCard(
                    cornerRadius = 999.dp,
                    accentColor = GeminiCyan,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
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
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.White),
                            cursorBrush = SolidColor(GeminiCyan),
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
                                        text = if (liveState.isConnected) "Type a silent command…" else "Connect Live to send text…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color.White.copy(alpha = 0.44f)
                                    )
                                }
                                inner()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("live_text_input")
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        OpticalGlassLensButton(
                            icon = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send silent command",
                            onClick = {
                                if (textPrompt.isNotBlank()) {
                                    onSendText(textPrompt)
                                    textPrompt = ""
                                }
                            },
                            size = 42.dp,
                            iconSize = 18.dp,
                            active = textPrompt.isNotBlank() && liveState.isConnected,
                            enabled = textPrompt.isNotBlank() && liveState.isConnected,
                            accentColor = GeminiCyan,
                            testTag = "live_send_text_button"
                        )
                    }
                }
            }

            // 7. Bottom Optical Glass Control Dock (All Live Controls with Real Glass Refraction)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mic Mute / Unmute
                OpticalGlassLensButton(
                    icon = if (liveState.micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                    contentDescription = if (liveState.micMuted) "Unmute Microphone" else "Mute Microphone",
                    label = if (liveState.micMuted) "MUTED" else "MIC",
                    onClick = onToggleMicMute,
                    size = 54.dp,
                    iconSize = 22.dp,
                    active = liveState.isConnected && !liveState.micMuted && !liveState.isPaused,
                    accentColor = if (liveState.micMuted) GeminiAmber else GeminiCyan,
                    tintColor = if (liveState.micMuted) GeminiAmber else Color.White,
                    testTag = "live_mic_button"
                )

                // Pause / Resume Live Stream
                OpticalGlassLensButton(
                    icon = if (liveState.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = if (liveState.isPaused) "Resume Live Session" else "Pause Live Session",
                    label = if (liveState.isPaused) "RESUME" else "PAUSE",
                    onClick = onTogglePause,
                    size = 54.dp,
                    iconSize = 22.dp,
                    active = liveState.isPaused,
                    enabled = liveState.isConnected,
                    accentColor = GeminiAmber,
                    tintColor = if (liveState.isPaused) GeminiAmber else Color.White,
                    testTag = "live_pause_button"
                )

                // Hero Connect / End Live Optical Glass Orb
                OpticalGlassLensButton(
                    icon = when {
                        isSessionActive -> Icons.Default.Close
                        else -> Icons.Default.GraphicEq
                    },
                    contentDescription = if (isSessionActive) "End Gemini Live Session" else "Start Gemini Live Session",
                    label = when (liveState.status) {
                        LiveSessionStatus.CONNECTING -> "CANCEL"
                        else -> if (isSessionActive) "END" else "GO LIVE"
                    },
                    onClick = {
                        if (isSessionActive) onDisconnect() else onConnectVoice()
                    },
                    size = 68.dp,
                    iconSize = 28.dp,
                    active = true,
                    accentColor = if (isSessionActive) GeminiCrimson else GeminiCyan,
                    tintColor = if (isSessionActive) GeminiCrimson else Color.White,
                    testTag = "live_connect_button"
                )

                // Silent Keyboard Prompt Toggle
                OpticalGlassLensButton(
                    icon = Icons.Default.Keyboard,
                    contentDescription = "Toggle Silent Text Input",
                    label = "TEXT",
                    onClick = { textBarVisible = !textBarVisible },
                    size = 54.dp,
                    iconSize = 21.dp,
                    active = textBarVisible,
                    accentColor = GeminiViolet,
                    testTag = "live_keyboard_button"
                )

                // Speaker Mute / Unmute
                OpticalGlassLensButton(
                    icon = if (liveState.speakerMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (liveState.speakerMuted) "Unmute Speaker" else "Mute Speaker",
                    label = if (liveState.speakerMuted) "SILENT" else "AUDIO",
                    onClick = onToggleSpeakerMute,
                    size = 54.dp,
                    iconSize = 21.dp,
                    active = liveState.speakerMuted,
                    accentColor = GeminiAmber,
                    tintColor = if (liveState.speakerMuted) GeminiAmber else Color.White,
                    testTag = "live_speaker_button"
                )
            }
        }
    }
}

@Composable
private fun LiveStatusSubtitle(
    status: LiveSessionStatus,
    startedAtMs: Long,
    selectedModelId: String,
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
    val modelShort = selectedModelId.removePrefix("models/").ifBlank { "No model selected" }
    val line = buildString {
        append(status.label)
        if (clock.isNotEmpty()) append(" • ").append(clock)
        else append(" • ").append(modelShort)
        if (enabledToolsCount > 0 && clock.isNotEmpty()) append(" • $enabledToolsCount tools")
    }

    Text(
        text = line,
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            letterSpacing = 0.5.sp,
            fontFeatureSettings = "tnum"
        ),
        color = accentColor.copy(alpha = 0.90f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun LiveSetupGlassPanel(
    apiKeyDraft: String,
    onApiKeyChange: (String) -> Unit,
    showApiKey: Boolean,
    onToggleShowApiKey: () -> Unit,
    onPasteApiKey: () -> Unit,
    onSaveAndFetch: () -> Unit,
    onRefreshModels: () -> Unit,
    availableModels: List<GeminiLiveModelInfo>,
    selectedModelId: String,
    fetchingModels: Boolean,
    modelsError: String?,
    enabledToolsCount: Int,
    onSelectModel: (String) -> Unit,
    floatDockEnabled: Boolean,
    overlayGranted: Boolean,
    onToggleFloatDock: (Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onCollapse: () -> Unit
) {
    OpticalGlassCard(
        accentColor = GeminiCyan,
        cornerRadius = 20.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("live_setup_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = null,
                        tint = GeminiCyan,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = "GEMINI LIVE API KEY & MODEL",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.5.sp,
                            letterSpacing = 0.7.sp
                        ),
                        color = Color.White
                    )
                }
                Text(
                    text = "$enabledToolsCount MCP TOOLS",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 9.5.sp
                    ),
                    color = GeminiEmerald
                )
            }

            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = onApiKeyChange,
                singleLine = true,
                label = { Text("Gemini API Key (AI Studio)", color = Color.White.copy(alpha = 0.64f)) },
                placeholder = { Text("AIza…", color = Color.White.copy(alpha = 0.32f)) },
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    Row {
                        IconButton(onClick = onPasteApiKey) {
                            Icon(
                                imageVector = Icons.Default.ContentPaste,
                                contentDescription = "Paste API Key",
                                tint = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(onClick = onToggleShowApiKey) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (showApiKey) "Hide API Key" else "Show API Key",
                                tint = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = GeminiCyan,
                    unfocusedBorderColor = Color.White.copy(alpha = 0.24f),
                    cursorColor = GeminiCyan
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
                OpticalGlassPillButton(
                    text = if (fetchingModels) "LOADING…" else "SAVE & FETCH MODELS",
                    leadingIcon = Icons.Default.AutoAwesome,
                    onClick = onSaveAndFetch,
                    accentColor = GeminiCyan,
                    highlighted = true,
                    enabled = apiKeyDraft.isNotBlank() && !fetchingModels,
                    testTag = "live_fetch_models_button",
                    modifier = Modifier.weight(1f)
                )
                OpticalGlassLensButton(
                    icon = Icons.Default.Refresh,
                    contentDescription = "Refresh Live Models",
                    onClick = onRefreshModels,
                    size = 44.dp,
                    iconSize = 18.dp,
                    enabled = apiKeyDraft.isNotBlank() && !fetchingModels,
                    testTag = "live_refresh_models_button"
                )
            }

            if (fetchingModels) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = GeminiCyan,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Querying Live-capable models (bidiGenerateContent)…",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.72f)
                    )
                }
            }

            if (!modelsError.isNullOrBlank()) {
                Text(
                    text = modelsError,
                    style = MaterialTheme.typography.bodySmall,
                    color = GeminiCrimson
                )
            }

            if (availableModels.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "LIVE MODELS (${availableModels.size})",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp,
                            letterSpacing = 0.6.sp
                        ),
                        color = Color.White.copy(alpha = 0.56f)
                    )
                    availableModels.take(5).forEach { model ->
                        val selected = model.id == selectedModelId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) GeminiCyan.copy(alpha = 0.16f)
                                    else Color.White.copy(alpha = 0.05f)
                                )
                                .border(
                                    1.dp,
                                    if (selected) GeminiCyan.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { onSelectModel(model.id) }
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
                                        color = Color.White,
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
                                            color = GeminiEmerald
                                        )
                                    }
                                }
                                Text(
                                    text = model.id,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp
                                    ),
                                    color = Color.White.copy(alpha = 0.54f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Selected Model",
                                    tint = GeminiCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Float Controls Over Apps toggle row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Float Controls Over Apps",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
                    Text(
                        text = if (overlayGranted) {
                            "Show draggable glass Live dock outside DroidMCP (auto-hides on sensitive apps)"
                        } else {
                            "Requires Overlay permission — tap to grant"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = if (overlayGranted) Color.White.copy(alpha = 0.56f) else GeminiAmber,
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
                        checkedTrackColor = GeminiCyan.copy(alpha = 0.72f),
                        uncheckedThumbColor = Color.White.copy(alpha = 0.72f),
                        uncheckedTrackColor = Color.White.copy(alpha = 0.16f)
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
                    color = Color.White.copy(alpha = 0.48f),
                    modifier = Modifier.weight(1f)
                )
                if (apiKeyDraft.isNotBlank()) {
                    Text(
                        text = "DONE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = GeminiCyan,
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
private fun TranscriptBubbleRow(item: LiveTranscriptItem) {
    when (item.role) {
        TranscriptRole.USER -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OpticalGlassCard(
                    cornerRadius = 16.dp,
                    accentColor = GeminiBlue,
                    modifier = Modifier.widthIn(max = 310.dp)
                ) {
                    Text(
                        text = item.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.94f),
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                    )
                }
            }
        }

        TranscriptRole.ASSISTANT -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                OpticalGlassCard(
                    cornerRadius = 16.dp,
                    accentColor = GeminiCyan,
                    modifier = Modifier.widthIn(max = 320.dp)
                ) {
                    Text(
                        text = item.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                    )
                }
            }
        }

        TranscriptRole.TOOL -> {
            val phaseColor = when (item.toolPhase) {
                ToolCallPhase.RUNNING -> GeminiCyan
                ToolCallPhase.SUCCEEDED -> GeminiEmerald
                ToolCallPhase.FAILED -> GeminiCrimson
                ToolCallPhase.CANCELLED -> GeminiAmber
                null -> GeminiCyan
            }
            OpticalGlassCard(
                cornerRadius = 14.dp,
                accentColor = phaseColor,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (item.toolPhase == ToolCallPhase.RUNNING) {
                        CircularProgressIndicator(
                            color = phaseColor,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp)
                        )
                    } else {
                        Icon(
                            imageVector = when (item.toolPhase) {
                                ToolCallPhase.SUCCEEDED -> Icons.Default.CheckCircle
                                ToolCallPhase.FAILED -> Icons.Default.ErrorOutline
                                ToolCallPhase.CANCELLED -> Icons.Default.Cancel
                                else -> Icons.Default.Build
                            },
                            contentDescription = null,
                            tint = phaseColor,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = item.toolName ?: "tool",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp
                                ),
                                color = phaseColor
                            )
                            item.toolDurationMs?.let { ms ->
                                Text(
                                    text = "${ms}ms",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp
                                    ),
                                    color = Color.White.copy(alpha = 0.54f)
                                )
                            }
                        }
                        if (item.text.isNotBlank()) {
                            Text(
                                text = item.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        TranscriptRole.SYSTEM -> {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp
                    ),
                    color = Color.White.copy(alpha = 0.56f),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                )
            }
        }
    }
}
