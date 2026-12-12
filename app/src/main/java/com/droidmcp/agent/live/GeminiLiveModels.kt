package com.droidmcp.agent.live

import kotlinx.serialization.json.JsonObject

data class GeminiLiveModelInfo(
    val id: String,
    val displayName: String,
    val description: String = "",
    val isRecommended: Boolean = false
)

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

sealed interface GeminiLiveServerEvent {
    data object SetupComplete : GeminiLiveServerEvent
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

data class GeminiLiveUiState(
    val status: LiveSessionStatus = LiveSessionStatus.IDLE,
    val isConnected: Boolean = false,
    val micMuted: Boolean = false,
    val speakerMuted: Boolean = false,
    val isPaused: Boolean = false,
    val micPermissionGranted: Boolean = false,
    val inputAudioLevel: Float = 0f,
    val outputAudioLevel: Float = 0f,
    val activeToolName: String? = null,
    val transcript: List<LiveTranscriptItem> = emptyList(),
    val availableModels: List<GeminiLiveModelInfo> = emptyList(),
    val fetchingModels: Boolean = false,
    val modelsError: String? = null,
    val selectedModelId: String = "",
    val errorMessage: String? = null,
    val sessionStartedAtMs: Long = 0L,
    val enabledToolsCount: Int = 0
)
