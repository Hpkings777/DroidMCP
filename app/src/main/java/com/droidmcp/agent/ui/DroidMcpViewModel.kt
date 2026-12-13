package com.droidmcp.agent.ui

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.data.db.AuditLogEntity
import com.droidmcp.agent.data.db.AuditRepository
import com.droidmcp.agent.data.db.BlockedPackageEntity
import com.droidmcp.agent.data.db.MacroEntity
import com.droidmcp.agent.data.db.MacroRepository
import com.droidmcp.agent.data.db.PolicyRepository
import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.AppPrivacyMode
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.domain.PermissionSnapshot
import com.droidmcp.agent.domain.PillAnchorPosition
import com.droidmcp.agent.domain.ServerMetrics
import com.droidmcp.agent.domain.SurvivalDiagnosticResult
import com.droidmcp.agent.domain.TokenScope
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.domain.VoiceBehaviorPreset
import com.droidmcp.agent.domain.WakeLockMode
import com.droidmcp.agent.live.AudioLevelSnapshot
import com.droidmcp.agent.live.GeminiLiveSessionController
import com.droidmcp.agent.live.GeminiLiveUiState
import com.droidmcp.agent.mcp.MacroRecorder
import com.droidmcp.agent.mcp.MacroStep
import com.droidmcp.agent.mcp.McpClientPreset
import com.droidmcp.agent.mcp.McpClientPresets
import com.droidmcp.agent.mcp.McpHttpServer
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.mcp.McpTrafficBus
import com.droidmcp.agent.mcp.McpTrafficEvent
import com.droidmcp.agent.security.AccessControlEngine
import com.droidmcp.agent.security.AgentActivityBus
import com.droidmcp.agent.security.PanicStopController
import com.droidmcp.agent.service.DynamicAgentOverlayController
import com.droidmcp.agent.service.GeminiLiveFloatingDockController
import com.droidmcp.agent.service.McpHostForegroundService
import com.droidmcp.agent.service.PermissionInspector
import com.droidmcp.agent.service.WatchdogWorker
import com.droidmcp.agent.tunnel.TunnelManager
import com.droidmcp.agent.ui.fx.FxRect
import com.droidmcp.agent.ui.fx.ToolActionFxBus
import com.droidmcp.agent.ui.fx.ToolActionFxOverlayController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import javax.inject.Inject

data class ToolTestState(
    val running: Boolean = false,
    val lastToolName: String = "",
    val output: String = "",
    val isError: Boolean = false,
    val durationMs: Long = 0L,
    val imageBase64: String? = null,
    val imageMimeType: String? = null
)

@HiltViewModel
class DroidMcpViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configStore: SecureConfigStore,
    private val policyRepository: PolicyRepository,
    private val auditRepository: AuditRepository,
    private val permissionInspector: PermissionInspector,
    private val mcpHttpServer: McpHttpServer,
    private val tunnelManager: TunnelManager,
    private val overlayController: DynamicAgentOverlayController,
    private val actionFxOverlayController: ToolActionFxOverlayController,
    private val accessControlEngine: AccessControlEngine,
    private val activityBus: AgentActivityBus,
    private val trafficBus: McpTrafficBus,
    private val actionFxBus: ToolActionFxBus,
    private val okHttpClient: OkHttpClient,
    private val geminiLiveController: GeminiLiveSessionController,
    private val floatingDockController: GeminiLiveFloatingDockController,
    private val macroRepository: MacroRepository,
    private val macroRecorder: MacroRecorder,
    private val panicStopController: PanicStopController
) : ViewModel() {

    private val prettyJson = Json { prettyPrint = true; ignoreUnknownKeys = true }

    val config: StateFlow<AgentConfig> = configStore.config
    val serverMetrics: StateFlow<ServerMetrics> = mcpHttpServer.metrics
    val tunnelState: StateFlow<TunnelState> = tunnelManager.state
    val tunnelLogs: StateFlow<List<String>> = tunnelManager.logs
    val permissions: StateFlow<PermissionSnapshot> = permissionInspector.snapshot
    val pillState: StateFlow<AgentPillState> = activityBus.pillState
    val pillTemporarilyHidden: StateFlow<Boolean> = activityBus.temporarilyHidden
    val isOverlayAttached: StateFlow<Boolean> = overlayController.isOverlayAttached
    val isActionFxOverlayAttached: StateFlow<Boolean> = actionFxOverlayController.isArmed
    val trafficEvents: StateFlow<List<McpTrafficEvent>> = trafficBus.events
    val geminiLiveState: StateFlow<GeminiLiveUiState> = geminiLiveController.uiState
    val geminiLiveAudioLevels: StateFlow<AudioLevelSnapshot> = geminiLiveController.audioLevels

    val toolPolicies: StateFlow<List<ToolPolicyEntity>> = policyRepository.toolPolicies
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val blockedPackages: StateFlow<List<BlockedPackageEntity>> = policyRepository.blockedPackages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val auditLogs: StateFlow<List<AuditLogEntity>> = auditRepository.recentLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val macros: StateFlow<List<MacroEntity>> = macroRepository.macros
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val isRecordingMacro: StateFlow<Boolean> = macroRecorder.isRecording
    val recordedMacroSteps: StateFlow<List<MacroStep>> = macroRecorder.recordedSteps

    private val _localLanIp = MutableStateFlow("127.0.0.1")
    val localLanIp: StateFlow<String> = _localLanIp.asStateFlow()

    private val _tailscaleIp = MutableStateFlow<String?>(null)
    val tailscaleIp: StateFlow<String?> = _tailscaleIp.asStateFlow()

    private val _diagnosticResult = MutableStateFlow<SurvivalDiagnosticResult?>(null)
    val diagnosticResult: StateFlow<SurvivalDiagnosticResult?> = _diagnosticResult.asStateFlow()

    private val _runningDiagnostic = MutableStateFlow(false)
    val runningDiagnostic: StateFlow<Boolean> = _runningDiagnostic.asStateFlow()

    private val _toolTestState = MutableStateFlow(ToolTestState())
    val toolTestState: StateFlow<ToolTestState> = _toolTestState.asStateFlow()

    private val _ngrokBinaryAvailable = MutableStateFlow(false)
    val ngrokBinaryAvailable: StateFlow<Boolean> = _ngrokBinaryAvailable.asStateFlow()

    private val _cloudflareBinaryAvailable = MutableStateFlow(false)
    val cloudflareBinaryAvailable: StateFlow<Boolean> = _cloudflareBinaryAvailable.asStateFlow()

    init {
        viewModelScope.launch {
            policyRepository.ensureSeeded(McpToolCatalog.allTools)
        }
        floatingDockController.startMonitoring()
        refreshEnvironment()
    }

    fun refreshEnvironment() {
        permissionInspector.refresh()
        _ngrokBinaryAvailable.value = tunnelManager.isNgrokBinaryAvailable()
        _cloudflareBinaryAvailable.value = tunnelManager.isCloudflareBinaryAvailable()
        viewModelScope.launch(Dispatchers.IO) {
            val (lanIp, tsIp) = resolveNetworkAddresses()
            _localLanIp.value = lanIp
            _tailscaleIp.value = tsIp
        }
        // Auto-attach system overlays as soon as overlay permission is granted while server is running
        if (permissionInspector.snapshot.value.overlayGranted && serverMetrics.value.isRunning) {
            viewModelScope.launch {
                overlayController.attachIfPermitted()
                if (config.value.actionVisualFxEnabled) {
                    actionFxOverlayController.attachIfPermitted()
                }
            }
        }
        geminiLiveController.refreshMicPermission()
    }

    fun getPermissionInspector(): PermissionInspector = permissionInspector

    fun getActionFxBus(): ToolActionFxBus = actionFxBus

    // ── Native Gemini Live Test Mode controls ────────────────────────────────────────────────

    fun refreshGeminiMicPermission() {
        geminiLiveController.refreshMicPermission()
    }

    fun startGeminiLive(voiceEnabled: Boolean = true) {
        geminiLiveController.startSession(voiceEnabled = voiceEnabled)
    }

    fun stopGeminiLive() {
        geminiLiveController.stopSession()
    }

    fun toggleGeminiLiveMicMute() {
        geminiLiveController.toggleMicMute()
    }

    fun toggleGeminiLivePause() {
        geminiLiveController.togglePause()
    }

    fun toggleGeminiLiveSpeakerMute() {
        geminiLiveController.toggleSpeakerMute()
    }

    fun interruptGeminiLive() {
        geminiLiveController.interruptPlayback()
    }

    fun sendGeminiLiveText(text: String) {
        geminiLiveController.sendTextPrompt(text)
    }

    fun saveGeminiApiKeyAndFetchModels(apiKey: String) {
        geminiLiveController.saveApiKeyAndFetchModels(apiKey)
    }

    fun fetchGeminiLiveModels(explicitApiKey: String? = null) {
        geminiLiveController.fetchModels(explicitApiKey)
    }

    fun selectGeminiLiveModel(modelId: String) {
        geminiLiveController.selectModel(modelId)
    }

    fun selectGeminiLiveVoice(voiceName: String) {
        geminiLiveController.selectVoice(voiceName)
    }

    fun reconnectGeminiLive() {
        geminiLiveController.reconnectSession()
    }

    fun cycleGeminiLiveAudioRoute() {
        geminiLiveController.cycleAudioRoute()
    }

    fun captureVoiceScreen() {
        geminiLiveController.captureAndStreamScreen()
    }

    fun toggleVoiceLiveWatch() {
        geminiLiveController.toggleLiveWatchMode()
    }

    fun setVoicePushToTalkEnabled(enabled: Boolean) {
        geminiLiveController.setPushToTalkEnabled(enabled)
    }

    fun setVoicePttHolding(holding: Boolean) {
        geminiLiveController.setPttHolding(holding)
    }

    fun setVoicePocketModeEnabled(enabled: Boolean) {
        geminiLiveController.setPocketModeEnabled(enabled)
    }

    fun clearGeminiLiveTranscript() {
        geminiLiveController.clearTranscript()
    }

    fun setInGeminiLiveScreen(inLiveScreen: Boolean) {
        floatingDockController.setInGeminiLiveScreen(inLiveScreen)
    }

    fun updateGeminiLiveFloatDockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            configStore.updateGeminiLiveFloatDockEnabled(enabled)
        }
    }

    fun updateVoiceBehaviorPreset(preset: VoiceBehaviorPreset) {
        viewModelScope.launch {
            configStore.updateVoiceBehaviorPreset(preset)
        }
    }

    fun updateVoiceCustomInstructions(instructions: String) {
        viewModelScope.launch {
            configStore.updateVoiceCustomInstructions(instructions)
        }
    }

    fun addVoicePersonalMemory(fact: String) {
        viewModelScope.launch {
            configStore.addVoicePersonalMemory(fact)
        }
    }

    fun removeVoicePersonalMemory(fact: String) {
        viewModelScope.launch {
            configStore.removeVoicePersonalMemory(fact)
        }
    }

    fun updateVoiceLocalFastPathEnabled(enabled: Boolean) {
        viewModelScope.launch {
            configStore.updateVoiceLocalFastPathEnabled(enabled)
        }
    }

    fun updateOtpAutoCopyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            configStore.updateOtpAutoCopyEnabled(enabled)
        }
    }

    fun toggleServer() {
        if (serverMetrics.value.isRunning) {
            McpHostForegroundService.stopService(context)
        } else {
            McpHostForegroundService.startService(context)
        }
    }

    fun startTunnel() {
        viewModelScope.launch {
            val cfg = configStore.awaitLoadedConfig()
            val (providerToken, providerDomain) = when (cfg.tunnelProvider) {
                TunnelProviderType.CLOUDFLARE -> cfg.cloudflareTunnelToken to cfg.cloudflareHostname
                else -> cfg.ngrokAuthToken to cfg.ngrokCustomDomain
            }
            tunnelManager.start(
                providerType = cfg.tunnelProvider,
                port = cfg.localPort,
                authToken = providerToken,
                customDomain = providerDomain,
                mcpBearerToken = cfg.mcpBearerToken,
                poolingEnabled = cfg.ngrokPoolingEnabled
            )
        }
    }

    fun stopTunnel() {
        tunnelManager.stop()
    }

    fun clearTunnelLogs() {
        tunnelManager.clearLogs()
    }

    fun exportTunnelLogs(): String = tunnelManager.exportLogs()

    fun rotateBearerToken() {
        viewModelScope.launch {
            configStore.rotateBearerToken()
        }
    }

    fun updateExecutionTier(tier: ExecutionTier) {
        viewModelScope.launch {
            configStore.updateExecutionTier(tier)
        }
    }

    fun updateWakeLockMode(mode: WakeLockMode) {
        viewModelScope.launch {
            configStore.updateWakeLockMode(mode)
        }
    }

    fun updateActionVisualFxEnabled(enabled: Boolean) {
        if (!enabled) {
            actionFxBus.clear()
            actionFxOverlayController.detach()
        }
        viewModelScope.launch {
            configStore.updateActionVisualFxEnabled(enabled)
            if (enabled && permissionInspector.snapshot.value.overlayGranted) {
                actionFxOverlayController.attachIfPermitted()
            }
        }
    }

    fun updateDarkTheme(darkTheme: Boolean) {
        viewModelScope.launch {
            configStore.updateDarkTheme(darkTheme)
        }
    }

    fun toggleDarkTheme() {
        updateDarkTheme(!config.value.darkTheme)
    }

    fun updatePillPosition(position: PillAnchorPosition, offsetYDp: Int) {
        viewModelScope.launch {
            configStore.updatePillPosition(position, offsetYDp)
            if (permissionInspector.snapshot.value.overlayGranted && serverMetrics.value.isRunning) {
                overlayController.attachIfPermitted()
            }
        }
    }

    fun previewFx(kind: String) {
        viewModelScope.launch {
            if (permissionInspector.snapshot.value.overlayGranted) {
                actionFxOverlayController.attachIfPermitted()
            }
            val dm = context.resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(720f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(1280f)
            when (kind) {
                "tap" -> actionFxBus.emitTap(w * 0.50f, h * 0.42f)
                "swipe" -> actionFxBus.emitSwipe(
                    startX = w * 0.50f,
                    startY = h * 0.68f,
                    controlX = w * 0.55f,
                    controlY = h * 0.46f,
                    endX = w * 0.50f,
                    endY = h * 0.24f,
                    gestureDurationMs = 340L
                )
                "scan" -> actionFxBus.emitPerceptionAura(
                    listOf(
                        FxRect(w * 0.10f, h * 0.16f, w * 0.90f, h * 0.25f),
                        FxRect(w * 0.10f, h * 0.29f, w * 0.54f, h * 0.37f),
                        FxRect(w * 0.58f, h * 0.29f, w * 0.90f, h * 0.37f)
                    )
                )
                "shutter" -> actionFxBus.emitScreenshotShutter()
            }
        }
    }

    fun previewPillState(kind: String) {
        viewModelScope.launch {
            if (permissionInspector.snapshot.value.overlayGranted) {
                overlayController.attachIfPermitted()
            }
            when (kind) {
                "exec" -> {
                    activityBus.setExecuting(
                        toolName = "scroll_to",
                        summary = "Scrolling to Wi-Fi",
                        argsOneLiner = "query:Wi-Fi"
                    )
                    delay(1_150L)
                    activityBus.setDone(
                        toolName = "scroll_to",
                        summary = "Found Wi-Fi",
                        durationMs = 240L
                    )
                }
                "done" -> activityBus.setDone(
                    toolName = "click_node",
                    summary = "Clicked Allow",
                    durationMs = 145L
                )
                "error" -> activityBus.setError(
                    code = -32004,
                    message = "Blocked by Privacy Shield"
                )
                "hitl" -> {
                    val req = HitlRequest(
                        requestId = "preview-${System.currentTimeMillis()}",
                        toolName = "click_node",
                        summary = "Preview: Approve tapping 'Confirm Transfer'",
                        argsPreview = """{"text":"Confirm Transfer"}""",
                        timeoutSec = 10
                    )
                    activityBus.setAwaitingHitl(req) { decision ->
                        when (decision) {
                            com.droidmcp.agent.domain.HitlDecision.ALLOW_ONCE,
                            com.droidmcp.agent.domain.HitlDecision.ALLOW_5_MIN ->
                                activityBus.setDone("click_node", "Approved", 120L)
                            else -> activityBus.setIdle()
                        }
                    }
                }
            }
        }
    }

    fun saveServerAndTunnelSettings(
        port: Int,
        bindAllInterfaces: Boolean,
        tunnelProvider: TunnelProviderType,
        ngrokAuthToken: String,
        ngrokCustomDomain: String,
        cloudflareTunnelToken: String,
        cloudflareHostname: String,
        ngrokAutoStart: Boolean,
        hitlTimeoutSec: Int,
        rateLimitRpm: Int,
        ngrokPoolingEnabled: Boolean = false
    ) {
        viewModelScope.launch {
            val wasRunning = serverMetrics.value.isRunning
            val wasTunnelRunning = tunnelState.value is TunnelState.Online || tunnelState.value is TunnelState.Connecting
            val prevCfg = config.value
            val clampedPort = port.coerceIn(1024, 65535)
            val sanitizedNgrokDomain = SecureConfigStore.sanitizeDomainHost(ngrokCustomDomain)

            configStore.updateNetworkSettings(clampedPort, bindAllInterfaces)
            configStore.updateTunnelProvider(tunnelProvider)
            configStore.updateNgrokSettings(ngrokAuthToken, sanitizedNgrokDomain, ngrokAutoStart, ngrokPoolingEnabled)
            configStore.updateCloudflareSettings(cloudflareTunnelToken, cloudflareHostname)
            configStore.updateHitlTimeoutSec(hitlTimeoutSec)
            configStore.updateRateLimitRpm(rateLimitRpm)

            if (wasRunning) {
                if (prevCfg.localPort != clampedPort || prevCfg.bindAllInterfaces != bindAllInterfaces) {
                    mcpHttpServer.stop()
                    mcpHttpServer.start(clampedPort, bindAllInterfaces, rateLimitRpm)
                } else {
                    mcpHttpServer.updateRateLimitRpm(rateLimitRpm)
                }
            }

            val tunnelConfigChanged = prevCfg.tunnelProvider != tunnelProvider ||
                prevCfg.localPort != clampedPort ||
                prevCfg.ngrokCustomDomain != sanitizedNgrokDomain ||
                prevCfg.ngrokAuthToken != ngrokAuthToken.trim() ||
                prevCfg.ngrokPoolingEnabled != ngrokPoolingEnabled ||
                prevCfg.cloudflareTunnelToken != cloudflareTunnelToken.trim() ||
                prevCfg.cloudflareHostname != cloudflareHostname.trim()

            if (wasTunnelRunning && tunnelConfigChanged) {
                val canRestart = when (tunnelProvider) {
                    TunnelProviderType.NGROK -> ngrokAuthToken.isNotBlank()
                    TunnelProviderType.SSH_PINGGY,
                    TunnelProviderType.SSH_LOCALHOST_RUN,
                    TunnelProviderType.SSH_SERVEO,
                    TunnelProviderType.CLOUDFLARE -> true
                    TunnelProviderType.LOCALHOST_ONLY -> false
                }
                if (!canRestart) {
                    tunnelManager.stop()
                } else {
                    val (providerToken, providerDomain) = when (tunnelProvider) {
                        TunnelProviderType.CLOUDFLARE -> cloudflareTunnelToken to cloudflareHostname
                        else -> ngrokAuthToken to sanitizedNgrokDomain
                    }
                    val latestCfg = configStore.awaitLoadedConfig()
                    tunnelManager.start(
                        providerType = tunnelProvider,
                        port = clampedPort,
                        authToken = providerToken,
                        customDomain = providerDomain,
                        mcpBearerToken = latestCfg.mcpBearerToken,
                        poolingEnabled = ngrokPoolingEnabled
                    )
                }
            }
        }
    }

    fun setToolEnabled(toolName: String, enabled: Boolean) {
        viewModelScope.launch {
            policyRepository.setToolEnabled(toolName, enabled)
        }
    }

    fun setToolRequiresHitl(toolName: String, requiresHitl: Boolean) {
        viewModelScope.launch {
            policyRepository.setToolRequiresHitl(toolName, requiresHitl)
        }
    }

    fun resetToolPoliciesToDefaults() {
        viewModelScope.launch {
            policyRepository.resetToolPoliciesToDefaults(McpToolCatalog.allTools)
        }
    }

    fun requireHitlOnMutatingTools() {
        viewModelScope.launch {
            policyRepository.requireHitlOnMutatingTools(McpToolCatalog.allTools)
        }
    }

    fun addBlockedPackage(packageName: String, label: String) {
        viewModelScope.launch {
            policyRepository.addBlockedPackage(packageName, label)
        }
    }

    fun setBlockedPackageEnabled(packageName: String, enabled: Boolean) {
        viewModelScope.launch {
            policyRepository.setBlockedPackageEnabled(packageName, enabled)
        }
    }

    fun setPackagePrivacyMode(packageName: String, mode: AppPrivacyMode) {
        viewModelScope.launch {
            policyRepository.setPackagePrivacyMode(packageName, mode)
        }
    }

    fun removeBlockedPackage(packageName: String) {
        viewModelScope.launch {
            policyRepository.removeBlockedPackage(packageName)
        }
    }

    // ── Phase 5: Privacy, Panic Stop, Scoped Tokens & Live Browser Mirror ───────────────────

    fun updateAutoMaskSensitiveData(enabled: Boolean) {
        viewModelScope.launch {
            configStore.updateAutoMaskSensitiveData(enabled)
        }
    }

    fun addHitlSensitiveKeyword(keyword: String) {
        viewModelScope.launch {
            configStore.addHitlSensitiveKeyword(keyword)
        }
    }

    fun removeHitlSensitiveKeyword(keyword: String) {
        viewModelScope.launch {
            configStore.removeHitlSensitiveKeyword(keyword)
        }
    }

    fun resetHitlSensitiveKeywords() {
        viewModelScope.launch {
            configStore.resetHitlSensitiveKeywords()
        }
    }

    fun updateShakePanicStopEnabled(enabled: Boolean) {
        viewModelScope.launch {
            configStore.updateShakePanicStopEnabled(enabled)
        }
    }

    fun triggerPanicStop() {
        panicStopController.triggerPanicStop("User STOP ALL Button")
    }

    fun createScopedToken(name: String, scope: TokenScope) {
        viewModelScope.launch {
            configStore.createScopedToken(name, scope)
        }
    }

    fun revokeScopedToken(id: String) {
        viewModelScope.launch {
            configStore.revokeScopedToken(id)
        }
    }

    fun updateLiveBrowserMirrorEnabled(enabled: Boolean) {
        viewModelScope.launch {
            configStore.updateLiveBrowserMirrorEnabled(enabled)
        }
    }

    // ── Recorded Macros ("Teach by Example") ────────────────────────────────────────────────

    fun startMacroRecording() {
        macroRecorder.startRecording()
    }

    fun cancelMacroRecording() {
        macroRecorder.cancelRecording()
    }

    fun stopAndSaveMacro(name: String, description: String) {
        val captured = macroRecorder.stopRecording()
        if (captured.isEmpty() || name.isBlank()) return
        viewModelScope.launch {
            runCatching {
                macroRepository.saveMacro(name = name, description = description, steps = captured)
            }
        }
    }

    fun deleteMacro(id: Long) {
        viewModelScope.launch {
            macroRepository.deleteMacro(id)
        }
    }

    fun runMacro(name: String) {
        val argsJson = buildJsonObject { put("name", name) }.toString()
        runToolTest("run_macro", argsJson)
    }

    fun runToolTest(toolName: String, rawArgsJson: String) {
        viewModelScope.launch {
            _toolTestState.value = ToolTestState(running = true, lastToolName = toolName)
            val parsedArgs: JsonObject = runCatching {
                val trimmed = rawArgsJson.trim().ifBlank { "{}" }
                prettyJson.parseToJsonElement(trimmed).jsonObject
            }.getOrElse { err ->
                _toolTestState.value = ToolTestState(
                    running = false,
                    lastToolName = toolName,
                    output = "Invalid JSON arguments: ${err.message}",
                    isError = true
                )
                return@launch
            }

            val start = SystemClock.elapsedRealtime()
            val outcome = withContext(Dispatchers.IO) {
                accessControlEngine.evaluateAndExecute(
                    toolName = toolName,
                    args = parsedArgs,
                    clientIp = "127.0.0.1 (In-App Inspector)",
                    method = "tools/call"
                )
            }
            val elapsed = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)

            outcome.fold(
                onSuccess = { exec ->
                    val firstImage = exec.content.firstOrNull { it.type == "image" && !it.data.isNullOrBlank() }
                    val text = exec.content.joinToString("\n\n") { item ->
                        if (item.type == "image") {
                            "[IMAGE ${item.mimeType} • ${(item.data?.length ?: 0) / 1024} KB base64]"
                        } else {
                            item.text.orEmpty()
                        }
                    }
                    _toolTestState.value = ToolTestState(
                        running = false,
                        lastToolName = toolName,
                        output = text,
                        isError = exec.isError,
                        durationMs = elapsed,
                        imageBase64 = firstImage?.data,
                        imageMimeType = firstImage?.mimeType
                    )
                },
                onFailure = { err ->
                    _toolTestState.value = ToolTestState(
                        running = false,
                        lastToolName = toolName,
                        output = err.message ?: "Blocked by Access Control",
                        isError = true,
                        durationMs = elapsed
                    )
                }
            )
        }
    }

    fun clearToolTestState() {
        _toolTestState.value = ToolTestState()
    }

    fun clearTrafficStream() {
        trafficBus.clear()
    }

    fun runSurvivalDiagnostic() {
        viewModelScope.launch {
            _runningDiagnostic.value = true
            val result = withContext(Dispatchers.IO) {
                val cfg = config.value
                val start = SystemClock.elapsedRealtime()
                val healthOk = WatchdogWorker.pingLocalHealth(okHttpClient, cfg.localPort)
                val latency = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L)
                if (cfg.serviceDesiredRunning) {
                    WatchdogWorker.schedulePeriodic(context)
                }
                val watchdogScheduled = WatchdogWorker.isScheduled(context)
                val batteryExempt = permissionInspector.isBatteryOptimizationIgnored()
                val wakeHeld = McpHostForegroundService.isWakeLockHeld

                val msg = when {
                    healthOk && batteryExempt && watchdogScheduled ->
                        "All survival shields verified. Loopback /health responded in ${latency}ms with Watchdog active."
                    healthOk ->
                        "Server responded in ${latency}ms. Whitelist battery optimization for Doze immunity."
                    else ->
                        "Loopback /health unreachable on :${cfg.localPort}. Turn on the MCP Server on Dashboard first."
                }
                SurvivalDiagnosticResult(
                    healthEndpointOk = healthOk,
                    healthLatencyMs = latency,
                    watchdogScheduled = watchdogScheduled,
                    wakeLockActive = wakeHeld,
                    batteryExempt = batteryExempt,
                    message = msg
                )
            }
            _diagnosticResult.value = result
            _runningDiagnostic.value = false
        }
    }

    fun clearAuditLogs() {
        viewModelScope.launch {
            auditRepository.clearAll()
        }
    }

    suspend fun exportAuditLogsToFile(extension: String): Pair<File, String> = withContext(Dispatchers.IO) {
        val cleanExt = if (extension.equals("csv", ignoreCase = true)) "csv" else "json"
        val content = if (cleanExt == "csv") {
            auditRepository.exportAsCsv()
        } else {
            auditRepository.exportAsJson()
        }
        val exportDir = File(context.cacheDir, "audit_exports").apply { mkdirs() }
        val file = File(exportDir, "droidmcp_audit_${System.currentTimeMillis()}.$cleanExt")
        file.writeText(content, Charsets.UTF_8)
        file to content
    }

    fun activeEndpointBase(): String {
        val cfg = config.value
        val onlineTunnel = tunnelState.value as? TunnelState.Online
        return onlineTunnel?.publicUrl
            ?: if (cfg.bindAllInterfaces) "http://${_localLanIp.value}:${cfg.localPort}"
            else "http://127.0.0.1:${cfg.localPort}"
    }

    fun buildMcpClientConfigJson(preset: McpClientPreset = McpClientPreset.OPENCODE): String {
        val cfg = config.value
        return McpClientPresets.buildConfigJson(
            preset = preset,
            endpointBase = activeEndpointBase(),
            bearerToken = cfg.mcpBearerToken
        )
    }

    fun buildQrPairingPayload(includeToken: Boolean = false): String {
        val cfg = config.value
        return McpClientPresets.buildQrPairingPayload(
            endpointBase = activeEndpointBase(),
            bearerToken = cfg.mcpBearerToken,
            includeToken = includeToken
        )
    }

    private fun resolveNetworkAddresses(): Pair<String, String?> {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1" to null
            var lanIp: String? = null
            var tailscaleIp: String? = null
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        if (isTailscaleCgnatIp(host)) {
                            if (tailscaleIp == null) tailscaleIp = host
                        } else if (lanIp == null) {
                            lanIp = host
                        }
                    }
                }
            }
            (lanIp ?: tailscaleIp ?: "127.0.0.1") to tailscaleIp
        }.getOrDefault("127.0.0.1" to null)
    }

    companion object {
        /**
         * Detects Tailscale IPv4 addresses in the RFC 6598 CGNAT range (`100.64.0.0/10`,
         * i.e. `100.64.0.0` through `100.127.255.255`).
         */
        fun isTailscaleCgnatIp(ipv4: String): Boolean {
            val parts = ipv4.trim().split('.')
            if (parts.size != 4) return false
            val first = parts[0].toIntOrNull() ?: return false
            val second = parts[1].toIntOrNull() ?: return false
            val third = parts[2].toIntOrNull() ?: return false
            val fourth = parts[3].toIntOrNull() ?: return false
            return first == 100 &&
                second in 64..127 &&
                third in 0..255 &&
                fourth in 0..255
        }
    }
}
