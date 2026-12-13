package com.droidmcp.agent.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.droidmcp.agent.accessibility.McpAccessibilityService
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.data.db.PolicyRepository
import com.droidmcp.agent.mcp.McpPromptCatalog
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.security.AccessControlEngine
import com.droidmcp.agent.security.JsonRpcErrorException
import com.droidmcp.agent.service.McpHostForegroundService
import com.droidmcp.agent.service.SensitiveOverlayGuard
import com.droidmcp.agent.service.VoiceControlTileService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Native Gemini Live (`BidiGenerateContent`) session controller that streams real-time voice/text
 * to Gemini and bridges `toolCall.functionCalls[]` directly into DroidMCP's local
 * [AccessControlEngine] (honoring ACLs, Execution Tier, Privacy Shield, HITL approval pill,
 * Action Visual FX, and Audit logs — zero tunnel or laptop required).
 */
@Singleton
class GeminiLiveSessionController @Inject constructor(
    @ApplicationContext private val context: Context,
    baseOkHttpClient: OkHttpClient,
    private val configStore: SecureConfigStore,
    private val policyRepository: PolicyRepository,
    private val accessControlEngine: AccessControlEngine,
    private val modelFetcher: GeminiModelFetcher,
    private val audioEngine: GeminiLiveAudioEngine,
    private val sensitiveOverlayGuard: SensitiveOverlayGuard
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val wsClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _uiState = MutableStateFlow(
        GeminiLiveUiState(
            micPermissionGranted = audioEngine.hasRecordAudioPermission(),
            enabledToolsCount = McpToolCatalog.allTools.size
        )
    )
    val uiState: StateFlow<GeminiLiveUiState> = _uiState.asStateFlow()

    private val _audioLevels = MutableStateFlow(AudioLevelSnapshot())
    val audioLevels: StateFlow<AudioLevelSnapshot> = _audioLevels.asStateFlow()

    private fun updateInputAudioLevel(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        _audioLevels.update { cur ->
            if (kotlin.math.abs(cur.inputLevel - clamped) < 0.004f) cur else cur.copy(inputLevel = clamped)
        }
    }

    private fun updateOutputAudioLevel(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        _audioLevels.update { cur ->
            if (kotlin.math.abs(cur.outputLevel - clamped) < 0.004f) cur else cur.copy(outputLevel = clamped)
        }
    }

    private fun resetAudioLevels() {
        val cur = _audioLevels.value
        if (cur.inputLevel != 0f || cur.outputLevel != 0f) {
            _audioLevels.value = AudioLevelSnapshot()
        }
    }

    private val sessionGeneration = AtomicLong(0L)
    private val setupAcknowledged = AtomicBoolean(false)
    private val userInitiatedStop = AtomicBoolean(false)
    private var activeWebSocket: WebSocket? = null
    private var activeApiKey: String = ""
    private var speakingDecayJob: Job? = null
    private var reconnectJob: Job? = null
    private var liveWatchJob: Job? = null
    private var pocketWakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var latestResumptionHandle: String? = null
    @Volatile
    private var sessionResumable: Boolean = false
    @Volatile
    private var reconnectAttempts: Int = 0
    @Volatile
    private var lastConnectWasResume: Boolean = false

    private val inFlightToolJobs = ConcurrentHashMap<String, Job>()

    init {
        scope.launch {
            configStore.config.collect { cfg ->
                com.droidmcp.agent.service.McpNotificationListenerService.otpAutoCopyEnabled = cfg.otpAutoCopyEnabled
                _uiState.update { state ->
                    val effectiveModel = cfg.geminiLiveModel.ifBlank { state.selectedModelId }
                    val effectiveVoice = cfg.geminiLiveVoiceName.ifBlank { GeminiLiveProtocol.DEFAULT_VOICE_NAME }
                    state.copy(
                        selectedModelId = effectiveModel,
                        selectedVoiceName = effectiveVoice,
                        pushToTalkEnabled = cfg.voicePushToTalkEnabled,
                        pocketModeEnabled = cfg.voicePocketModeEnabled
                    )
                }
                if (_uiState.value.isConnected) {
                    if (cfg.voicePocketModeEnabled) acquirePocketWakeLock() else releasePocketWakeLock()
                }
            }
        }
        scope.launch {
            policyRepository.enabledToolCount.collect { count ->
                _uiState.update { it.copy(enabledToolsCount = if (count > 0) count else McpToolCatalog.allTools.size) }
            }
        }
        scope.launch {
            audioEngine.audioRoute.collect { route ->
                _uiState.update { it.copy(audioRoute = route) }
            }
        }
        scope.launch {
            audioEngine.bluetoothAvailable.collect { btAvail ->
                _uiState.update { it.copy(bluetoothAvailable = btAvail) }
            }
        }
    }

    fun refreshMicPermission() {
        val granted = audioEngine.hasRecordAudioPermission()
        _uiState.update { it.copy(micPermissionGranted = granted) }
        // If already connected and unmuted and user just granted mic permission, start streaming mic
        val s = _uiState.value
        if (granted && s.isConnected && !s.micMuted && !s.isPaused && setupAcknowledged.get()) {
            startMicCaptureIfAllowed()
        }
    }

    fun saveApiKeyAndFetchModels(apiKey: String) {
        val cleanKey = apiKey.trim()
        scope.launch {
            configStore.updateGeminiApiKey(cleanKey)
            if (cleanKey.isNotBlank()) {
                fetchModels(cleanKey)
            } else {
                _uiState.update {
                    it.copy(availableModels = emptyList(), modelsError = null, fetchingModels = false)
                }
            }
        }
    }

    fun fetchModels(explicitApiKey: String? = null) {
        scope.launch {
            val key = (explicitApiKey ?: configStore.awaitLoadedConfig().geminiApiKey).trim()
            if (key.isBlank()) {
                _uiState.update {
                    it.copy(fetchingModels = false, modelsError = "Paste your free Gemini API key first.")
                }
                return@launch
            }
            _uiState.update { it.copy(fetchingModels = true, modelsError = null) }
            val result = modelFetcher.fetchLiveModels(key)
            result.fold(
                onSuccess = { models ->
                    val currentSelected = configStore.config.value.geminiLiveModel.ifBlank { _uiState.value.selectedModelId }
                    val bestModel = models.firstOrNull { it.id == currentSelected }?.id
                        ?: models.firstOrNull()?.id.orEmpty()
                    if (bestModel.isNotBlank()) {
                        configStore.updateGeminiLiveModel(bestModel)
                    }
                    _uiState.update {
                        it.copy(
                            availableModels = models,
                            selectedModelId = bestModel,
                            fetchingModels = false,
                            modelsError = null
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            fetchingModels = false,
                            modelsError = err.message ?: "Unable to fetch Voice Control models."
                        )
                    }
                }
            )
        }
    }

    fun selectModel(modelId: String) {
        val clean = modelId.trim().removePrefix("models/")
        if (clean.isBlank()) return
        scope.launch {
            configStore.updateGeminiLiveModel(clean)
            _uiState.update { it.copy(selectedModelId = clean) }
        }
    }

    fun selectVoice(voiceName: String) {
        val clean = voiceName.trim().ifBlank { GeminiLiveProtocol.DEFAULT_VOICE_NAME }
        scope.launch {
            val previous = _uiState.value.selectedVoiceName
            configStore.updateGeminiLiveVoiceName(clean)
            _uiState.update { state ->
                val isActive = state.isConnected || state.status == LiveSessionStatus.CONNECTING
                state.copy(
                    selectedVoiceName = clean,
                    voiceChangedPendingReconnect = isActive && !previous.equals(clean, ignoreCase = true)
                )
            }
        }
    }

    fun reconnectSession() {
        val voiceEnabled = !_uiState.value.micMuted
        // Manual reconnect (e.g. after voice change) starts fresh setup without stale voice handle
        latestResumptionHandle = null
        sessionResumable = false
        reconnectAttempts = 0
        _uiState.update { it.copy(voiceChangedPendingReconnect = false) }
        startSession(voiceEnabled = voiceEnabled)
    }

    fun cycleAudioRoute() {
        audioEngine.cycleAudioRoute()
    }

    fun setAudioRoute(route: AudioOutputRoute) {
        audioEngine.setAudioRoute(route)
    }

    fun setPushToTalkEnabled(enabled: Boolean) {
        scope.launch {
            configStore.updateVoicePushToTalkEnabled(enabled)
        }
        _uiState.update { it.copy(pushToTalkEnabled = enabled, isPttHolding = false) }
        val s = _uiState.value
        if (s.isConnected && !s.isPaused) {
            if (enabled) {
                audioEngine.stopCapture { lvl -> updateInputAudioLevel(lvl) }
                activeWebSocket?.send(GeminiLiveProtocol.buildAudioStreamEndMessage())
            } else if (!s.micMuted && setupAcknowledged.get()) {
                startMicCaptureIfAllowed()
            }
        }
        VoiceControlTileService.requestTileSync(context)
    }

    fun setPttHolding(holding: Boolean) {
        val current = _uiState.value
        if (!current.pushToTalkEnabled || !current.isConnected || current.isPaused) {
            _uiState.update { it.copy(isPttHolding = false) }
            return
        }
        if (holding) {
            if (!audioEngine.hasRecordAudioPermission()) {
                _uiState.update {
                    it.copy(
                        micPermissionGranted = false,
                        isPttHolding = false,
                        errorMessage = "Microphone permission is required for Push-to-Talk."
                    )
                }
                return
            }
            audioEngine.flushPlayback()
            _uiState.update { it.copy(isPttHolding = true, micMuted = false, errorMessage = null) }
            startMicCaptureIfAllowed()
        } else {
            _uiState.update { it.copy(isPttHolding = false) }
            audioEngine.stopCapture { lvl -> updateInputAudioLevel(lvl) }
            activeWebSocket?.send(GeminiLiveProtocol.buildAudioStreamEndMessage())
        }
    }

    fun setPocketModeEnabled(enabled: Boolean) {
        scope.launch {
            configStore.updateVoicePocketModeEnabled(enabled)
        }
        _uiState.update { it.copy(pocketModeEnabled = enabled) }
        if (_uiState.value.isConnected) {
            if (enabled) acquirePocketWakeLock() else releasePocketWakeLock()
        }
    }

    /**
     * One-tap "See Screen": captures the active app window (zero-flicker on Android 14+) and
     * streams a resized JPEG frame via `realtimeInput.video`. Optionally sends a follow-up prompt
     * immediately (used by Instant Screen Actions: Summarize, Translate, Draft Reply, Extract Details).
     */
    fun captureAndStreamScreen(prompt: String? = null) {
        val ws = activeWebSocket
        if (ws == null || !_uiState.value.isConnected) {
            _uiState.update { it.copy(errorMessage = "Connect Voice Control first to share your screen.") }
            return
        }
        if (sensitiveOverlayGuard.isSensitiveForeground.value) {
            updateLiveCaption("Screen capture paused over protected app")
            return
        }
        scope.launch {
            updateLiveCaption(if (prompt != null) "Analyzing screen…" else "Capturing screen…")
            val jpegBytes = captureActiveWindowJpeg(maxDimension = MAX_VISION_DIMENSION_PX, quality = VISION_JPEG_QUALITY)
            if (jpegBytes == null) {
                updateLiveCaption("Enable Accessibility to share screen")
                return@launch
            }
            val sent = activeWebSocket?.send(GeminiLiveProtocol.buildRealtimeVideoMessage(jpegBytes)) == true
            if (sent) {
                _uiState.update { it.copy(visionFrameCount = it.visionFrameCount + 1) }
                if (!prompt.isNullOrBlank()) {
                    sendTextPrompt(prompt)
                } else {
                    updateLiveCaption("Shared screen with Voice Control")
                    appendTranscriptItem(
                        LiveTranscriptItem(
                            id = "sys_${UUID.randomUUID()}",
                            role = TranscriptRole.SYSTEM,
                            text = "Shared current screen frame with Voice Control."
                        )
                    )
                }
            }
        }
    }

    fun runInstantScreenAction(action: InstantScreenAction) {
        captureAndStreamScreen(prompt = action.prompt)
    }

    fun toggleLiveWatchMode() {
        setLiveWatchEnabled(!_uiState.value.liveWatchEnabled)
    }

    fun setLiveWatchEnabled(enabled: Boolean) {
        if (!enabled) {
            liveWatchJob?.cancel()
            liveWatchJob = null
            _uiState.update { it.copy(liveWatchEnabled = false) }
            VoiceControlTileService.requestTileSync(context)
            return
        }
        if (!_uiState.value.isConnected) {
            _uiState.update { it.copy(errorMessage = "Connect Voice Control before enabling Live Watch.") }
            return
        }
        _uiState.update { it.copy(liveWatchEnabled = true) }
        updateLiveCaption("Live Watch active (~0.5 FPS)")
        VoiceControlTileService.requestTileSync(context)
        startLiveWatchLoop()
    }

    private fun startLiveWatchLoop() {
        liveWatchJob?.cancel()
        liveWatchJob = scope.launch {
            val pm = runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
            while (_uiState.value.liveWatchEnabled && _uiState.value.isConnected) {
                val state = _uiState.value
                val screenOn = pm?.isInteractive ?: true
                val sensitive = sensitiveOverlayGuard.isSensitiveForeground.value
                if (screenOn && !sensitive && !state.isPaused && setupAcknowledged.get()) {
                    val jpeg = captureActiveWindowJpeg(maxDimension = LIVE_WATCH_MAX_DIM_PX, quality = LIVE_WATCH_JPEG_QUALITY)
                    if (jpeg != null) {
                        val sent = activeWebSocket?.send(GeminiLiveProtocol.buildRealtimeVideoMessage(jpeg)) == true
                        if (sent) {
                            _uiState.update { it.copy(visionFrameCount = it.visionFrameCount + 1) }
                        }
                    }
                }
                delay(LIVE_WATCH_INTERVAL_MS)
            }
        }
    }

    private suspend fun captureActiveWindowJpeg(maxDimension: Int, quality: Int): ByteArray? {
        val svc = McpAccessibilityService.instance ?: return null
        val bitmapResult: Result<Bitmap> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val winId = svc.findActiveAppWindowId()
            if (winId != null) {
                svc.captureWindowScreenshotBitmap(winId)
            } else {
                svc.captureScreenshotBitmap()
            }
        } else {
            svc.captureScreenshotBitmap()
        }
        val bmp = bitmapResult.getOrNull() ?: return null
        return withContext(Dispatchers.IO) {
            encodeBitmapToJpeg(bmp, maxDimension, quality)
        }
    }

    private fun encodeBitmapToJpeg(decoded: Bitmap, maxDimension: Int, quality: Int): ByteArray? {
        var scaled: Bitmap? = null
        return try {
            val srcW = decoded.width.coerceAtLeast(1)
            val srcH = decoded.height.coerceAtLeast(1)
            val longEdge = maxOf(srcW, srcH)
            val target = if (longEdge > maxDimension) {
                val ratio = maxDimension.toFloat() / longEdge.toFloat()
                val dstW = (srcW * ratio).toInt().coerceAtLeast(1)
                val dstH = (srcH * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, dstW, dstH, true).also { scaled = it }
            } else {
                decoded
            }
            val out = ByteArrayOutputStream()
            target.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.toByteArray()
        } catch (e: Exception) {
            Log.w(TAG, "Failed encoding screen vision bitmap: ${e.message}")
            null
        } finally {
            if (scaled != null && scaled !== decoded) {
                scaled.recycle()
            }
            decoded.recycle()
        }
    }

    @Synchronized
    private fun acquirePocketWakeLock() {
        runCatching {
            if (pocketWakeLock == null) {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                pocketWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DroidMCP::VoicePocketWakeLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (pocketWakeLock?.isHeld == false) {
                pocketWakeLock?.acquire(4 * 60 * 60 * 1000L)
            }
        }
    }

    @Synchronized
    private fun releasePocketWakeLock() {
        runCatching {
            if (pocketWakeLock?.isHeld == true) {
                pocketWakeLock?.release()
            }
        }
    }

    private fun updateLiveCaption(text: String) {
        val clean = text.trim().replace('\n', ' ').take(110)
        if (clean.isEmpty()) return
        _uiState.update {
            it.copy(
                lastCaptionLine = clean,
                lastCaptionUpdatedMs = System.currentTimeMillis()
            )
        }
    }

    fun clearTranscript() {
        _uiState.update { it.copy(transcript = emptyList()) }
    }

    fun startSession(voiceEnabled: Boolean = true) {
        userInitiatedStop.set(false)
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempts = 0
        latestResumptionHandle = null
        sessionResumable = false
        scope.launch {
            openSessionInternal(
                voiceEnabled = voiceEnabled,
                preserveMuteAndPause = false,
                resumptionHandle = null,
                isAutoResume = false
            )
        }
    }

    private suspend fun openSessionInternal(
        voiceEnabled: Boolean,
        preserveMuteAndPause: Boolean,
        resumptionHandle: String?,
        isAutoResume: Boolean
    ) {
        val cfg = configStore.awaitLoadedConfig()
        val apiKey = cfg.geminiApiKey.trim()
        if (apiKey.isBlank()) {
            _uiState.update {
                it.copy(
                    status = LiveSessionStatus.ERROR,
                    isReconnecting = false,
                    errorMessage = "Enter your Gemini API key in Voice Control Setup first."
                )
            }
            return
        }

        var modelId = cfg.geminiLiveModel.ifBlank { _uiState.value.selectedModelId }.trim()
        if (modelId.isBlank()) {
            _uiState.update { it.copy(status = LiveSessionStatus.CONNECTING, errorMessage = null, fetchingModels = true) }
            val fetched = modelFetcher.fetchLiveModels(apiKey)
            val models = fetched.getOrElse { err ->
                _uiState.update {
                    it.copy(
                        status = LiveSessionStatus.ERROR,
                        isReconnecting = false,
                        fetchingModels = false,
                        modelsError = err.message,
                        errorMessage = err.message ?: "Failed to load Voice Control models."
                    )
                }
                return
            }
            modelId = models.first().id
            configStore.updateGeminiLiveModel(modelId)
            _uiState.update {
                it.copy(availableModels = models, selectedModelId = modelId, fetchingModels = false, modelsError = null)
            }
        }

        val prevState = _uiState.value
        teardownSessionInternal(emitIdle = false, clearResumptionHandle = !isAutoResume)

        val myGen = sessionGeneration.incrementAndGet()
        activeApiKey = apiKey
        setupAcknowledged.set(false)
        lastConnectWasResume = isAutoResume

        val hasMic = audioEngine.hasRecordAudioPermission()
        val startMuted = if (preserveMuteAndPause) prevState.micMuted || !hasMic else (!voiceEnabled || !hasMic)
        val startPaused = if (preserveMuteAndPause) prevState.isPaused else false
        val voiceName = cfg.geminiLiveVoiceName.ifBlank { GeminiLiveProtocol.DEFAULT_VOICE_NAME }

        _uiState.update {
            it.copy(
                status = LiveSessionStatus.CONNECTING,
                isConnected = isAutoResume,
                isReconnecting = isAutoResume,
                micMuted = startMuted,
                isPaused = startPaused,
                micPermissionGranted = hasMic,
                selectedVoiceName = voiceName,
                voiceChangedPendingReconnect = false,
                errorMessage = null,
                activeToolName = null
            )
        }
        resetAudioLevels()

        // Ensure foreground service keeps Voice Control session alive in background across apps
        runCatching { McpHostForegroundService.startLiveSession(context) }

        policyRepository.ensureSeeded(McpToolCatalog.allTools)
        val policies = policyRepository.getAllPolicies()
        val declarations = GeminiLiveProtocol.buildFunctionDeclarations(
            allTools = McpToolCatalog.allTools,
            policies = policies
        )
        val baseInstruction = GeminiLiveProtocol.buildGeminiSystemInstruction(
            mcpInstructions = McpPromptCatalog.SERVER_INSTRUCTIONS,
            preset = cfg.voiceBehaviorPreset,
            customInstructions = cfg.voiceCustomInstructions,
            personalMemory = cfg.voicePersonalMemory
        )
        val fullInstruction = if (cfg.voicePocketModeEnabled) {
            "$baseInstruction\n\nPocket Mode is enabled: the user may be listening via earbuds with the screen off. Prefer non-screen tools (read_notifications, reply_notification, set_volume, media_control, toggle_flashlight, set_alarm_or_timer, get_device_state) whenever possible without asking to unlock."
        } else {
            baseInstruction
        }
        val setupPayload = GeminiLiveProtocol.buildSetupMessage(
            modelId = modelId,
            systemInstruction = fullInstruction,
            functionDeclarations = declarations,
            voiceName = voiceName,
            resumptionHandle = resumptionHandle
        )

        if (cfg.voicePocketModeEnabled) {
            acquirePocketWakeLock()
        }

        if (!startPaused) {
            audioEngine.activateSessionAudio(
                onPermanentFocusLoss = {
                    if (_uiState.value.isConnected && !_uiState.value.isPaused) {
                        togglePause()
                    }
                }
            )
        }
        audioEngine.setSpeakerMuted(_uiState.value.speakerMuted)
        audioEngine.startPlaybackLoop { outRms ->
            updateOutputAudioLevel(outRms)
        }

        val req = Request.Builder()
            .url(GeminiLiveProtocol.buildWebSocketUrl(apiKey))
            .build()

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (sessionGeneration.get() != myGen) {
                    webSocket.close(1000, "Superseded")
                    return
                }
                Log.i(
                    TAG,
                    "Voice Control WebSocket opened; sending setup for $modelId (${declarations.size} tools, resume=${resumptionHandle != null})"
                )
                val sent = webSocket.send(setupPayload)
                if (!sent) {
                    handleConnectionError(myGen, "Failed to transmit Voice Control setup frame.", allowAutoReconnect = true)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (sessionGeneration.get() != myGen) return
                handleIncomingJson(myGen, text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (sessionGeneration.get() != myGen) return
                handleIncomingJson(myGen, bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (sessionGeneration.get() != myGen) return
                val safeReason = GeminiLiveProtocol.redactApiKey(reason, activeApiKey)
                Log.i(TAG, "Voice Control WebSocket closing ($code): $safeReason")
                webSocket.close(1000, null)
                if (userInitiatedStop.get()) {
                    scope.launch { teardownSessionInternal(emitIdle = true, clearResumptionHandle = true) }
                } else if (code != 1000) {
                    val isPermanentClose = code == 1007 || code == 1008
                    handleConnectionError(
                        myGen = myGen,
                        message = "Voice session closed ($code): ${safeReason.ifBlank { "connection ended" }}",
                        allowAutoReconnect = !isPermanentClose
                    )
                } else if (sessionResumable && !latestResumptionHandle.isNullOrBlank()) {
                    scheduleTransparentReconnect(myGen, reason = "Session refreshed")
                } else {
                    scope.launch { teardownSessionInternal(emitIdle = true, clearResumptionHandle = true) }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (sessionGeneration.get() != myGen) return
                if (userInitiatedStop.get()) return
                val httpCode = response?.code
                val raw = t.message.orEmpty().ifBlank { "WebSocket connection failed" }
                val safe = GeminiLiveProtocol.redactApiKey(raw, activeApiKey)
                val isPermanentHttp = httpCode == 400 || httpCode == 401 || httpCode == 403
                val friendly = when (httpCode) {
                    400, 401, 403 -> "API key or model rejected ($httpCode): $safe"
                    429 -> "Voice Control quota/rate limit reached (429)."
                    else -> "Voice Control connection error${httpCode?.let { " (HTTP $it)" }.orEmpty()}: $safe"
                }
                Log.w(TAG, friendly)
                handleConnectionError(myGen, friendly, allowAutoReconnect = !isPermanentHttp)
            }
        }

        activeWebSocket = wsClient.newWebSocket(req, listener)
    }

    fun stopSession() {
        userInitiatedStop.set(true)
        reconnectJob?.cancel()
        reconnectJob = null
        scope.launch {
            teardownSessionInternal(emitIdle = true, clearResumptionHandle = true)
        }
    }

    fun toggleMicMute() {
        val current = _uiState.value
        val nextMuted = !current.micMuted
        if (!nextMuted && !audioEngine.hasRecordAudioPermission()) {
            _uiState.update {
                it.copy(
                    micPermissionGranted = false,
                    errorMessage = "Microphone permission is required for live voice. You can still type prompts below."
                )
            }
            return
        }
        _uiState.update { it.copy(micMuted = nextMuted, isPaused = false, errorMessage = null) }
        if (!current.isConnected) return
        if (nextMuted) {
            audioEngine.stopCapture { lvl -> updateInputAudioLevel(lvl) }
            activeWebSocket?.send(GeminiLiveProtocol.buildAudioStreamEndMessage())
        } else {
            startMicCaptureIfAllowed()
        }
    }

    fun togglePause() {
        val current = _uiState.value
        if (!current.isConnected) return
        val nextPaused = !current.isPaused
        if (nextPaused) {
            audioEngine.stopCapture { lvl -> updateInputAudioLevel(lvl) }
            audioEngine.flushPlayback()
            audioEngine.releaseSessionAudio()
            activeWebSocket?.send(GeminiLiveProtocol.buildAudioStreamEndMessage())
            resetAudioLevels()
            _uiState.update {
                it.copy(
                    isPaused = true,
                    status = LiveSessionStatus.PAUSED
                )
            }
        } else {
            audioEngine.activateSessionAudio(
                onPermanentFocusLoss = {
                    if (_uiState.value.isConnected && !_uiState.value.isPaused) {
                        togglePause()
                    }
                }
            )
            _uiState.update { it.copy(isPaused = false, status = LiveSessionStatus.LISTENING) }
            if (!current.micMuted && audioEngine.hasRecordAudioPermission()) {
                startMicCaptureIfAllowed()
            }
        }
    }

    fun toggleSpeakerMute() {
        val nextMuted = !_uiState.value.speakerMuted
        audioEngine.setSpeakerMuted(nextMuted)
        if (nextMuted) updateOutputAudioLevel(0f)
        _uiState.update { it.copy(speakerMuted = nextMuted) }
    }

    fun interruptPlayback() {
        audioEngine.flushPlayback()
        updateOutputAudioLevel(0f)
        _uiState.update {
            it.copy(
                status = if (it.isConnected && !it.isPaused) LiveSessionStatus.LISTENING else it.status
            )
        }
    }

    fun sendTextPrompt(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        // Hybrid Local Command Fast-Path: execute unambiguous instant commands locally in <50ms
        val cfg = configStore.config.value
        if (cfg.voiceLocalFastPathEnabled) {
            val installedApps = queryLaunchableAppPairs()
            val fastCmd = LocalVoiceCommandMatcher.match(clean, installedApps)
            if (fastCmd != null) {
                executeLocalFastPathCommand(clean, fastCmd)
                return
            }
        }

        val ws = activeWebSocket
        if (ws == null || !_uiState.value.isConnected) {
            _uiState.update { it.copy(errorMessage = "Connect Voice Control first before sending a message.") }
            return
        }
        // Flush any ongoing speech so text turn feels responsive
        audioEngine.flushPlayback()
        appendTranscriptItem(
            LiveTranscriptItem(
                id = "user_${UUID.randomUUID()}",
                role = TranscriptRole.USER,
                text = clean,
                isPartial = false
            )
        )
        ws.send(GeminiLiveProtocol.buildTextTurnMessage(clean, _uiState.value.selectedModelId))
    }

    private fun executeLocalFastPathCommand(utterance: String, cmd: LocalFastPathCommand) {
        audioEngine.flushPlayback()
        appendTranscriptItem(
            LiveTranscriptItem(
                id = "user_${UUID.randomUUID()}",
                role = TranscriptRole.USER,
                text = utterance,
                isPartial = false
            )
        )
        val toolCardId = "local_${UUID.randomUUID()}"
        appendTranscriptItem(
            LiveTranscriptItem(
                id = toolCardId,
                role = TranscriptRole.TOOL,
                text = "Local fast-path • ${cmd.caption}",
                toolName = cmd.toolName,
                toolPhase = ToolCallPhase.RUNNING
            )
        )
        updateLiveCaption("⚡ ${cmd.caption}")
        scope.launch {
            val startedMs = System.currentTimeMillis()
            val result = accessControlEngine.evaluateAndExecute(
                toolName = cmd.toolName,
                args = cmd.args,
                clientIp = "voice-local-fast-path",
                method = "live/localFastPath"
            )
            val durationMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
            val (isOk, summary) = result.fold(
                onSuccess = { exec ->
                    (!exec.isError) to exec.summary.ifBlank { cmd.confirmationText }
                },
                onFailure = { err ->
                    false to (err.message ?: "Blocked by Access Control")
                }
            )
            updateToolTranscriptItem(
                itemId = toolCardId,
                phase = if (isOk) ToolCallPhase.SUCCEEDED else ToolCallPhase.FAILED,
                durationMs = durationMs,
                summary = summary
            )
            appendTranscriptItem(
                LiveTranscriptItem(
                    id = "asst_${UUID.randomUUID()}",
                    role = TranscriptRole.ASSISTANT,
                    text = if (isOk) "⚡ ${cmd.confirmationText} (${durationMs}ms)" else summary,
                    isPartial = false
                )
            )
            updateLiveCaption(if (isOk) "⚡ ${cmd.caption}" else summary)
        }
    }

    private fun queryLaunchableAppPairs(): List<Pair<String, String>> = runCatching {
        val pm = context.packageManager
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        }
        pm.queryIntentActivities(intent, 0).mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val label = ri.loadLabel(pm).toString().trim().takeIf { it.isNotBlank() } ?: pkg
            label to pkg
        }
    }.getOrDefault(emptyList())

    private fun startMicCaptureIfAllowed() {
        if (!audioEngine.hasRecordAudioPermission()) return
        val started = audioEngine.startCapture(
            onAudioFrame = { pcm ->
                val state = _uiState.value
                val pttAllows = !state.pushToTalkEnabled || state.isPttHolding
                if (setupAcknowledged.get() && !state.micMuted && !state.isPaused && pttAllows) {
                    activeWebSocket?.send(GeminiLiveProtocol.buildRealtimeAudioMessage(pcm))
                }
            },
            onInputLevel = { lvl ->
                updateInputAudioLevel(lvl)
            }
        )
        if (!started) {
            _uiState.update { it.copy(micMuted = true) }
        }
    }

    private fun handleIncomingJson(myGen: Long, rawJson: String) {
        val events = GeminiLiveProtocol.parseServerEvents(rawJson)
        for (event in events) {
            if (sessionGeneration.get() != myGen) return
            when (event) {
                GeminiLiveServerEvent.SetupComplete -> {
                    setupAcknowledged.set(true)
                    reconnectAttempts = 0
                    val wasResume = lastConnectWasResume
                    val now = System.currentTimeMillis()
                    _uiState.update {
                        it.copy(
                            isConnected = true,
                            isReconnecting = false,
                            status = if (it.isPaused) LiveSessionStatus.PAUSED else LiveSessionStatus.LISTENING,
                            sessionStartedAtMs = if (wasResume && it.sessionStartedAtMs > 0L) it.sessionStartedAtMs else now,
                            errorMessage = null
                        )
                    }
                    if (!wasResume) {
                        appendTranscriptItem(
                            LiveTranscriptItem(
                                id = "sys_${UUID.randomUUID()}",
                                role = TranscriptRole.SYSTEM,
                                text = "Voice Control ready • ${_uiState.value.selectedVoiceName} • ${_uiState.value.enabledToolsCount} MCP tools armed"
                            )
                        )
                    }
                    if (!_uiState.value.micMuted && !_uiState.value.isPaused && !_uiState.value.pushToTalkEnabled) {
                        startMicCaptureIfAllowed()
                    }
                    VoiceControlTileService.requestTileSync(context)
                }

                is GeminiLiveServerEvent.SessionResumptionUpdate -> {
                    if (!event.newHandle.isNullOrBlank()) {
                        latestResumptionHandle = event.newHandle
                    }
                    sessionResumable = event.resumable
                }

                is GeminiLiveServerEvent.AudioChunk -> {
                    if (!_uiState.value.isPaused) {
                        audioEngine.enqueuePlayback(event.pcm24kBytes)
                        if (inFlightToolJobs.isEmpty()) {
                            _uiState.update { it.copy(status = LiveSessionStatus.SPEAKING) }
                            scheduleSpeakingDecay(myGen)
                        }
                    }
                }

                is GeminiLiveServerEvent.InputTranscript -> {
                    appendOrMergePartialTranscript(TranscriptRole.USER, event.text)
                }

                is GeminiLiveServerEvent.OutputTranscript -> {
                    appendOrMergePartialTranscript(TranscriptRole.ASSISTANT, event.text)
                    val latest = _uiState.value.transcript.lastOrNull()?.text.orEmpty()
                    if (latest.isNotBlank()) updateLiveCaption(latest)
                }

                is GeminiLiveServerEvent.ModelText -> {
                    appendOrMergePartialTranscript(TranscriptRole.ASSISTANT, event.text)
                    val latest = _uiState.value.transcript.lastOrNull()?.text.orEmpty()
                    if (latest.isNotBlank()) updateLiveCaption(latest)
                }

                GeminiLiveServerEvent.Interrupted -> {
                    audioEngine.flushPlayback()
                    finalizePartials()
                    updateOutputAudioLevel(0f)
                    _uiState.update {
                        it.copy(
                            status = if (it.isPaused) LiveSessionStatus.PAUSED else LiveSessionStatus.LISTENING
                        )
                    }
                }

                GeminiLiveServerEvent.TurnComplete -> {
                    finalizePartials()
                    if (inFlightToolJobs.isEmpty()) {
                        updateOutputAudioLevel(0f)
                        _uiState.update {
                            it.copy(
                                status = if (it.isPaused) LiveSessionStatus.PAUSED else LiveSessionStatus.LISTENING
                            )
                        }
                    }
                }

                is GeminiLiveServerEvent.ToolCall -> {
                    finalizePartials()
                    executeToolCalls(myGen, event.calls)
                }

                is GeminiLiveServerEvent.ToolCallCancellation -> {
                    cancelToolCalls(event.ids)
                }

                is GeminiLiveServerEvent.GoAway -> {
                    Log.i(TAG, "Received goAway (${event.timeLeft}); scheduling seamless session resumption")
                    if (!userInitiatedStop.get()) {
                        scheduleTransparentReconnect(myGen, reason = "Server goAway (${event.timeLeft ?: "now"})")
                    }
                }

                is GeminiLiveServerEvent.ServerError -> {
                    val safe = GeminiLiveProtocol.redactApiKey(event.message, activeApiKey)
                    handleConnectionError(myGen, "Voice Control error: $safe", allowAutoReconnect = false)
                }

                GeminiLiveServerEvent.Ignored -> Unit
            }
        }
    }

    private fun executeToolCalls(myGen: Long, calls: List<GeminiFunctionCall>) {
        for (call in calls) {
            val itemId = "tool_${call.id}"
            appendTranscriptItem(
                LiveTranscriptItem(
                    id = itemId,
                    role = TranscriptRole.TOOL,
                    text = "Running ${call.name}…",
                    toolName = call.name,
                    toolPhase = ToolCallPhase.RUNNING
                )
            )
            _uiState.update {
                it.copy(
                    status = LiveSessionStatus.EXECUTING_TOOL,
                    activeToolName = call.name
                )
            }
            updateLiveCaption(formatFriendlyToolAction(call.name, call.args))

            val job = scope.launch {
                val startedMs = System.currentTimeMillis()
                try {
                    val toolSpec = McpToolCatalog.find(call.name)
                    val normalizedArgs = GeminiLiveProtocol.normalizeToolCallArgs(call.args, toolSpec?.inputSchema)
                    val result = accessControlEngine.evaluateAndExecute(
                        toolName = call.name,
                        args = normalizedArgs,
                        clientIp = "gemini-live-local",
                        method = "live/toolCall"
                    )
                    val elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
                    if (sessionGeneration.get() != myGen) return@launch

                    val responseJson = result.fold(
                        onSuccess = { exec ->
                            // Real Screenshot Vision: transcode any returned image to <=1024px JPEG
                            // and stream via realtimeInput.video RIGHT BEFORE toolResponse so the
                            // model inspects the actual screen visually instead of receiving a dummy string.
                            var streamedVisionInfo: String? = null
                            val imageItem = exec.content.firstOrNull {
                                it.type == "image" && !it.data.isNullOrBlank()
                            }
                            if (imageItem != null && !exec.isError) {
                                val transcoded = withContext(Dispatchers.IO) {
                                    transcodeImageToVisionJpeg(imageItem.data.orEmpty())
                                }
                                if (transcoded != null && sessionGeneration.get() == myGen) {
                                    val (jpegBytes, outW, outH) = transcoded
                                    val sentVideo = activeWebSocket?.send(
                                        GeminiLiveProtocol.buildRealtimeVideoMessage(jpegBytes)
                                    ) == true
                                    if (sentVideo) {
                                        streamedVisionInfo =
                                            "Screenshot captured and streamed via visual input (${outW}x${outH} JPEG). Inspect the latest visual frame."
                                    }
                                }
                            }

                            val textSummary = exec.content
                                .mapNotNull { item ->
                                    when {
                                        !item.text.isNullOrBlank() -> item.text
                                        item.type == "image" -> streamedVisionInfo
                                            ?: "[Image captured (${item.mimeType ?: "image/webp"})]"
                                        else -> null
                                    }
                                }
                                .joinToString("\n")
                                .ifBlank { streamedVisionInfo ?: "OK" }
                                .take(6_000)

                            updateToolTranscriptItem(
                                itemId = itemId,
                                phase = if (exec.isError) ToolCallPhase.FAILED else ToolCallPhase.SUCCEEDED,
                                durationMs = elapsedMs,
                                summary = if (streamedVisionInfo != null) {
                                    "Streamed screenshot to vision"
                                } else {
                                    textSummary.lineSequence().firstOrNull()?.take(110).orEmpty().ifBlank { "Completed" }
                                }
                            )

                            buildJsonObject {
                                put("ok", !exec.isError)
                                if (streamedVisionInfo != null) {
                                    put("visualFrameStreamed", true)
                                }
                                put("result", textSummary)
                            }
                        },
                        onFailure = { err ->
                            val code = (err as? JsonRpcErrorException)?.code
                            val msg = err.message ?: "Tool execution failed"
                            updateToolTranscriptItem(
                                itemId = itemId,
                                phase = ToolCallPhase.FAILED,
                                durationMs = elapsedMs,
                                summary = msg.take(110)
                            )
                            buildJsonObject {
                                put("ok", false)
                                if (code != null) put("errorCode", code)
                                put("error", msg)
                            }
                        }
                    )

                    val frame = GeminiLiveProtocol.buildToolResponseMessage(
                        listOf(GeminiToolResponseItem(id = call.id, name = call.name, response = responseJson))
                    )
                    activeWebSocket?.send(frame)
                } catch (_: CancellationException) {
                    updateToolTranscriptItem(
                        itemId = itemId,
                        phase = ToolCallPhase.CANCELLED,
                        durationMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L),
                        summary = "Cancelled by user interruption"
                    )
                } finally {
                    inFlightToolJobs.remove(call.id)
                    if (sessionGeneration.get() == myGen && inFlightToolJobs.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                activeToolName = null,
                                status = when {
                                    !it.isConnected -> it.status
                                    it.isPaused -> LiveSessionStatus.PAUSED
                                    else -> LiveSessionStatus.LISTENING
                                }
                            )
                        }
                    }
                }
            }
            inFlightToolJobs[call.id] = job
        }
    }

    private fun cancelToolCalls(ids: List<String>) {
        ids.forEach { id ->
            inFlightToolJobs.remove(id)?.cancel()
            updateToolTranscriptItem(
                itemId = "tool_$id",
                phase = ToolCallPhase.CANCELLED,
                durationMs = null,
                summary = "Cancelled"
            )
        }
        if (inFlightToolJobs.isEmpty()) {
            _uiState.update {
                it.copy(
                    activeToolName = null,
                    status = if (it.isConnected && !it.isPaused) LiveSessionStatus.LISTENING else it.status
                )
            }
        }
    }

    private fun scheduleSpeakingDecay(myGen: Long) {
        speakingDecayJob?.cancel()
        speakingDecayJob = scope.launch {
            delay(1_100L)
            if (sessionGeneration.get() == myGen && _uiState.value.status == LiveSessionStatus.SPEAKING) {
                updateOutputAudioLevel(0f)
                _uiState.update {
                    it.copy(
                        status = if (it.isPaused) LiveSessionStatus.PAUSED else LiveSessionStatus.LISTENING
                    )
                }
            }
        }
    }

    private fun scheduleTransparentReconnect(myGen: Long, reason: String) {
        if (userInitiatedStop.get() || sessionGeneration.get() != myGen) return
        if (reconnectJob?.isActive == true) return
        val attempt = reconnectAttempts
        if (attempt >= MAX_AUTO_RECONNECT_ATTEMPTS) {
            handleConnectionError(myGen, "Unable to resume Voice Control after $attempt attempts.", allowAutoReconnect = false)
            return
        }
        reconnectAttempts = attempt + 1
        val backoffMs = RECONNECT_BACKOFF_MS.getOrElse(attempt) { RECONNECT_BACKOFF_MS.last() }
        val resumeHandle = latestResumptionHandle
        Log.i(TAG, "Auto-reconnecting Voice Control in ${backoffMs}ms (attempt=${attempt + 1}, hasHandle=${!resumeHandle.isNullOrBlank()}, reason=$reason)")
        _uiState.update {
            it.copy(
                isReconnecting = true,
                status = LiveSessionStatus.CONNECTING,
                errorMessage = null
            )
        }
        reconnectJob = scope.launch {
            delay(backoffMs)
            if (userInitiatedStop.get()) return@launch
            openSessionInternal(
                voiceEnabled = !_uiState.value.micMuted,
                preserveMuteAndPause = true,
                resumptionHandle = resumeHandle,
                isAutoResume = true
            )
        }
    }

    private fun handleConnectionError(
        myGen: Long,
        message: String,
        allowAutoReconnect: Boolean = false
    ) {
        scope.launch {
            if (sessionGeneration.get() != myGen) return@launch
            if (allowAutoReconnect && !userInitiatedStop.get() && reconnectAttempts < MAX_AUTO_RECONNECT_ATTEMPTS) {
                scheduleTransparentReconnect(myGen, reason = message)
                return@launch
            }
            teardownSessionInternal(emitIdle = false, clearResumptionHandle = true)
            _uiState.update {
                it.copy(
                    status = LiveSessionStatus.ERROR,
                    isConnected = false,
                    isReconnecting = false,
                    errorMessage = message,
                    activeToolName = null
                )
            }
            appendTranscriptItem(
                LiveTranscriptItem(
                    id = "err_${UUID.randomUUID()}",
                    role = TranscriptRole.SYSTEM,
                    text = message
                )
            )
        }
    }

    private fun teardownSessionInternal(
        emitIdle: Boolean,
        clearResumptionHandle: Boolean = true
    ) {
        sessionGeneration.incrementAndGet()
        setupAcknowledged.set(false)
        speakingDecayJob?.cancel()
        speakingDecayJob = null
        liveWatchJob?.cancel()
        liveWatchJob = null
        releasePocketWakeLock()

        if (clearResumptionHandle) {
            latestResumptionHandle = null
            sessionResumable = false
        }

        inFlightToolJobs.values.forEach { it.cancel() }
        inFlightToolJobs.clear()

        val ws = activeWebSocket
        activeWebSocket = null
        runCatching { ws?.close(1000, "Voice Control session ended") }

        audioEngine.stopAll(
            onInputLevel = { lvl -> updateInputAudioLevel(lvl) },
            onOutputLevel = { lvl -> updateOutputAudioLevel(lvl) }
        )
        resetAudioLevels()

        finalizePartials()
        if (emitIdle) {
            _uiState.update {
                it.copy(
                    status = LiveSessionStatus.IDLE,
                    isConnected = false,
                    isReconnecting = false,
                    isPaused = false,
                    liveWatchEnabled = false,
                    isPttHolding = false,
                    voiceChangedPendingReconnect = false,
                    activeToolName = null,
                    sessionStartedAtMs = 0L
                )
            }
            VoiceControlTileService.requestTileSync(context)
        }
    }

    /**
     * Decodes a base64 WebP/PNG/JPEG screenshot, scales proportionally so its long edge is
     * `<= MAX_VISION_DIMENSION_PX` (1024px), and compresses to JPEG (~80% quality) for
     * low-latency `realtimeInput.video` streaming.
     */
    private fun transcodeImageToVisionJpeg(base64Data: String): Triple<ByteArray, Int, Int>? {
        return runCatching {
            val rawBytes = Base64.getDecoder().decode(base64Data.trim())
            if (rawBytes.isEmpty()) return null
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
            var scaled: Bitmap? = null
            try {
                val srcW = decoded.width.coerceAtLeast(1)
                val srcH = decoded.height.coerceAtLeast(1)
                val longEdge = maxOf(srcW, srcH)
                val targetBitmap = if (longEdge > MAX_VISION_DIMENSION_PX) {
                    val ratio = MAX_VISION_DIMENSION_PX.toFloat() / longEdge.toFloat()
                    val dstW = (srcW * ratio).toInt().coerceAtLeast(1)
                    val dstH = (srcH * ratio).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decoded, dstW, dstH, true).also { scaled = it }
                } else {
                    decoded
                }
                val outStream = ByteArrayOutputStream()
                targetBitmap.compress(Bitmap.CompressFormat.JPEG, VISION_JPEG_QUALITY, outStream)
                Triple(outStream.toByteArray(), targetBitmap.width, targetBitmap.height)
            } finally {
                if (scaled != null && scaled !== decoded) {
                    scaled?.recycle()
                }
                decoded.recycle()
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed transcoding screenshot for vision frame: ${err.message}")
        }.getOrNull()
    }

    private fun appendTranscriptItem(item: LiveTranscriptItem) {
        _uiState.update { state ->
            val updated = (state.transcript + item).takeLast(MAX_TRANSCRIPT_ITEMS)
            state.copy(transcript = updated)
        }
    }

    private fun appendOrMergePartialTranscript(role: TranscriptRole, chunk: String) {
        _uiState.update { state ->
            val list = state.transcript.toMutableList()
            val last = list.lastOrNull()
            if (last != null && last.role == role && last.isPartial) {
                list[list.lastIndex] = last.copy(text = (last.text + chunk).trimStart())
            } else {
                list.add(
                    LiveTranscriptItem(
                        id = "${role.name.lowercase()}_${UUID.randomUUID()}",
                        role = role,
                        text = chunk.trimStart(),
                        isPartial = true
                    )
                )
            }
            state.copy(transcript = list.takeLast(MAX_TRANSCRIPT_ITEMS))
        }
    }

    private fun finalizePartials() {
        _uiState.update { state ->
            if (state.transcript.none { it.isPartial }) return@update state
            state.copy(
                transcript = state.transcript.map { if (it.isPartial) it.copy(isPartial = false) else it }
            )
        }
    }

    private fun updateToolTranscriptItem(
        itemId: String,
        phase: ToolCallPhase,
        durationMs: Long?,
        summary: String
    ) {
        _uiState.update { state ->
            val updated = state.transcript.map { item ->
                if (item.id == itemId) {
                    item.copy(
                        toolPhase = phase,
                        toolDurationMs = durationMs ?: item.toolDurationMs,
                        text = summary
                    )
                } else {
                    item
                }
            }
            state.copy(transcript = updated)
        }
    }

    companion object {
        private const val TAG = "VoiceControlSession"
        private const val MAX_TRANSCRIPT_ITEMS = 80
        private const val MAX_VISION_DIMENSION_PX = 1024
        private const val VISION_JPEG_QUALITY = 80
        private const val LIVE_WATCH_MAX_DIM_PX = 768
        private const val LIVE_WATCH_JPEG_QUALITY = 65
        private const val LIVE_WATCH_INTERVAL_MS = 2_000L
        private const val MAX_AUTO_RECONNECT_ATTEMPTS = 5
        private val RECONNECT_BACKOFF_MS = longArrayOf(400L, 1_200L, 2_500L, 4_000L, 5_000L)

        fun formatFriendlyToolAction(toolName: String, args: kotlinx.serialization.json.JsonObject): String {
            val target = (args["text"] ?: args["query"] ?: args["app_name"] ?: args["package_name"])
                ?.let { runCatching { (it as? JsonPrimitive)?.content }.getOrNull() }
                ?.take(28)
            return when (toolName) {
                "click_node" -> if (target != null) "Clicking \"$target\"…" else "Clicking element…"
                "input_text", "clear_and_type" -> "Typing text…"
                "launch_app" -> if (target != null) "Opening $target…" else "Launching app…"
                "take_screenshot" -> "Looking at screen…"
                "scroll_to" -> if (target != null) "Scrolling to \"$target\"…" else "Scrolling…"
                "read_notifications" -> "Checking notifications…"
                "reply_to_notification" -> "Sending reply…"
                "wait_for_ui", "wait_for_element" -> "Waiting for screen…"
                "run_steps", "batch_actions" -> "Running sequence…"
                else -> "Running ${toolName.replace('_', ' ')}…"
            }
        }
    }
}
