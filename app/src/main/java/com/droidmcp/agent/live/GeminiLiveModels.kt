package com.droidmcp.agent.live

import kotlinx.serialization.json.JsonObject

data class GeminiLiveModelInfo(
    val id: String,
    val displayName: String,
    val description: String = "",
    val isRecommended: Boolean = false
)

data class VoiceOption(
    val name: String,
    val toneTag: String,
    val isCore: Boolean
)

/**
 * Complete catalog of Gemini Live prebuilt HD voices:
 * - Core 8 featured voices shown by default with concise tone tags.
 * - Full 30 HD voices available via the expandable voice browser.
 */
object GeminiVoiceCatalog {
    val allVoices: List<VoiceOption> = listOf(
        // Core 8 featured voices
        VoiceOption("Aoede", "Breezy", isCore = true),
        VoiceOption("Puck", "Upbeat", isCore = true),
        VoiceOption("Charon", "Informative", isCore = true),
        VoiceOption("Kore", "Firm", isCore = true),
        VoiceOption("Fenrir", "Excitable", isCore = true),
        VoiceOption("Leda", "Youthful", isCore = true),
        VoiceOption("Orus", "Clear", isCore = true),
        VoiceOption("Zephyr", "Bright", isCore = true),
        // Remaining 22 HD voices (30 total)
        VoiceOption("Achernar", "Soft", isCore = false),
        VoiceOption("Achird", "Friendly", isCore = false),
        VoiceOption("Algenib", "Gravelly", isCore = false),
        VoiceOption("Algieba", "Smooth", isCore = false),
        VoiceOption("Alnilam", "Firm", isCore = false),
        VoiceOption("Autonoe", "Bright", isCore = false),
        VoiceOption("Callirrhoe", "Easy-going", isCore = false),
        VoiceOption("Despina", "Smooth", isCore = false),
        VoiceOption("Enceladus", "Breathy", isCore = false),
        VoiceOption("Erinome", "Clear", isCore = false),
        VoiceOption("Gacrux", "Mature", isCore = false),
        VoiceOption("Iapetus", "Clear", isCore = false),
        VoiceOption("Laomedeia", "Upbeat", isCore = false),
        VoiceOption("Pulcherrima", "Forward", isCore = false),
        VoiceOption("Rasalgethi", "Informative", isCore = false),
        VoiceOption("Sadachbia", "Lively", isCore = false),
        VoiceOption("Sadaltager", "Knowledgeable", isCore = false),
        VoiceOption("Schedar", "Even", isCore = false),
        VoiceOption("Sulafat", "Warm", isCore = false),
        VoiceOption("Umbriel", "Easy-going", isCore = false),
        VoiceOption("Vindemiatrix", "Gentle", isCore = false),
        VoiceOption("Zubenelgenubi", "Casual", isCore = false)
    )

    val coreVoices: List<VoiceOption> = allVoices.filter { it.isCore }
    val extendedVoices: List<VoiceOption> = allVoices.filterNot { it.isCore }

    fun find(name: String): VoiceOption? =
        allVoices.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
}

enum class LiveSessionStatus(val label: String) {
    IDLE("STANDBY"),
    CONNECTING("CONNECTING"),
    LISTENING("LISTENING"),
    SPEAKING("SPEAKING"),
    EXECUTING_TOOL("RUNNING TOOL"),
    PAUSED("PAUSED"),
    ERROR("ERROR")
}

enum class TranscriptRole {
    USER,
    ASSISTANT,
    TOOL,
    SYSTEM
}

enum class ToolCallPhase {
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED
}

data class LiveTranscriptItem(
    val id: String,
    val role: TranscriptRole,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val toolName: String? = null,
    val toolPhase: ToolCallPhase? = null,
    val toolDurationMs: Long? = null,
    val isPartial: Boolean = false
)

data class GeminiFunctionCall(
    val id: String,
    val name: String,
    val args: JsonObject
)

data class GeminiToolResponseItem(
    val id: String,
    val name: String,
    val response: JsonObject
)

enum class AudioOutputRoute(val label: String) {
    AUTO("Auto"),
    SPEAKER("Speaker"),
    BLUETOOTH("Bluetooth")
}

sealed interface GeminiLiveServerEvent {
    data object SetupComplete : GeminiLiveServerEvent
    data class SessionResumptionUpdate(val newHandle: String?, val resumable: Boolean) : GeminiLiveServerEvent
    data class AudioChunk(val pcm24kBytes: ByteArray) : GeminiLiveServerEvent
    data class InputTranscript(val text: String) : GeminiLiveServerEvent
    data class OutputTranscript(val text: String) : GeminiLiveServerEvent
    data class ModelText(val text: String) : GeminiLiveServerEvent
    data object TurnComplete : GeminiLiveServerEvent
    data object Interrupted : GeminiLiveServerEvent
    data class ToolCall(val calls: List<GeminiFunctionCall>) : GeminiLiveServerEvent
    data class ToolCallCancellation(val ids: List<String>) : GeminiLiveServerEvent
    data class GoAway(val timeLeft: String?) : GeminiLiveServerEvent
    data class ServerError(val message: String) : GeminiLiveServerEvent
    data object Ignored : GeminiLiveServerEvent
}

enum class InstantScreenAction(
    val label: String,
    val prompt: String
) {
    SUMMARIZE(
        label = "Summarize",
        prompt = "Look at the screen image I just shared and summarize the key points briefly in 2-3 spoken sentences."
    ),
    TRANSLATE(
        label = "Translate",
        prompt = "Translate the visible text on the screen image I just shared into clear, natural English."
    ),
    DRAFT_REPLY(
        label = "Draft Reply",
        prompt = "Look at the conversation or message on the screen image I just shared and suggest a concise, natural reply I can send."
    ),
    EXTRACT_DETAILS(
        label = "Extract Details",
        prompt = "Extract key structured details (dates, times, amounts, addresses, phone numbers, or codes) from the screen image I just shared."
    )
}

/**
 * High-frequency (~20-30Hz) audio RMS meter decoupled from [GeminiLiveUiState] so live
 * microphone/speaker energy updates animate strictly inside the visualizer's draw phase
 * without recomposing screens, floating overlays, or notification observers.
 */
data class AudioLevelSnapshot(
    val inputLevel: Float = 0f,
    val outputLevel: Float = 0f
)

data class GeminiLiveUiState(
    val status: LiveSessionStatus = LiveSessionStatus.IDLE,
    val isConnected: Boolean = false,
    val isReconnecting: Boolean = false,
    val micMuted: Boolean = false,
    val speakerMuted: Boolean = false,
    val isPaused: Boolean = false,
    val micPermissionGranted: Boolean = false,
    val inputAudioLevel: Float = 0f,
    val outputAudioLevel: Float = 0f,
    val activeToolName: String? = null,
    val liveWatchEnabled: Boolean = false,
    val pushToTalkEnabled: Boolean = false,
    val isPttHolding: Boolean = false,
    val pocketModeEnabled: Boolean = false,
    val lastCaptionLine: String = "",
    val lastCaptionUpdatedMs: Long = 0L,
    val visionFrameCount: Int = 0,
    val transcript: List<LiveTranscriptItem> = emptyList(),
    val availableModels: List<GeminiLiveModelInfo> = emptyList(),
    val fetchingModels: Boolean = false,
    val modelsError: String? = null,
    val selectedModelId: String = "",
    val selectedVoiceName: String = GeminiLiveProtocol.DEFAULT_VOICE_NAME,
    val voiceChangedPendingReconnect: Boolean = false,
    val audioRoute: AudioOutputRoute = AudioOutputRoute.AUTO,
    val bluetoothAvailable: Boolean = false,
    val errorMessage: String? = null,
    val sessionStartedAtMs: Long = 0L,
    val enabledToolsCount: Int = 0
)
