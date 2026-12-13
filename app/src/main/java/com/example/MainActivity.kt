package com.example

import android.Manifest
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.PillAnchorPosition
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.ui.DroidMcpViewModel
import com.droidmcp.agent.ui.fx.ToolActionFxCanvas
import com.droidmcp.agent.ui.screens.AuditInspectorScreen
import com.droidmcp.agent.ui.screens.DashboardScreen
import com.droidmcp.agent.ui.screens.GeminiLiveScreen
import com.droidmcp.agent.ui.screens.SurvivalScreen
import com.droidmcp.agent.ui.screens.ToolsAclScreen
import com.droidmcp.agent.ui.theme.AgentPill
import com.droidmcp.agent.ui.theme.CutoutAnchorGeometry
import com.droidmcp.agent.ui.theme.LiquidAmbientBackdrop
import com.droidmcp.agent.ui.theme.LiquidGlassBottomPillBar
import com.droidmcp.agent.ui.theme.NavTabItem
import com.droidmcp.agent.ui.theme.OrbMode
import com.example.ui.theme.DroidMcpTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val ROUTE_DASHBOARD = "dashboard"
private const val ROUTE_TOOLS = "tools"
private const val ROUTE_AUDIT = "audit"
private const val ROUTE_SURVIVAL = "survival"
private const val ROUTE_GEMINI_LIVE = "gemini_live"

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val openLiveSignal = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(EXTRA_OPEN_GEMINI_LIVE, false) == true) {
            openLiveSignal.value++
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            val viewModel: DroidMcpViewModel = hiltViewModel()
            // Persisted in SecureConfigStore DataStore so dark/light choice survives cold restarts
            val darkTheme by remember(viewModel) {
                viewModel.config.map { it.darkTheme }.distinctUntilChanged()
            }.collectAsStateWithLifecycle(initialValue = true)

            SideEffect {
                if (darkTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    )
                }
            }

            DroidMcpTheme(darkTheme = darkTheme) {
                DroidMcpRootApp(
                    darkTheme = darkTheme,
                    onToggleTheme = viewModel::toggleDarkTheme,
                    openLiveTrigger = openLiveSignal.value,
                    viewModel = viewModel
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_GEMINI_LIVE, false)) {
            openLiveSignal.value++
        }
    }

    companion object {
        const val EXTRA_OPEN_GEMINI_LIVE = "com.droidmcp.agent.EXTRA_OPEN_GEMINI_LIVE"
    }
}

/**
 * 120fps Scoped State Root:
 * Only navigation chrome and fallback overlay visibility live here. Each screen route collects
 * strictly its own StateFlows so updates in Audit/Tools/Uptime never trigger root recompositions.
 */
@Composable
fun DroidMcpRootApp(
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    openLiveTrigger: Int = 0,
    viewModel: DroidMcpViewModel = hiltViewModel()
) {
    var currentRoute by rememberSaveable { mutableStateOf(ROUTE_DASHBOARD) }
    var isActivityInForeground by remember { mutableStateOf(true) }

    androidx.compose.runtime.LaunchedEffect(openLiveTrigger) {
        if (openLiveTrigger > 0) {
            currentRoute = ROUTE_GEMINI_LIVE
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> isActivityInForeground = true
                Lifecycle.Event.ON_RESUME -> {
                    isActivityInForeground = true
                    viewModel.refreshEnvironment()
                }
                Lifecycle.Event.ON_STOP -> isActivityInForeground = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.setInGeminiLiveScreen(false)
        }
    }

    // Automatically attach floating Live dock whenever user leaves GeminiLiveScreen (or backgrounds app)
    androidx.compose.runtime.LaunchedEffect(isActivityInForeground, currentRoute) {
        viewModel.setInGeminiLiveScreen(isActivityInForeground && currentRoute == ROUTE_GEMINI_LIVE)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshEnvironment()
    }

    var pendingAudioPermissionAction by remember { mutableStateOf<String?>(null) }
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshGeminiMicPermission()
        when (pendingAudioPermissionAction) {
            "connect" -> viewModel.startGeminiLive(voiceEnabled = granted)
            "unmute" -> if (granted) viewModel.toggleGeminiLiveMicMute()
        }
        pendingAudioPermissionAction = null
    }

    if (currentRoute != ROUTE_DASHBOARD) {
        BackHandler { currentRoute = ROUTE_DASHBOARD }
    }

    val missingCorePermCount by remember(viewModel) {
        viewModel.permissions
            .map { p -> (if (!p.accessibilityEnabled) 1 else 0) + (if (!p.overlayGranted) 1 else 0) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = 0)

    val tabs = remember(missingCorePermCount) {
        listOf(
            NavTabItem(ROUTE_DASHBOARD, "Control", Icons.Default.Dashboard),
            NavTabItem(ROUTE_TOOLS, "Tools", Icons.Default.Build),
            NavTabItem(ROUTE_GEMINI_LIVE, "Voice", Icons.Default.GraphicEq),
            NavTabItem(ROUTE_AUDIT, "Activity", Icons.AutoMirrored.Filled.ReceiptLong),
            NavTabItem(ROUTE_SURVIVAL, "System", Icons.Default.Settings, badgeCount = missingCorePermCount)
        )
    }

    LiquidAmbientBackdrop(orbMode = OrbMode.IDLE) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isLiveTab = currentRoute == ROUTE_GEMINI_LIVE
            val useRail = maxWidth >= 840.dp

            Row(modifier = Modifier.fillMaxSize()) {
                if (useRail) {
                    NavigationRail(
                        containerColor = Color.Transparent,
                        modifier = Modifier.statusBarsPadding()
                    ) {
                        tabs.forEach { tab ->
                            NavigationRailItem(
                                selected = currentRoute == tab.route,
                                onClick = { currentRoute = tab.route },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .then(if (isLiveTab) Modifier else Modifier.statusBarsPadding())
                ) {
                    AnimatedContent(
                        targetState = currentRoute,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(durationMillis = 150)) togetherWith
                                fadeOut(animationSpec = tween(durationMillis = 110))
                        },
                        label = "routeCrossfade"
                    ) { route ->
                        when (route) {
                            ROUTE_DASHBOARD -> DashboardRoute(
                                viewModel = viewModel,
                                darkTheme = darkTheme,
                                onToggleTheme = onToggleTheme,
                                onOpenSystemTab = { currentRoute = ROUTE_SURVIVAL },
                                onOpenGeminiLive = { currentRoute = ROUTE_GEMINI_LIVE },
                                onRequestPostNotifications = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }
                            )

                            ROUTE_TOOLS -> ToolsRoute(viewModel = viewModel)

                            ROUTE_AUDIT -> AuditRoute(viewModel = viewModel)

                            ROUTE_SURVIVAL -> SurvivalRoute(
                                viewModel = viewModel,
                                onRequestPostNotifications = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }
                            )

                            ROUTE_GEMINI_LIVE -> GeminiLiveRoute(
                                viewModel = viewModel,
                                bottomBarInsetDp = if (useRail) 10 else 84,
                                showBackButton = false,
                                onClose = { currentRoute = ROUTE_DASHBOARD },
                                onRequestAudioPermission = { action ->
                                    pendingAudioPermissionAction = action
                                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            )
                        }
                    }

                    // Isolated fallback pill host so pill changes never recompose the active route
                    FallbackAgentPillHost(
                        viewModel = viewModel,
                        modifier = Modifier.fillMaxSize()
                    )

                    if (!useRail) {
                        BottomNavDockHost(
                            viewModel = viewModel,
                            tabs = tabs,
                            selectedRoute = currentRoute,
                            onSelect = { currentRoute = it },
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }
            }

            // Full-bleed in-app FX fallback when system overlay isn't attached yet (0% idle CPU)
            FallbackActionFxHost(viewModel = viewModel)
        }
    }
}

@Composable
private fun BottomNavDockHost(
    viewModel: DroidMcpViewModel,
    tabs: List<NavTabItem>,
    selectedRoute: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isVoiceSessionActive by remember(viewModel) {
        viewModel.geminiLiveState
            .map { it.isConnected || it.status == com.droidmcp.agent.live.LiveSessionStatus.CONNECTING }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)

    LiquidGlassBottomPillBar(
        tabs = tabs,
        selectedRoute = selectedRoute,
        onSelect = onSelect,
        centerRoute = ROUTE_GEMINI_LIVE,
        centerActiveSession = isVoiceSessionActive,
        modifier = modifier
    )
}

@Composable
private fun FallbackActionFxHost(viewModel: DroidMcpViewModel) {
    val isFxOverlayAttached by viewModel.isActionFxOverlayAttached.collectAsStateWithLifecycle()
    if (!isFxOverlayAttached) {
        ToolActionFxCanvas(
            fxBus = viewModel.getActionFxBus(),
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun FallbackAgentPillHost(
    viewModel: DroidMcpViewModel,
    modifier: Modifier = Modifier
) {
    val pillState by viewModel.pillState.collectAsStateWithLifecycle()
    val temporarilyHidden by viewModel.pillTemporarilyHidden.collectAsStateWithLifecycle()
    val isOverlayAttached by viewModel.isOverlayAttached.collectAsStateWithLifecycle()
    if (!isOverlayAttached && !temporarilyHidden && pillState !is AgentPillState.Idle) {
        val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
        val config by viewModel.config.collectAsStateWithLifecycle()
        val alignment = when (config.pillAnchorPosition) {
            PillAnchorPosition.TOP_LEFT -> Alignment.TopStart
            PillAnchorPosition.TOP_RIGHT -> Alignment.TopEnd
            PillAnchorPosition.TOP_CENTER -> Alignment.TopCenter
        }
        Box(
            modifier = modifier.padding(top = config.pillOffsetYDp.dp),
            contentAlignment = alignment
        ) {
            AgentPill(
                state = pillState,
                tunnelState = tunnelState,
                tunnelProvider = config.tunnelProvider,
                isVisible = true,
                cutoutGeometry = CutoutAnchorGeometry(anchorPosition = config.pillAnchorPosition)
            )
        }
    }
}

@Composable
private fun DashboardRoute(
    viewModel: DroidMcpViewModel,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onOpenSystemTab: () -> Unit,
    onOpenGeminiLive: () -> Unit,
    onRequestPostNotifications: () -> Unit
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val metrics by viewModel.serverMetrics.collectAsStateWithLifecycle()
    val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
    val tunnelLogs by viewModel.tunnelLogs.collectAsStateWithLifecycle()
    val pillState by viewModel.pillState.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val localLanIp by viewModel.localLanIp.collectAsStateWithLifecycle()
    val tailscaleIp by viewModel.tailscaleIp.collectAsStateWithLifecycle()
    val ngrokBinaryAvailable by viewModel.ngrokBinaryAvailable.collectAsStateWithLifecycle()
    val cloudflareBinaryAvailable by viewModel.cloudflareBinaryAvailable.collectAsStateWithLifecycle()
    val toolPolicies by viewModel.toolPolicies.collectAsStateWithLifecycle()
    val isLiveActive by remember(viewModel) {
        viewModel.geminiLiveState.map { it.isConnected }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)

    val enabledToolsCount = remember(toolPolicies) {
        if (toolPolicies.isEmpty()) McpToolCatalog.allTools.size else toolPolicies.count { it.enabled }
    }

    DashboardScreen(
        config = config,
        metrics = metrics,
        tunnelState = tunnelState,
        tunnelLogs = tunnelLogs,
        pillState = pillState,
        permissions = permissions,
        localLanIp = localLanIp,
        tailscaleIp = tailscaleIp,
        ngrokBinaryAvailable = ngrokBinaryAvailable,
        cloudflareBinaryAvailable = cloudflareBinaryAvailable,
        enabledToolsCount = enabledToolsCount,
        darkTheme = darkTheme,
        onToggleTheme = onToggleTheme,
        onToggleServer = {
            if (!metrics.isRunning && !permissions.postNotificationsGranted) {
                onRequestPostNotifications()
            }
            viewModel.toggleServer()
        },
        onStartTunnel = viewModel::startTunnel,
        onStopTunnel = viewModel::stopTunnel,
        onClearTunnelLogs = viewModel::clearTunnelLogs,
        onExportTunnelLogs = viewModel::exportTunnelLogs,
        onSelectTier = viewModel::updateExecutionTier,
        onBuildMcpConfig = viewModel::buildMcpClientConfigJson,
        onBuildQrPayload = viewModel::buildQrPairingPayload,
        onOpenSystemTab = onOpenSystemTab,
        isGeminiLiveActive = isLiveActive,
        onOpenGeminiLive = onOpenGeminiLive
    )
}

@Composable
private fun GeminiLiveRoute(
    viewModel: DroidMcpViewModel,
    bottomBarInsetDp: Int = 84,
    showBackButton: Boolean = false,
    onClose: () -> Unit,
    onRequestAudioPermission: (String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as? ComponentActivity
    val liveState by viewModel.geminiLiveState.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()

    GeminiLiveScreen(
        liveState = liveState,
        audioLevelsFlow = viewModel.geminiLiveAudioLevels,
        savedApiKey = config.geminiApiKey,
        bottomBarInsetDp = bottomBarInsetDp,
        showBackButton = showBackButton,
        onClose = onClose,
        onConnectVoice = {
            if (liveState.micPermissionGranted) {
                viewModel.startGeminiLive(voiceEnabled = true)
            } else {
                onRequestAudioPermission("connect")
            }
        },
        onDisconnect = viewModel::stopGeminiLive,
        onReconnect = viewModel::reconnectGeminiLive,
        onToggleMicMute = {
            if (liveState.micMuted && !liveState.micPermissionGranted) {
                onRequestAudioPermission("unmute")
            } else {
                viewModel.toggleGeminiLiveMicMute()
            }
        },
        onPttPressChange = viewModel::setVoicePttHolding,
        onTogglePushToTalk = viewModel::setVoicePushToTalkEnabled,
        onTogglePocketMode = viewModel::setVoicePocketModeEnabled,
        onTogglePause = viewModel::toggleGeminiLivePause,
        onToggleSpeakerMute = viewModel::toggleGeminiLiveSpeakerMute,
        onCycleAudioRoute = viewModel::cycleGeminiLiveAudioRoute,
        onCaptureScreen = viewModel::captureVoiceScreen,
        onToggleLiveWatch = viewModel::toggleVoiceLiveWatch,
        onMinimizeToFloatingHud = {
            if (!permissions.overlayGranted) {
                runCatching {
                    context.startActivity(viewModel.getPermissionInspector().overlaySettingsIntent())
                }
            } else {
                if (!config.geminiLiveFloatDockEnabled) {
                    viewModel.updateGeminiLiveFloatDockEnabled(true)
                }
                viewModel.setInGeminiLiveScreen(false)
                activity?.moveTaskToBack(true)
            }
        },
        onInterrupt = viewModel::interruptGeminiLive,
        onSendText = viewModel::sendGeminiLiveText,
        onSaveApiKeyAndFetchModels = viewModel::saveGeminiApiKeyAndFetchModels,
        onRefreshModels = viewModel::fetchGeminiLiveModels,
        onSelectModel = viewModel::selectGeminiLiveModel,
        onSelectVoice = viewModel::selectGeminiLiveVoice,
        onClearTranscript = viewModel::clearGeminiLiveTranscript,
        floatDockEnabled = config.geminiLiveFloatDockEnabled,
        overlayGranted = permissions.overlayGranted,
        onToggleFloatDock = viewModel::updateGeminiLiveFloatDockEnabled,
        onRequestOverlayPermission = {
            runCatching {
                context.startActivity(viewModel.getPermissionInspector().overlaySettingsIntent())
            }
        },
        behaviorPreset = config.voiceBehaviorPreset,
        customInstructions = config.voiceCustomInstructions,
        personalMemory = config.voicePersonalMemory,
        localFastPathEnabled = config.voiceLocalFastPathEnabled,
        otpAutoCopyEnabled = config.otpAutoCopyEnabled,
        onSelectBehaviorPreset = viewModel::updateVoiceBehaviorPreset,
        onSaveCustomInstructions = viewModel::updateVoiceCustomInstructions,
        onAddPersonalMemory = viewModel::addVoicePersonalMemory,
        onRemovePersonalMemory = viewModel::removeVoicePersonalMemory,
        onToggleLocalFastPath = viewModel::updateVoiceLocalFastPathEnabled,
        onToggleOtpAutoCopy = viewModel::updateOtpAutoCopyEnabled
    )
}

@Composable
private fun SurvivalRoute(
    viewModel: DroidMcpViewModel,
    onRequestPostNotifications: () -> Unit
) {
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val diagnosticResult by viewModel.diagnosticResult.collectAsStateWithLifecycle()
    val runningDiagnostic by viewModel.runningDiagnostic.collectAsStateWithLifecycle()

    SurvivalScreen(
        config = config,
        permissions = permissions,
        diagnosticResult = diagnosticResult,
        runningDiagnostic = runningDiagnostic,
        permissionInspector = viewModel.getPermissionInspector(),
        endpointBase = viewModel.activeEndpointBase(),
        onRequestPostNotifications = onRequestPostNotifications,
        onSelectWakeLockMode = viewModel::updateWakeLockMode,
        onRunDiagnostic = viewModel::runSurvivalDiagnostic,
        onToggleActionVisualFx = viewModel::updateActionVisualFxEnabled,
        onUpdatePillPosition = viewModel::updatePillPosition,
        onPreviewFx = viewModel::previewFx,
        onPreviewPillState = viewModel::previewPillState,
        onRotateToken = viewModel::rotateBearerToken,
        onSaveSettings = viewModel::saveServerAndTunnelSettings,
        onTriggerPanicStop = viewModel::triggerPanicStop,
        onToggleShakePanicStop = viewModel::updateShakePanicStopEnabled,
        onToggleAutoMaskSensitiveData = viewModel::updateAutoMaskSensitiveData,
        onAddHitlKeyword = viewModel::addHitlSensitiveKeyword,
        onRemoveHitlKeyword = viewModel::removeHitlSensitiveKeyword,
        onResetHitlKeywords = viewModel::resetHitlSensitiveKeywords,
        onCreateScopedToken = viewModel::createScopedToken,
        onRevokeScopedToken = viewModel::revokeScopedToken,
        onToggleLiveBrowserMirror = viewModel::updateLiveBrowserMirrorEnabled
    )
}

@Composable
private fun ToolsRoute(viewModel: DroidMcpViewModel) {
    val toolPolicies by viewModel.toolPolicies.collectAsStateWithLifecycle()
    val blockedPackages by viewModel.blockedPackages.collectAsStateWithLifecycle()
    val toolTestState by viewModel.toolTestState.collectAsStateWithLifecycle()
    val macros by viewModel.macros.collectAsStateWithLifecycle()
    val isRecordingMacro by viewModel.isRecordingMacro.collectAsStateWithLifecycle()
    val recordedMacroSteps by viewModel.recordedMacroSteps.collectAsStateWithLifecycle()

    ToolsAclScreen(
        policies = toolPolicies,
        blockedPackages = blockedPackages,
        toolTestState = toolTestState,
        macros = macros,
        isRecordingMacro = isRecordingMacro,
        recordedMacroSteps = recordedMacroSteps,
        onSetToolEnabled = viewModel::setToolEnabled,
        onSetToolRequiresHitl = viewModel::setToolRequiresHitl,
        onResetToolDefaults = viewModel::resetToolPoliciesToDefaults,
        onRequireHitlOnMutating = viewModel::requireHitlOnMutatingTools,
        onRunToolTest = viewModel::runToolTest,
        onAddBlockedPackage = viewModel::addBlockedPackage,
        onSetBlockedPackageEnabled = viewModel::setBlockedPackageEnabled,
        onSetPackagePrivacyMode = viewModel::setPackagePrivacyMode,
        onRemoveBlockedPackage = viewModel::removeBlockedPackage,
        onStartMacroRecording = viewModel::startMacroRecording,
        onStopAndSaveMacro = viewModel::stopAndSaveMacro,
        onCancelMacroRecording = viewModel::cancelMacroRecording,
        onDeleteMacro = viewModel::deleteMacro,
        onRunMacro = viewModel::runMacro
    )
}

@Composable
private fun AuditRoute(viewModel: DroidMcpViewModel) {
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val trafficEvents by viewModel.trafficEvents.collectAsStateWithLifecycle()

    AuditInspectorScreen(
        logs = auditLogs,
        liveTraffic = trafficEvents,
        onClearLogs = viewModel::clearAuditLogs,
        onClearLiveTraffic = viewModel::clearTrafficStream,
        onExportFile = viewModel::exportAuditLogsToFile
    )
}
