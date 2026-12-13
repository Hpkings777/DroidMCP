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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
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
import androidx.compose.material.icons.filled.BluetoothAudio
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
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveRedEye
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.domain.VoiceBehaviorPreset
import com.droidmcp.agent.live.AudioLevelSnapshot
import com.droidmcp.agent.live.AudioOutputRoute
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
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GeminiLiveScreen(
    liveState: GeminiLiveUiState,
    savedApiKey: String,
    audioLevelsFlow: StateFlow<AudioLevelSnapshot>? = null,
    bottomBarInsetDp: Int = 84,
    showBackButton: Boolean = false,
    onClose: () -> Unit,
    onConnectVoice: () -> Unit,
    onDisconnect: () -> Unit,
    onReconnect: () -> Unit = onConnectVoice,
    onToggleMicMute: () -> Unit,
    onPttPressChange: (Boolean) -> Unit = {},
    onTogglePushToTalk: (Boolean) -> Unit = {},
    onTogglePocketMode: (Boolean) -> Unit = {},
    onTogglePause: () -> Unit,
    onToggleSpeakerMute: () -> Unit,
    onCycleAudioRoute: () -> Unit = {},
    onCaptureScreen: () -> Unit = {},
    onToggleLiveWatch: () -> Unit = {},
    onMinimizeToFloatingHud: () -> Unit = {},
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
    behaviorPreset: VoiceBehaviorPreset = VoiceBehaviorPreset.FAST_BRIEF,
    customInstructions: String = "",
    personalMemory: List<String> = emptyList(),
    localFastPathEnabled: Boolean = true,
    otpAutoCopyEnabled: Boolean = true,
    onSelectBehaviorPreset: (VoiceBehaviorPreset) -> Unit = {},
    onSaveCustomInstructions: (String) -> Unit = {},
    onAddPersonalMemory: (String) -> Unit = {},
    onRemovePersonalMemory: (String) -> Unit = {},
    onToggleLocalFastPath: (Boolean) -> Unit = {},
    onToggleOtpAutoCopy: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var apiKeyDraft by remember(savedApiKey) { mutableStateOf(savedApiKey) }
    var showApiKey by remember { mutableStateOf(false) }
    var setupExpanded by rememberSaveable { mutableStateOf(savedApiKey.isBlank()) }
    var textBarVisible by rememberSaveable { mutableStateOf(false) }
    var textPrompt by rememberSaveable { mutableStateOf("") }
    var pendingStarterPrompt by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(savedApiKey) {
        if (savedApiKey.isNotBlank() && liveState.availableModels.isEmpty() && !liveState.fetchingModels) {
            onRefreshModels(savedApiKey)
        }
        if (savedApiKey.isBlank()) {
            setupExpanded = true
        }
    }

    LaunchedEffect(liveState.isConnected, pendingStarterPrompt) {
        val queued = pendingStarterPrompt
        if (liveState.isConnected && !queued.isNullOrBlank()) {
            pendingStarterPrompt = null
            delay(280L)
            onSendText(queued)
        }
    }

    val transcriptListState = rememberLazyListState()
    LaunchedEffect(liveState.transcript.size, liveState.transcript.lastOrNull()?.text) {
        if (liveState.transcript.isNotEmpty()) {
            transcriptListState.animateScrollToItem(liveState.transcript.lastIndex)
        }
    }

    val voicePalette = rememberVoiceGlassPalette()
    val isSessionActive = liveState.isConnected || liveState.status == LiveSessionStatus.CONNECTING
    val statusAccent = when (liveState.status) {
        LiveSessionStatus.SPEAKING -> voicePalette.accentTeal
        LiveSessionStatus.LISTENING -> voicePalette.accentBlue
        LiveSessionStatus.EXECUTING_TOOL -> voicePalette.accentMint
        LiveSessionStatus.CONNECTING -> voicePalette.primaryText
        LiveSessionStatus.PAUSED -> voicePalette.accentAmber
        LiveSessionStatus.ERROR -> voicePalette.accentRed
        LiveSessionStatus.IDLE -> voicePalette.primaryText
    }

    val backdrop = rememberLiquidGlassBackdrop()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(voicePalette.backdropBase)
            .testTag("gemini_live_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        // Architectural ambient backdrop layer captured live by AGSL Liquid Glass surfaces
        Box(
            modifier = Modifier
                .fillMaxSize()
                .liquidGlassBackdropSource(backdrop)
                .drawWithCache {
                    if (size.width <= 1f || size.height <= 1f) {
                        return@drawWithCache onDrawBehind {}
                    }
                    val bgBrush = Brush.verticalGradient(
                        colors = listOf(
                            voicePalette.backdropTop,
                            voicePalette.backdropBase,
                            voicePalette.backdropBottom
                        )
                    )
                    val topCenter = Offset(size.width * 0.50f, size.height * 0.24f)
                    val topRadius = (size.maxDimension * 0.58f).coerceAtLeast(1f)
                    val topBrush = Brush.radialGradient(
                        colors = listOf(
                            statusAccent.copy(alpha = if (isSessionActive) (if (voicePalette.isDark) 0.14f else 0.10f) else (if (voicePalette.isDark) 0.08f else 0.05f)),
                            voicePalette.ambientGlowTop.copy(alpha = if (voicePalette.isDark) 0.12f else 0.36f),
                            Color.Transparent
                        ),
                        center = topCenter,
                        radius = topRadius
                    )
                    val bottomCenter = Offset(size.width * 0.50f, size.height * 0.94f)
                    val bottomRadius = (size.width * 0.85f).coerceAtLeast(1f)
                    val bottomBrush = Brush.radialGradient(
                        colors = listOf(
                            voicePalette.ambientGlowBottom.copy(alpha = if (voicePalette.isDark) 0.28f else 0.42f),
                            Color.Transparent
                        ),
                        center = bottomCenter,
                        radius = bottomRadius
                    )
                    onDrawBehind {
                        drawRect(brush = bgBrush)
                        drawCircle(brush = topBrush, radius = topRadius, center = topCenter)
                        drawCircle(brush = bottomBrush, radius = bottomRadius, center = bottomCenter)
                    }
                }
        )

        val density = LocalDensity.current
        val imeVisible = WindowInsets.ime.getBottom(density) > 0
        val effectiveBottomPadding = if (imeVisible) 8.dp else bottomBarInsetDp.coerceAtLeast(10).dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .widthIn(max = 680.dp)
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = effectiveBottomPadding),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 1. Compact Liquid Glass Header Bar with Progressive-Disclosure Voice & Model Pill
            val shortModelLabel = remember(liveState.selectedModelId) {
                val id = liveState.selectedModelId
                when {
                    id.contains("4.0") -> "4.0 Live"
                    id.contains("3.1") -> "3.1 Live"
                    id.contains("2.5") -> "2.5 Audio"
                    id.contains("2.0") -> "2.0 Live"
                    else -> id.substringAfter("gemini-").take(12).ifBlank { "Live" }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (showBackButton) {
                    LiquidGlassIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Control",
                        onClick = onClose,
                        size = 42.dp,
                        iconSize = 18.dp,
                        backdrop = backdrop,
                        testTag = "live_close_button"
                    )
                } else {
                    val badgeLabel = when (liveState.status) {
                        LiveSessionStatus.SPEAKING,
                        LiveSessionStatus.LISTENING,
                        LiveSessionStatus.EXECUTING_TOOL -> "LIVE"
                        LiveSessionStatus.CONNECTING -> "SYNC"
                        LiveSessionStatus.PAUSED -> "HOLD"
                        LiveSessionStatus.ERROR -> "ERR"
                        LiveSessionStatus.IDLE -> "READY"
                    }
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(statusAccent.copy(alpha = if (isSessionActive) 0.16f else 0.10f))
                            .border(
                                width = 1.dp,
                                color = statusAccent.copy(alpha = if (isSessionActive) 0.45f else 0.24f),
                                shape = RoundedCornerShape(999.dp)
                            )
                            .padding(horizontal = 10.dp)
                            .testTag("live_status_chip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(statusAccent)
                        )
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.5.sp,
                                letterSpacing = 0.5.sp
                            ),
                            color = statusAccent,
                            maxLines = 1
                        )
                    }
                }

                val headerPillInteraction = remember { MutableInteractionSource() }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (setupExpanded || savedApiKey.isBlank()) voicePalette.accentBlue.copy(alpha = 0.14f)
                                else voicePalette.subtleSurface
                            )
                            .border(
                                width = 1.dp,
                                color = when {
                                    savedApiKey.isBlank() -> voicePalette.accentAmber.copy(alpha = 0.65f)
                                    setupExpanded -> voicePalette.accentBlue.copy(alpha = 0.58f)
                                    else -> voicePalette.subtleBorder
                                },
                                shape = RoundedCornerShape(999.dp)
                            )
                            .clickable(
                                interactionSource = headerPillInteraction,
                                indication = ripple(bounded = true, color = voicePalette.rippleColor),
                                onClick = { setupExpanded = !setupExpanded }
                            )
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                            .testTag("live_header_model_pill"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (savedApiKey.isBlank()) voicePalette.accentAmber else statusAccent)
                        )
                        Text(
                            text = "${liveState.selectedVoiceName} • $shortModelLabel",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 11.5.sp
                            ),
                            color = voicePalette.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = if (setupExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = "Voice Control Settings",
                            tint = voicePalette.mutedText,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    VoiceStatusSubtitle(
                        status = liveState.status,
                        startedAtMs = liveState.sessionStartedAtMs,
                        selectedVoiceName = if (liveState.isReconnecting) "Reconnecting" else if (liveState.pushToTalkEnabled) "PTT" else "Hands-Free",
                        enabledToolsCount = liveState.enabledToolsCount,
                        accentColor = statusAccent
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val routeIcon = when (liveState.audioRoute) {
                        AudioOutputRoute.BLUETOOTH -> Icons.Default.BluetoothAudio
                        AudioOutputRoute.SPEAKER -> Icons.AutoMirrored.Filled.VolumeUp
                        AudioOutputRoute.AUTO -> if (liveState.bluetoothAvailable) Icons.Default.Headphones else Icons.AutoMirrored.Filled.VolumeUp
                    }
                    LiquidGlassIconButton(
                        icon = routeIcon,
                        contentDescription = "Audio output route: ${liveState.audioRoute.label}",
                        onClick = onCycleAudioRoute,
                        size = 42.dp,
                        iconSize = 18.dp,
                        active = liveState.audioRoute == AudioOutputRoute.BLUETOOTH || liveState.bluetoothAvailable,
                        accentColor = if (liveState.audioRoute == AudioOutputRoute.BLUETOOTH) voicePalette.accentTeal else voicePalette.accentBlue,
                        backdrop = backdrop,
                        testTag = "live_audio_route_button"
                    )
                    if (liveState.transcript.isNotEmpty()) {
                        LiquidGlassIconButton(
                            icon = Icons.Default.DeleteSweep,
                            contentDescription = "Clear Transcript",
                            onClick = onClearTranscript,
                            size = 42.dp,
                            iconSize = 18.dp,
                            backdrop = backdrop,
                            testTag = "live_clear_transcript_button"
                        )
                    } else {
                        LiquidGlassIconButton(
                            icon = Icons.Default.Tune,
                            contentDescription = "Voice Control Settings",
                            onClick = { setupExpanded = !setupExpanded },
                            size = 42.dp,
                            iconSize = 18.dp,
                            active = setupExpanded || savedApiKey.isBlank(),
                            accentColor = if (savedApiKey.isBlank()) voicePalette.accentAmber else voicePalette.accentBlue,
                            backdrop = backdrop,
                            testTag = "live_settings_button"
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 2. Collapsible Liquid Glass Settings Panel (Voice Picker + API Key + Model + Modes)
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
                    pushToTalkEnabled = liveState.pushToTalkEnabled,
                    onTogglePushToTalk = onTogglePushToTalk,
                    pocketModeEnabled = liveState.pocketModeEnabled,
                    onTogglePocketMode = onTogglePocketMode,
                    behaviorPreset = behaviorPreset,
                    customInstructions = customInstructions,
                    personalMemory = personalMemory,
                    localFastPathEnabled = localFastPathEnabled,
                    otpAutoCopyEnabled = otpAutoCopyEnabled,
                    onSelectBehaviorPreset = onSelectBehaviorPreset,
                    onSaveCustomInstructions = onSaveCustomInstructions,
                    onAddPersonalMemory = onAddPersonalMemory,
                    onRemovePersonalMemory = onRemovePersonalMemory,
                    onToggleLocalFastPath = onToggleLocalFastPath,
                    onToggleOtpAutoCopy = onToggleOtpAutoCopy,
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
                        accentColor = voicePalette.accentBlue,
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
                    accentColor = voicePalette.accentRed,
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
                            tint = voicePalette.accentRed,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = liveState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = voicePalette.primaryText,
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
                audioLevelsFlow = audioLevelsFlow,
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
                            isSessionActive && liveState.pushToTalkEnabled -> "Push-to-Talk active • Hold the mic button while speaking"
                            isSessionActive && liveState.micMuted -> "Connected • Unmute mic or tap a starter prompt"
                            isSessionActive -> "Speak naturally — Voice Control can see & operate your phone"
                            else -> "Tap START or pick an instant prompt below"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = voicePalette.mutedText,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    if (savedApiKey.isNotBlank()) {
                        val triggerStarter: (String) -> Unit = { prompt ->
                            if (liveState.isConnected) {
                                onSendText(prompt)
                            } else {
                                pendingStarterPrompt = prompt
                                onConnectVoice()
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp)
                        ) {
                            LiquidGlassPillButton(
                                text = "Check my latest notifications",
                                onClick = { triggerStarter("Check my latest notifications and give me a quick summary.") },
                                accentColor = voicePalette.accentBlue,
                                backdrop = backdrop,
                                testTag = "live_starter_notifications"
                            )
                            LiquidGlassPillButton(
                                text = "Open YouTube",
                                onClick = { triggerStarter("Open YouTube on my phone.") },
                                accentColor = voicePalette.accentTeal,
                                backdrop = backdrop,
                                testTag = "live_starter_youtube"
                            )
                            LiquidGlassPillButton(
                                text = "What's on my screen?",
                                onClick = {
                                    if (liveState.isConnected) {
                                        onCaptureScreen()
                                    } else {
                                        triggerStarter("What is currently visible on my screen? Summarize it briefly.")
                                    }
                                },
                                accentColor = voicePalette.accentMint,
                                backdrop = backdrop,
                                testTag = "live_starter_screen"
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

            // 6. Active Session Quick Pill Bar: See Screen / Live Watch + Float Over Apps + Interrupt
            AnimatedVisibility(
                visible = isSessionActive,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Vision pill: tap = See Screen snapshot, long-press = toggle Live Watch (~0.5 FPS)
                    val visionColor = if (liveState.liveWatchEnabled) voicePalette.accentMint else voicePalette.accentTeal
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (liveState.liveWatchEnabled) visionColor.copy(alpha = 0.18f)
                                else voicePalette.subtleSurface
                            )
                            .border(
                                width = 1.dp,
                                color = visionColor.copy(alpha = if (liveState.liveWatchEnabled) 0.72f else 0.40f),
                                shape = RoundedCornerShape(999.dp)
                            )
                            .pointerInput(liveState.isConnected, liveState.liveWatchEnabled) {
                                detectTapGestures(
                                    onTap = {
                                        if (liveState.isConnected) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onCaptureScreen()
                                        }
                                    },
                                    onLongPress = {
                                        if (liveState.isConnected) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onToggleLiveWatch()
                                        }
                                    }
                                )
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("live_vision_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.RemoveRedEye,
                            contentDescription = "See Screen or Hold for Live Watch",
                            tint = visionColor,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (liveState.liveWatchEnabled) "LIVE WATCH" else "SEE SCREEN",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp
                            ),
                            color = if (liveState.liveWatchEnabled) visionColor else voicePalette.primaryText
                        )
                    }

                    LiquidGlassPillButton(
                        text = "FLOAT OVER APPS",
                        leadingIcon = Icons.Default.PictureInPictureAlt,
                        onClick = onMinimizeToFloatingHud,
                        accentColor = voicePalette.accentBlue,
                        highlighted = true,
                        backdrop = backdrop,
                        testTag = "live_float_handoff_button"
                    )

                    if (liveState.status == LiveSessionStatus.SPEAKING) {
                        LiquidGlassPillButton(
                            text = "STOP",
                            leadingIcon = Icons.Default.StopCircle,
                            onClick = onInterrupt,
                            accentColor = voicePalette.accentAmber,
                            highlighted = true,
                            backdrop = backdrop,
                            testTag = "live_interrupt_button"
                        )
                    }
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
                    accentColor = voicePalette.accentBlue,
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
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = voicePalette.primaryText),
                            cursorBrush = SolidColor(voicePalette.accentBlue),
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
                                        color = voicePalette.mutedText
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
                            accentColor = voicePalette.accentBlue,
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
                if (liveState.pushToTalkEnabled) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(
                                    if (liveState.isPttHolding) voicePalette.accentBlue.copy(alpha = 0.24f)
                                    else voicePalette.subtleSurface
                                )
                                .border(
                                    width = if (liveState.isPttHolding) 1.5.dp else 1.dp,
                                    color = if (liveState.isPttHolding) voicePalette.accentBlue else voicePalette.subtleBorder,
                                    shape = CircleShape
                                )
                                .pointerInput(liveState.isConnected) {
                                    detectTapGestures(
                                        onPress = {
                                            if (liveState.isConnected) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onPttPressChange(true)
                                                try {
                                                    tryAwaitRelease()
                                                } finally {
                                                    onPttPressChange(false)
                                                }
                                            }
                                        }
                                    )
                                }
                                .testTag("live_mic_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (liveState.isPttHolding) Icons.Default.Mic else Icons.Default.MicOff,
                                contentDescription = "Hold to Talk",
                                tint = if (liveState.isPttHolding) voicePalette.accentBlue else voicePalette.primaryText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = if (liveState.isPttHolding) "TALKING" else "HOLD",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (liveState.isPttHolding) voicePalette.accentBlue else voicePalette.mutedText
                        )
                    }
                } else {
                    LiquidGlassIconButton(
                        icon = if (liveState.micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                        contentDescription = if (liveState.micMuted) "Unmute Microphone" else "Mute Microphone",
                        label = if (liveState.micMuted) "MUTED" else "MIC",
                        onClick = onToggleMicMute,
                        size = 52.dp,
                        iconSize = 20.dp,
                        active = liveState.isConnected && !liveState.micMuted && !liveState.isPaused,
                        accentColor = if (liveState.micMuted) voicePalette.accentAmber else voicePalette.accentBlue,
                        tintColor = if (liveState.micMuted) voicePalette.accentAmber else voicePalette.primaryText,
                        backdrop = backdrop,
                        testTag = "live_mic_button"
                    )
                }

                LiquidGlassIconButton(
                    icon = if (liveState.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = if (liveState.isPaused) "Resume Voice Control" else "Pause Voice Control",
                    label = if (liveState.isPaused) "RESUME" else "PAUSE",
                    onClick = onTogglePause,
                    size = 52.dp,
                    iconSize = 20.dp,
                    active = liveState.isPaused,
                    enabled = liveState.isConnected,
                    accentColor = voicePalette.accentAmber,
                    tintColor = if (liveState.isPaused) voicePalette.accentAmber else voicePalette.primaryText,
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
                    accentColor = if (isSessionActive) voicePalette.accentRed else voicePalette.accentBlue,
                    tintColor = if (isSessionActive) voicePalette.accentRed else voicePalette.primaryText,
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
                    accentColor = voicePalette.accentBlue,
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
                    accentColor = voicePalette.accentAmber,
                    tintColor = if (liveState.speakerMuted) voicePalette.accentAmber else voicePalette.primaryText,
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
    pushToTalkEnabled: Boolean,
    onTogglePushToTalk: (Boolean) -> Unit,
    pocketModeEnabled: Boolean,
    onTogglePocketMode: (Boolean) -> Unit,
    behaviorPreset: VoiceBehaviorPreset,
    customInstructions: String,
    personalMemory: List<String>,
    localFastPathEnabled: Boolean,
    otpAutoCopyEnabled: Boolean,
    onSelectBehaviorPreset: (VoiceBehaviorPreset) -> Unit,
    onSaveCustomInstructions: (String) -> Unit,
    onAddPersonalMemory: (String) -> Unit,
    onRemovePersonalMemory: (String) -> Unit,
    onToggleLocalFastPath: (Boolean) -> Unit,
    onToggleOtpAutoCopy: (Boolean) -> Unit,
    onCollapse: () -> Unit,
    backdrop: LiquidGlassBackdropState
) {
    val voicePalette = rememberVoiceGlassPalette()
    var showAllVoices by rememberSaveable { mutableStateOf(false) }
    var customDraft by remember(customInstructions) { mutableStateOf(customInstructions) }
    var memoryDraft by remember { mutableStateOf("") }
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
                            tint = voicePalette.accentBlue,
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
                            color = voicePalette.primaryText
                        )
                    }
                    Text(
                        text = selectedVoiceName.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = voicePalette.accentTeal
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
                        .background(voicePalette.subtleSurface)
                        .border(1.dp, voicePalette.subtleBorder, RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = expandInteraction,
                            indication = ripple(bounded = true, color = voicePalette.rippleColor),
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
                        color = voicePalette.mutedText
                    )
                    Icon(
                        imageVector = if (showAllVoices) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (showAllVoices) "Collapse voice list" else "Expand all 30 HD voices",
                        tint = voicePalette.mutedText,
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
                        accentColor = voicePalette.accentBlue,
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
                            tint = voicePalette.accentBlue,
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
                            color = voicePalette.primaryText
                        )
                    }
                    Text(
                        text = "$enabledToolsCount MCP TOOLS",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp
                        ),
                        color = voicePalette.accentMint
                    )
                }

                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = onApiKeyChange,
                    singleLine = true,
                    label = { Text("Gemini API Key (AI Studio)", color = voicePalette.mutedText) },
                    placeholder = { Text("AIza…", color = voicePalette.placeholderText) },
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Row {
                            IconButton(onClick = onPasteApiKey) {
                                Icon(
                                    imageVector = Icons.Default.ContentPaste,
                                    contentDescription = "Paste API Key",
                                    tint = voicePalette.primaryText.copy(alpha = 0.78f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = onToggleShowApiKey) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showApiKey) "Hide API Key" else "Show API Key",
                                    tint = voicePalette.primaryText.copy(alpha = 0.78f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = voicePalette.primaryText,
                        unfocusedTextColor = voicePalette.primaryText,
                        focusedBorderColor = voicePalette.accentBlue,
                        unfocusedBorderColor = voicePalette.subtleBorder,
                        cursorColor = voicePalette.accentBlue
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
                        accentColor = voicePalette.accentBlue,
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
                            color = voicePalette.accentBlue,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Querying voice-capable models (bidiGenerateContent)…",
                            style = MaterialTheme.typography.bodySmall,
                            color = voicePalette.mutedText
                        )
                    }
                }

                if (!modelsError.isNullOrBlank()) {
                    Text(
                        text = modelsError,
                        style = MaterialTheme.typography.bodySmall,
                        color = voicePalette.accentRed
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
                            color = voicePalette.mutedText
                        )
                        availableModels.take(5).forEach { model ->
                            val selected = model.id == selectedModelId
                            val rowInteraction = remember { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (selected) voicePalette.accentBlue.copy(alpha = 0.14f)
                                        else voicePalette.subtleSurface
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) voicePalette.accentBlue.copy(alpha = 0.54f) else voicePalette.subtleBorder,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .clickable(
                                        interactionSource = rowInteraction,
                                        indication = ripple(bounded = true, color = voicePalette.rippleColor),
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
                                            color = voicePalette.primaryText,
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
                                                color = voicePalette.accentMint
                                            )
                                        }
                                    }
                                    Text(
                                        text = model.id,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.sp
                                        ),
                                        color = voicePalette.mutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Selected Model",
                                        tint = voicePalette.accentBlue,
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
                    .background(voicePalette.subtleSurface)
                    .border(1.dp, voicePalette.subtleBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Float Controls Over Apps",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = voicePalette.primaryText
                    )
                    Text(
                        text = if (overlayGranted) {
                            "Draggable frosted HUD outside DroidMCP (invisible to agent, auto-hides on sensitive apps)"
                        } else {
                            "Requires Overlay permission — tap to grant"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = if (overlayGranted) voicePalette.mutedText else voicePalette.accentAmber,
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
                        checkedThumbColor = voicePalette.switchCheckedThumb,
                        checkedTrackColor = voicePalette.accentBlue.copy(alpha = 0.78f),
                        uncheckedThumbColor = voicePalette.switchUncheckedThumb,
                        uncheckedTrackColor = voicePalette.switchUncheckedTrack
                    ),
                    modifier = Modifier.testTag("live_float_dock_switch")
                )
            }

            // Section D: Push-to-Talk vs Hands-Free VAD Toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(voicePalette.subtleSurface)
                    .border(1.dp, voicePalette.subtleBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Push-to-Talk Mode",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = voicePalette.primaryText
                    )
                    Text(
                        text = if (pushToTalkEnabled) {
                            "Hold mic button to stream audio (ideal for noisy environments)"
                        } else {
                            "Hands-Free VAD listening continuously when unmuted"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = voicePalette.mutedText
                    )
                }
                Switch(
                    checked = pushToTalkEnabled,
                    onCheckedChange = onTogglePushToTalk,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = voicePalette.switchCheckedThumb,
                        checkedTrackColor = voicePalette.accentTeal.copy(alpha = 0.78f),
                        uncheckedThumbColor = voicePalette.switchUncheckedThumb,
                        uncheckedTrackColor = voicePalette.switchUncheckedTrack
                    ),
                    modifier = Modifier.testTag("live_ptt_switch")
                )
            }

            // Section E: Pocket Mode (Earbuds / Screen Off)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(voicePalette.subtleSurface)
                    .border(1.dp, voicePalette.subtleBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Pocket Mode (Screen Off)",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = voicePalette.primaryText
                    )
                    Text(
                        text = "Keep Voice Control & Bluetooth earbuds active when the screen turns off",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = voicePalette.mutedText
                    )
                }
                Switch(
                    checked = pocketModeEnabled,
                    onCheckedChange = onTogglePocketMode,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = voicePalette.switchCheckedThumb,
                        checkedTrackColor = voicePalette.accentMint.copy(alpha = 0.78f),
                        uncheckedThumbColor = voicePalette.switchUncheckedThumb,
                        uncheckedTrackColor = voicePalette.switchUncheckedTrack
                    ),
                    modifier = Modifier.testTag("live_pocket_mode_switch")
                )
            }

            // Section F: Hybrid Local Command Fast-Path Toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(voicePalette.subtleSurface)
                    .border(1.dp, voicePalette.subtleBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Instant Local Fast-Path",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = voicePalette.primaryText
                    )
                    Text(
                        text = "Execute volume, flashlight, home, back, screenshot & app launches in <50ms locally",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = voicePalette.mutedText
                    )
                }
                Switch(
                    checked = localFastPathEnabled,
                    onCheckedChange = onToggleLocalFastPath,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = voicePalette.switchCheckedThumb,
                        checkedTrackColor = voicePalette.accentBlue.copy(alpha = 0.78f),
                        uncheckedThumbColor = voicePalette.switchUncheckedThumb,
                        uncheckedTrackColor = voicePalette.switchUncheckedTrack
                    ),
                    modifier = Modifier.testTag("live_local_fast_path_switch")
                )
            }

            // Section G: Smart Notification Rule (Auto-Copy 6-Digit OTPs)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(voicePalette.subtleSurface)
                    .border(1.dp, voicePalette.subtleBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "Auto-Copy 6-Digit OTPs",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = voicePalette.primaryText
                    )
                    Text(
                        text = "Automatically copy verification codes from incoming notifications to Android's sensitive clipboard",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = voicePalette.mutedText
                    )
                }
                Switch(
                    checked = otpAutoCopyEnabled,
                    onCheckedChange = onToggleOtpAutoCopy,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = voicePalette.switchCheckedThumb,
                        checkedTrackColor = voicePalette.accentTeal.copy(alpha = 0.78f),
                        uncheckedThumbColor = voicePalette.switchUncheckedThumb,
                        uncheckedTrackColor = voicePalette.switchUncheckedTrack
                    ),
                    modifier = Modifier.testTag("live_otp_auto_copy_switch")
                )
            }

            // Section H: Behavior Presets & Custom Instructions
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(voicePalette.subtleSurface)
                    .border(1.dp, voicePalette.subtleBorder, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "BEHAVIOR PRESET & INSTRUCTIONS",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 0.6.sp
                    ),
                    color = voicePalette.primaryText
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VoiceBehaviorPreset.entries.forEach { preset ->
                        val selected = preset == behaviorPreset
                        val chipInteraction = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) voicePalette.accentBlue.copy(alpha = 0.18f)
                                    else voicePalette.subtleSurface
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (selected) voicePalette.accentBlue.copy(alpha = 0.65f) else voicePalette.subtleBorder,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable(
                                    interactionSource = chipInteraction,
                                    indication = ripple(bounded = true, color = voicePalette.rippleColor),
                                    onClick = { onSelectBehaviorPreset(preset) }
                                )
                                .padding(vertical = 8.dp, horizontal = 6.dp)
                                .testTag("voice_preset_${preset.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 10.5.sp
                                ),
                                color = if (selected) voicePalette.primaryText else voicePalette.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = customDraft,
                    onValueChange = { customDraft = it },
                    maxLines = 3,
                    label = { Text("Custom Instructions (optional)", color = voicePalette.mutedText) },
                    placeholder = { Text("e.g. Always confirm before sending messages…", color = voicePalette.placeholderText) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = voicePalette.primaryText,
                        unfocusedTextColor = voicePalette.primaryText,
                        focusedBorderColor = voicePalette.accentBlue,
                        unfocusedBorderColor = voicePalette.subtleBorder,
                        cursorColor = voicePalette.accentBlue
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("voice_custom_instructions_input")
                )
                if (customDraft.trim() != customInstructions.trim()) {
                    LiquidGlassPillButton(
                        text = "SAVE INSTRUCTIONS",
                        onClick = { onSaveCustomInstructions(customDraft) },
                        accentColor = voicePalette.accentBlue,
                        highlighted = true,
                        backdrop = backdrop,
                        testTag = "voice_save_instructions_button"
                    )
                }
            }

            // Section I: Editable Personal Memory List
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(voicePalette.subtleSurface)
                    .border(1.dp, voicePalette.subtleBorder, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "PERSONAL MEMORY (${personalMemory.size})",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 0.6.sp
                    ),
                    color = voicePalette.primaryText
                )
                if (personalMemory.isEmpty()) {
                    Text(
                        text = "Add concise personal facts (e.g. \"Home city is Austin\", \"Prefer WhatsApp over SMS\") appended to Voice Control.",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = voicePalette.mutedText
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        personalMemory.forEach { fact ->
                            val removeInteraction = remember { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(voicePalette.accentTeal.copy(alpha = 0.14f))
                                    .border(1.dp, voicePalette.accentTeal.copy(alpha = 0.40f), RoundedCornerShape(999.dp))
                                    .clickable(
                                        interactionSource = removeInteraction,
                                        indication = ripple(bounded = true, color = voicePalette.rippleColor),
                                        onClick = { onRemovePersonalMemory(fact) }
                                    )
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = fact,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                    color = voicePalette.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove memory item",
                                    tint = voicePalette.mutedText,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = memoryDraft,
                        onValueChange = { memoryDraft = it },
                        singleLine = true,
                        placeholder = { Text("Add a memory fact…", color = voicePalette.placeholderText) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = voicePalette.primaryText,
                            unfocusedTextColor = voicePalette.primaryText,
                            focusedBorderColor = voicePalette.accentTeal,
                            unfocusedBorderColor = voicePalette.subtleBorder,
                            cursorColor = voicePalette.accentTeal
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("voice_memory_input")
                    )
                    LiquidGlassPillButton(
                        text = "ADD",
                        onClick = {
                            if (memoryDraft.isNotBlank()) {
                                onAddPersonalMemory(memoryDraft)
                                memoryDraft = ""
                            }
                        },
                        enabled = memoryDraft.isNotBlank(),
                        accentColor = voicePalette.accentTeal,
                        highlighted = true,
                        backdrop = backdrop,
                        testTag = "voice_memory_add_button"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Encrypted on-device via Tink • Honors ACLs, Privacy Shield & HITL",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = voicePalette.mutedText,
                    modifier = Modifier.weight(1f)
                )
                if (apiKeyDraft.isNotBlank()) {
                    Text(
                        text = "DONE",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = voicePalette.accentBlue,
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
    val voicePalette = rememberVoiceGlassPalette()
    val interaction = remember { MutableInteractionSource() }
    val shape = remember { RoundedCornerShape(12.dp) }
    Row(
        modifier = Modifier
            .clip(shape)
            .background(
                if (selected) voicePalette.accentBlue.copy(alpha = 0.16f)
                else voicePalette.subtleSurface
            )
            .border(
                width = 1.dp,
                color = if (selected) voicePalette.accentBlue.copy(alpha = 0.62f) else voicePalette.subtleBorder,
                shape = shape
            )
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = voicePalette.rippleColor),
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
            color = if (selected) voicePalette.primaryText else voicePalette.primaryText.copy(alpha = 0.88f)
        )
        Text(
            text = option.toneTag,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 9.sp
            ),
            color = if (selected) voicePalette.accentTeal else voicePalette.mutedText
        )
    }
}

@Composable
private fun TranscriptBubbleRow(
    item: LiveTranscriptItem,
    backdrop: LiquidGlassBackdropState
) {
    val voicePalette = rememberVoiceGlassPalette()
    when (item.role) {
        TranscriptRole.USER -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                LiquidGlassCard(
                    cornerRadius = 16.dp,
                    accentColor = voicePalette.accentBlue,
                    backdrop = backdrop,
                    modifier = Modifier.widthIn(max = 310.dp)
                ) {
                    Text(
                        text = item.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = voicePalette.primaryText,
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
                        color = voicePalette.primaryText.copy(alpha = 0.94f),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }

        TranscriptRole.TOOL -> {
            val phaseColor = when (item.toolPhase) {
                ToolCallPhase.RUNNING -> voicePalette.accentBlue
                ToolCallPhase.SUCCEEDED -> voicePalette.accentMint
                ToolCallPhase.FAILED -> voicePalette.accentRed
                ToolCallPhase.CANCELLED -> voicePalette.accentAmber
                null -> voicePalette.mutedText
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
                    .background(voicePalette.subtleSurface)
                    .border(1.dp, phaseColor.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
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
                                color = voicePalette.mutedText
                            )
                        }
                    }
                    if (item.text.isNotBlank()) {
                        Text(
                            text = item.text,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = voicePalette.primaryText.copy(alpha = 0.78f),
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
                    color = voicePalette.mutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
