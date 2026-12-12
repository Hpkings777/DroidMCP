package com.droidmcp.agent.live

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.data.db.PolicyRepository
import com.droidmcp.agent.mcp.McpPromptCatalog
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.security.AccessControlEngine
import com.droidmcp.agent.security.JsonRpcErrorException
import com.droidmcp.agent.service.McpHostForegroundService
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
    private val audioEngine: GeminiLiveAudioEngine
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

    private val sessionGeneration = AtomicLong(0L)
    private val setupAcknowledged = AtomicBoolean(false)
    private var activeWebSocket: WebSocket? = null
    private var activeApiKey: String = ""
    private var speakingDecayJob: Job? = null

    private val inFlightToolJobs = ConcurrentHashMap<String, Job>()

    init {
        scope.launch {
            configStore.config.collect { cfg ->
                _uiState.update { state ->
                    val effectiveModel = cfg.geminiLiveModel.ifBlank { state.selectedModelId }
                    val effectiveVoice = cfg.geminiLiveVoiceName.ifBlank { GeminiLiveProtocol.DEFAULT_VOICE_NAME }
                    state.copy(
                        selectedModelId = effectiveModel,
                        selectedVoiceName = effectiveVoice
                    )
                }
            }
        }
        scope.launch {
            policyRepository.enabledToolCount.collect { count ->
                _uiState.update { it.copy(enabledToolsCount = if (count > 0) count else McpToolCatalog.allTools.size) }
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
        _uiState.update { it.copy(voiceChangedPendingReconnect = false) }
        startSession(voiceEnabled = voiceEnabled)
    }

    fun clearTranscript() {
        _uiState.update { it.copy(transcript = emptyList()) }
    }

    fun startSession(voiceEnabled: Boolean = true) {
        scope.launch {
            val cfg = configStore.awaitLoadedConfig()
            val apiKey = cfg.geminiApiKey.trim()
            if (apiKey.isBlank()) {
                _uiState.update {
                    it.copy(
                        status = LiveSessionStatus.ERROR,
                        errorMessage = "Enter your Gemini API key in Voice Control Setup first."
                    )
                }
                return@launch
            }

            var modelId = cfg.geminiLiveModel.ifBlank { _uiState.value.selectedModelId }.trim()
            if (modelId.isBlank()) {
                // Auto-fetch models once if user tapped Connect right after pasting key
                _uiState.update { it.copy(status = LiveSessionStatus.CONNECTING, errorMessage = null, fetchingModels = true) }
                val fetched = modelFetcher.fetchLiveModels(apiKey)
                val models = fetched.getOrElse { err ->
                    _uiState.update {
                        it.copy(
                            status = LiveSessionStatus.ERROR,
                            fetchingModels = false,
                            modelsError = err.message,
                            errorMessage = err.message ?: "Failed to load Voice Control models."
                        )
                    }
                    return@launch
                }
                modelId = models.first().id
                configStore.updateGeminiLiveModel(modelId)
                _uiState.update {
                    it.copy(availableModels = models, selectedModelId = modelId, fetchingModels = false, modelsError = null)
                }
            }

            // Tear down any previous session cleanly
            teardownSessionInternal(emitIdle = false)

            val myGen = sessionGeneration.incrementAndGet()
            activeApiKey = apiKey
            setupAcknowledged.set(false)

            val hasMic = audioEngine.hasRecordAudioPermission()
            val startMuted = !voiceEnabled || !hasMic
            val voiceName = cfg.geminiLiveVoiceName.ifBlank { GeminiLiveProtocol.DEFAULT_VOICE_NAME }

            _uiState.update {
                it.copy(
                    status = LiveSessionStatus.CONNECTING,
                    isConnected = false,
                    micMuted = startMuted,
                    isPaused = false,
                    micPermissionGranted = hasMic,
                    selectedVoiceName = voiceName,
                    voiceChangedPendingReconnect = false,
                    errorMessage = null,
                    activeToolName = null,
                    inputAudioLevel = 0f,
                    outputAudioLevel = 0f
                )
            }

            // Ensure foreground service keeps Voice Control session alive in background across apps
            runCatching { McpHostForegroundService.startLiveSession(context) }

            policyRepository.ensureSeeded(McpToolCatalog.allTools)
            val policies = policyRepository.getAllPolicies()
            val declarations = GeminiLiveProtocol.buildFunctionDeclarations(
                allTools = McpToolCatalog.allTools,
                policies = policies
            )
            val setupPayload = GeminiLiveProtocol.buildSetupMessage(
                modelId = modelId,
                systemInstruction = GeminiLiveProtocol.buildGeminiSystemInstruction(McpPromptCatalog.SERVER_INSTRUCTIONS),
                functionDeclarations = declarations,
                voiceName = voiceName
            )

            audioEngine.setSpeakerMuted(_uiState.value.speakerMuted)
            audioEngine.startPlaybackLoop { outRms ->
                _uiState.update { it.copy(outputAudioLevel = outRms) }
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
                    Log.i(TAG, "Voice Control WebSocket opened; sending setup for $modelId (${declarations.size} tools)")
                    val sent = webSocket.send(setupPayload)
                    if (!sent) {
                        handleConnectionError(myGen, "Failed to transmit Voice Control setup frame.")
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
                    if (code != 1000) {
                        handleConnectionError(myGen, "Voice session closed ($code): ${safeReason.ifBlank { "connection ended" }}")
                    } else {
                        scope.launch { teardownSessionInternal(emitIdle = true) }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (sessionGeneration.get() != myGen) return
                    val httpCode = response?.code
                    val raw = t.message.orEmpty().ifBlank { "WebSocket connection failed" }
                    val safe = GeminiLiveProtocol.redactApiKey(raw, activeApiKey)
                    val friendly = when (httpCode) {
                        400, 401, 403 -> "API key or model rejected ($httpCode): $safe"
                        429 -> "Voice Control quota/rate limit reached (429)."
                        else -> "Voice Control connection error${httpCode?.let { " (HTTP $it)" }.orEmpty()}: $safe"
                    }
                    Log.w(TAG, friendly)
                    handleConnectionError(myGen, friendly)
                }
            }

            activeWebSocket = wsClient.newWebSocket(req, listener)
        }
    }

    fun stopSession() {
        scope.launch {
            teardownSessionInternal(emitIdle = true)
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
            audioEngine.stopCapture { lvl -> _uiState.update { it.copy(inputAudioLevel = lvl) } }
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
            audioEngine.stopCapture { lvl -> _uiState.update { it.copy(inputAudioLevel = lvl) } }
            audioEngine.flushPlayback()
            activeWebSocket?.send(GeminiLiveProtocol.buildAudioStreamEndMessage())
            _uiState.update {
                it.copy(
                    isPaused = true,
                    status = LiveSessionStatus.PAUSED,
                    inputAudioLevel = 0f,
                    outputAudioLevel = 0f
                )
            }
        } else {
            _uiState.update { it.copy(isPaused = false, status = LiveSessionStatus.LISTENING) }
            if (!current.micMuted && audioEngine.hasRecordAudioPermission()) {
                startMicCaptureIfAllowed()
            }
        }
    }

    fun toggleSpeakerMute() {
        val nextMuted = !_uiState.value.speakerMuted
        audioEngine.setSpeakerMuted(nextMuted)
        _uiState.update { it.copy(speakerMuted = nextMuted, outputAudioLevel = if (nextMuted) 0f else it.outputAudioLevel) }
    }

    fun interruptPlayback() {
        audioEngine.flushPlayback()
        _uiState.update {
            it.copy(
                outputAudioLevel = 0f,
                status = if (it.isConnected && !it.isPaused) LiveSessionStatus.LISTENING else it.status
            )
        }
    }

    fun sendTextPrompt(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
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

    private fun startMicCaptureIfAllowed() {
        if (!audioEngine.hasRecordAudioPermission()) return
        val started = audioEngine.startCapture(
            onAudioFrame = { pcm ->
                if (setupAcknowledged.get() && !_uiState.value.micMuted && !_uiState.value.isPaused) {
                    activeWebSocket?.send(GeminiLiveProtocol.buildRealtimeAudioMessage(pcm))
                }
            },
            onInputLevel = { lvl ->
                _uiState.update { it.copy(inputAudioLevel = lvl) }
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
                    val now = System.currentTimeMillis()
                    _uiState.update {
                        it.copy(
                            isConnected = true,
                            status = LiveSessionStatus.LISTENING,
                            sessionStartedAtMs = now,
                            errorMessage = null
                        )
                    }
                    appendTranscriptItem(
                        LiveTranscriptItem(
                            id = "sys_${UUID.randomUUID()}",
                            role = TranscriptRole.SYSTEM,
                            text = "Voice Control ready • ${_uiState.value.selectedVoiceName} • ${_uiState.value.enabledToolsCount} MCP tools armed"
                        )
                    )
                    if (!_uiState.value.micMuted && !_uiState.value.isPaused) {
                        startMicCaptureIfAllowed()
                    }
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
                }

                is GeminiLiveServerEvent.ModelText -> {
                    appendOrMergePartialTranscript(TranscriptRole.ASSISTANT, event.text)
                }

                GeminiLiveServerEvent.Interrupted -> {
                    audioEngine.flushPlayback()
                    finalizePartials()
                    _uiState.update {
                        it.copy(
                            outputAudioLevel = 0f,
                            status = if (it.isPaused) LiveSessionStatus.PAUSED else LiveSessionStatus.LISTENING
                        )
                    }
                }

                GeminiLiveServerEvent.TurnComplete -> {
                    finalizePartials()
                    if (inFlightToolJobs.isEmpty()) {
                        _uiState.update {
                            it.copy(
                                outputAudioLevel = 0f,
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
                    appendTranscriptItem(
                        LiveTranscriptItem(
                            id = "sys_${UUID.randomUUID()}",
                            role = TranscriptRole.SYSTEM,
                            text = "Voice session nearing timeout${event.timeLeft?.let { " ($it left)" }.orEmpty()} — tap Reconnect if needed."
                        )
                    )
                }

                is GeminiLiveServerEvent.ServerError -> {
                    val safe = GeminiLiveProtocol.redactApiKey(event.message, activeApiKey)
                    handleConnectionError(myGen, "Voice Control error: $safe")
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
                _uiState.update {
                    it.copy(
                        outputAudioLevel = 0f,
                        status = if (it.isPaused) LiveSessionStatus.PAUSED else LiveSessionStatus.LISTENING
                    )
                }
            }
        }
    }

    private fun handleConnectionError(myGen: Long, message: String) {
        scope.launch {
            if (sessionGeneration.get() != myGen) return@launch
            teardownSessionInternal(emitIdle = false)
            _uiState.update {
                it.copy(
                    status = LiveSessionStatus.ERROR,
                    isConnected = false,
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

    private fun teardownSessionInternal(emitIdle: Boolean) {
        sessionGeneration.incrementAndGet()
        setupAcknowledged.set(false)
        speakingDecayJob?.cancel()
        speakingDecayJob = null

        inFlightToolJobs.values.forEach { it.cancel() }
        inFlightToolJobs.clear()

        val ws = activeWebSocket
        activeWebSocket = null
        runCatching { ws?.close(1000, "User ended Voice Control session") }

        audioEngine.stopAll(
            onInputLevel = { lvl -> _uiState.update { it.copy(inputAudioLevel = lvl) } },
            onOutputLevel = { lvl -> _uiState.update { it.copy(outputAudioLevel = lvl) } }
        )

        finalizePartials()
        if (emitIdle) {
            _uiState.update {
                it.copy(
                    status = LiveSessionStatus.IDLE,
                    isConnected = false,
                    isPaused = false,
                    voiceChangedPendingReconnect = false,
                    activeToolName = null,
                    inputAudioLevel = 0f,
                    outputAudioLevel = 0f,
                    sessionStartedAtMs = 0L
                )
            }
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
    }
}
