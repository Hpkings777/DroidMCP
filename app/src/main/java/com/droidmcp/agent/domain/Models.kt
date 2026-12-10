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

enum class ToolCategory(val label: String) {
    PERCEPTION("Perception"),
    ACTION("Action"),
    SYSTEM("System")
}

data class AgentConfig(
    val mcpBearerToken: String = "",
    val localPort: Int = 8765,
    val bindAllInterfaces: Boolean = false,
    val ngrokAuthToken: String = "",
    val ngrokCustomDomain: String = "",
    val ngrokAutoStart: Boolean = false,
    val wakeLockMode: WakeLockMode = WakeLockMode.ACTIVE_SESSION,
    val executionTier: ExecutionTier = ExecutionTier.GUARDED_CONTROL,
    val hitlTimeoutSec: Int = 15,
    val serviceDesiredRunning: Boolean = false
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
        val startedAtMs: Long = System.currentTimeMillis()
    ) : AgentPillState
    data class AwaitingHitl(
        val request: HitlRequest,
        val onDecision: (HitlDecision) -> Unit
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
    val isClearable: Boolean
)
