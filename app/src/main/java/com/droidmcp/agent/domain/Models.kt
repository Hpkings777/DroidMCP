package com.droidmcp.agent.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

enum class WakeLockMode(val displayName: String, val subtitle: String) {
    ALWAYS_ON("Always On", "Holds CPU & low-latency Wi-Fi lock continuously while server runs"),
    ACTIVE_SESSION("Active Session", "Acquires locks during active MCP tool calls and SSE streams"),
    DISABLED("Disabled", "Relies solely on foreground service without extra wake locks")
}

enum class ExecutionTier(val displayName: String, val shortLabel: String, val description: String) {
    OBSERVE_ONLY(
        displayName = "Observe Only",
        shortLabel = "Observe",
        description = "Read-only inspection. All taps, swipes, text input, and writes are blocked."
    ),
    GUARDED_CONTROL(
        displayName = "Guarded Control",
        shortLabel = "Guarded",
        description = "Actions require floating human-in-the-loop approval with safe timeout denial."
    ),
    FULL_AUTONOMOUS(
        displayName = "Full Autonomous",
        shortLabel = "Autonomous",
        description = "Executes enabled tools automatically while still honoring Privacy Shield & per-tool HITL."
    )
}

enum class TunnelProviderType(
    val displayName: String,
    val shortLabel: String,
    val subtitle: String,
    val requiresBinary: Boolean
) {
    NGROK(
        displayName = "Ngrok (v3 Native)",
        shortLabel = "Ngrok",
        subtitle = "Official ngrok v3 via bundled libngrok.so (authtoken passed via env)",
        requiresBinary = true
    ),
    SSH_PINGGY(
        displayName = "SSH — Pinggy (Port 443)",
        shortLabel = "Pinggy",
        subtitle = "Free, zero-binary pure-JVM SSH over port 443 (a.pinggy.io, carrier-friendly)",
        requiresBinary = false
    ),
    SSH_LOCALHOST_RUN(
        displayName = "SSH — localhost.run",
        shortLabel = "localhost.run",
        subtitle = "Free, zero-binary pure-JVM SSH reverse tunnel with persistent app key",
        requiresBinary = false
    ),
    SSH_SERVEO(
        displayName = "SSH — serveo.net (Port 443)",
        shortLabel = "serveo.net",
        subtitle = "Free, zero-binary pure-JVM SSH over port 443 (port 22 fallback)",
        requiresBinary = false
    ),
    CLOUDFLARE(
        displayName = "Cloudflare Tunnel (Native)",
        shortLabel = "Cloudflare",
        subtitle = "Zero-account Quick Tunnel or Named Tunnel via bundled libcloudflared.so",
        requiresBinary = true
    ),
    LOCALHOST_ONLY(
        displayName = "Local / Tailscale Mesh",
        shortLabel = "Local / Mesh",
        subtitle = "Zero public exposure — loopback, LAN, ADB, or Tailscale private mesh",
        requiresBinary = false
    );

    val isPublicTunnel: Boolean
        get() = this != LOCALHOST_ONLY
}

enum class ToolCategory(val label: String) {
    PERCEPTION("Perception"),
    ACTION("Action"),
    SYSTEM("System")
}

enum class PillAnchorPosition(val label: String) {
    TOP_CENTER("Center"),
    TOP_LEFT("Left"),
    TOP_RIGHT("Right")
}

enum class VoiceBehaviorPreset(val label: String, val directive: String) {
    FAST_BRIEF(
        label = "Fast & Brief",
        directive = "Reply in at most 1 short, crisp sentence. Execute tools immediately with zero filler or small talk."
    ),
    CONVERSATIONAL(
        label = "Conversational",
        directive = "Speak warmly and naturally in 1–3 clear sentences while still executing requested phone actions promptly."
    ),
    CUSTOM(
        label = "Custom",
        directive = ""
    )
}

enum class AppPrivacyMode(val label: String, val shortLabel: String) {
    FULL_CONTROL("Full Control", "Full"),
    READ_ONLY("Read-Only", "Read-Only"),
    BLOCKED("Completely Blocked", "Blocked")
}

@Serializable
enum class TokenScope(val label: String) {
    READ_ONLY("Read-Only"),
    FULL_CONTROL("Full Control")
}

@Serializable
data class ScopedBearerToken(
    val id: String,
    val name: String,
    val token: String,
    val scope: TokenScope = TokenScope.READ_ONLY,
    val createdAtMs: Long = System.currentTimeMillis()
)

val DEFAULT_HITL_SENSITIVE_KEYWORDS: List<String> = listOf(
    "Pay",
    "Send",
    "Delete",
    "Place Order",
    "Uninstall",
    "Transfer"
)

data class AgentConfig(
    val mcpBearerToken: String = "",
    val localPort: Int = 8765,
    val bindAllInterfaces: Boolean = false,
    val tunnelProvider: TunnelProviderType = TunnelProviderType.NGROK,
    val ngrokAuthToken: String = "",
    val ngrokCustomDomain: String = "",
    val ngrokPoolingEnabled: Boolean = false,
    val cloudflareTunnelToken: String = "",
    val cloudflareHostname: String = "",
    val ngrokAutoStart: Boolean = false,
    val rateLimitRpm: Int = 120,
    val wakeLockMode: WakeLockMode = WakeLockMode.ACTIVE_SESSION,
    val executionTier: ExecutionTier = ExecutionTier.GUARDED_CONTROL,
    val hitlTimeoutSec: Int = 15,
    val serviceDesiredRunning: Boolean = false,
    val actionVisualFxEnabled: Boolean = true,
    val pillAnchorPosition: PillAnchorPosition = PillAnchorPosition.TOP_CENTER,
    val pillOffsetYDp: Int = 4,
    val darkTheme: Boolean = true,
    val geminiApiKey: String = "",
    val geminiLiveModel: String = "",
    val geminiLiveVoiceName: String = "Aoede",
    val geminiLiveFloatDockEnabled: Boolean = true,
    val voicePushToTalkEnabled: Boolean = false,
    val voicePocketModeEnabled: Boolean = false,
    val voiceBehaviorPreset: VoiceBehaviorPreset = VoiceBehaviorPreset.FAST_BRIEF,
    val voiceCustomInstructions: String = "",
    val voicePersonalMemory: List<String> = emptyList(),
    val voiceLocalFastPathEnabled: Boolean = true,
    val otpAutoCopyEnabled: Boolean = true,
    val autoMaskSensitiveData: Boolean = true,
    val hitlSensitiveKeywords: List<String> = DEFAULT_HITL_SENSITIVE_KEYWORDS,
    val shakePanicStopEnabled: Boolean = false,
    val scopedTokens: List<ScopedBearerToken> = emptyList(),
    val liveBrowserMirrorEnabled: Boolean = false
)

data class McpToolSpec(
    val name: String,
    val category: ToolCategory,
    val description: String,
    val requiredPermission: String,
    val inputSchema: JsonObject,
    val defaultEnabled: Boolean = true,
    val defaultRequiresHitl: Boolean = false,
    val isMutating: Boolean = false,
    val isPrivacySensitive: Boolean = false,
    val sampleArgsJson: String = "{}"
)

sealed interface TunnelState {
    data object Disconnected : TunnelState
    data object Connecting : TunnelState
    data class Online(
        val publicUrl: String,
        val latencyMs: Long = 0L,
        val startedAtMs: Long = System.currentTimeMillis()
    ) : TunnelState
    data object BinaryMissing : TunnelState
    data class Error(val reason: String) : TunnelState
}

data class ServerMetrics(
    val isRunning: Boolean = false,
    val startedAtMs: Long = 0L,
    val port: Int = 8765,
    val bindAllInterfaces: Boolean = false,
    val requestsPerMinute: Int = 0,
    val totalRequests: Long = 0L,
    val activeSessions: Int = 0,
    val lastActiveTool: String? = null,
    val lastError: String? = null
)

data class PermissionSnapshot(
    val accessibilityEnabled: Boolean = false,
    val overlayGranted: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val notificationListenerEnabled: Boolean = false,
    val postNotificationsGranted: Boolean = false,
    val writeSecureSettingsGranted: Boolean = false
) {
    val healthScore: Int
        get() {
            var score = 0
            if (accessibilityEnabled) score += 30
            if (batteryOptimizationIgnored) score += 25
            if (overlayGranted) score += 20
            if (postNotificationsGranted) score += 15
            if (notificationListenerEnabled) score += 10
            return score
        }

    val coreReady: Boolean
        get() = accessibilityEnabled && batteryOptimizationIgnored
}

data class SurvivalDiagnosticResult(
    val healthEndpointOk: Boolean,
    val healthLatencyMs: Long,
    val watchdogScheduled: Boolean,
    val wakeLockActive: Boolean,
    val batteryExempt: Boolean,
    val message: String,
    val checkedAtMs: Long = System.currentTimeMillis()
)

enum class HitlDecision {
    ALLOW_ONCE,
    ALLOW_5_MIN,
    DENY,
    TIMEOUT
}

data class HitlRequest(
    val requestId: String,
    val toolName: String,
    val summary: String,
    val argsPreview: String,
    val timeoutSec: Int,
    val createdAtMs: Long = System.currentTimeMillis()
)

sealed interface AgentPillState {
    data object Idle : AgentPillState
    data class Executing(
        val toolName: String,
        val summary: String,
        val argsOneLiner: String = "",
        val startedAtMs: Long = System.currentTimeMillis()
    ) : AgentPillState
    data class Done(
        val toolName: String,
        val summary: String = "",
        val durationMs: Long = 0L,
        val timestampMs: Long = System.currentTimeMillis()
    ) : AgentPillState
    data class AwaitingHitl(
        val request: HitlRequest,
        val onDecision: (HitlDecision) -> Unit
    ) : AgentPillState
    data class Error(
        val code: Int,
        val message: String,
        val timestampMs: Long = System.currentTimeMillis()
    ) : AgentPillState
}

@Serializable
data class NotificationSnapshot(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val subText: String = "",
    val postTimeMs: Long,
    val isOngoing: Boolean,
    val isClearable: Boolean,
    val canReply: Boolean = false
)
