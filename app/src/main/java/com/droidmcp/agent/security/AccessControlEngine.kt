package com.droidmcp.agent.security

import com.droidmcp.agent.accessibility.DeviceToolExecutor
import com.droidmcp.agent.accessibility.ToolExecutionResult
import com.droidmcp.agent.data.db.AuditRepository
import com.droidmcp.agent.data.db.PolicyRepository
import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.mcp.McpToolCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class JsonRpcErrorException(
    val code: Int,
    override val message: String
) : Exception(message)

interface HitlPrompter {
    suspend fun requestApproval(request: HitlRequest): HitlDecision
}

interface PolicyProvider {
    suspend fun getToolPolicy(toolName: String): ToolPolicyEntity?
    suspend fun isPackageBlocked(packageName: String?): Boolean
}

interface AuditSink {
    suspend fun record(
        toolName: String,
        method: String,
        sanitizedArgs: String,
        responsePreview: String,
        status: String,
        durationMs: Long,
        clientIp: String
    )
}

@Singleton
class AgentActivityBus @Inject constructor() {
    private val _pillState = MutableStateFlow<AgentPillState>(AgentPillState.Idle)
    val pillState: StateFlow<AgentPillState> = _pillState.asStateFlow()

    fun setExecuting(toolName: String, summary: String, argsOneLiner: String = "") {
        _pillState.value = AgentPillState.Executing(
            toolName = toolName,
            summary = summary,
            argsOneLiner = argsOneLiner
        )
    }

    fun setAwaitingHitl(request: HitlRequest, onDecision: (HitlDecision) -> Unit) {
        _pillState.value = AgentPillState.AwaitingHitl(request, onDecision)
    }

    fun setError(code: Int, message: String) {
        _pillState.value = AgentPillState.Error(code = code, message = message)
    }

    fun setIdle() {
        _pillState.value = AgentPillState.Idle
    }
}

class AccessControlEngine(
    private val configProvider: () -> AgentConfig,
    private val policyProvider: PolicyProvider,
    private val auditSink: AuditSink,
    private val hitlPrompter: HitlPrompter,
    private val toolExecutor: DeviceToolExecutor,
    private val activityBus: AgentActivityBus = AgentActivityBus(),
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val temporaryApprovals = ConcurrentHashMap<String, Long>()

    suspend fun evaluateAndExecute(
        toolName: String,
        args: JsonObject,
        clientIp: String = "127.0.0.1",
        method: String = "tools/call"
    ): Result<ToolExecutionResult> {
        val startMs = clockMs()
        val sanitizedArgs = sanitizeArgs(args)
        val spec = McpToolCatalog.find(toolName)
            ?: return failAndLog(
                code = ERR_METHOD_NOT_FOUND,
                message = "Unknown MCP tool: $toolName",
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "UNKNOWN_TOOL",
                startMs = startMs,
                clientIp = clientIp
            )

        // 1. Verify tool is enabled in ToolPolicyEntity
        val policy = policyProvider.getToolPolicy(toolName)
        val enabled = policy?.enabled ?: spec.defaultEnabled
        if (!enabled) {
            return failAndLog(
                code = ERR_TOOL_DISABLED,
                message = "Tool disabled by user ACL: $toolName",
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "ACL_DISABLED",
                startMs = startMs,
                clientIp = clientIp
            )
        }

        // 2. Privacy Shield check for perception/input tools
        val foregroundPkg = toolExecutor.getForegroundPackage()
        if (spec.isPrivacySensitive && policyProvider.isPackageBlocked(foregroundPkg)) {
            return failAndLog(
                code = ERR_PRIVACY_SHIELD,
                message = "Blocked by Sensitive App Privacy Shield (${foregroundPkg ?: "protected"})",
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "PRIVACY_SHIELD",
                startMs = startMs,
                clientIp = clientIp
            )
        }

        // 3. Execution Tier & HITL Policy enforcement
        val config = configProvider()
        val effectiveMutating = spec.isMutating ||
            (toolName == "clipboard_io" && args["action"]?.jsonPrimitive?.content?.equals("write", ignoreCase = true) == true)

        if (config.executionTier == ExecutionTier.OBSERVE_ONLY && effectiveMutating) {
            return failAndLog(
                code = ERR_OBSERVE_ONLY,
                message = "Blocked by OBSERVE_ONLY execution tier: '$toolName' is a mutating action.",
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "TIER_BLOCKED",
                startMs = startMs,
                clientIp = clientIp
            )
        }

        val toolRequiresHitl = policy?.requiresHitl ?: spec.defaultRequiresHitl
        val containsSensitiveKeyword = hasSensitiveKeyword(args)
        val needsHitl = when (config.executionTier) {
            ExecutionTier.OBSERVE_ONLY -> toolRequiresHitl
            ExecutionTier.GUARDED_CONTROL -> effectiveMutating || toolRequiresHitl || containsSensitiveKeyword
            ExecutionTier.FULL_AUTONOMOUS -> toolRequiresHitl
        }

        if (needsHitl && !hasActiveTempApproval(toolName)) {
            val timeoutSec = config.hitlTimeoutSec.coerceIn(5, 120)
            val request = HitlRequest(
                requestId = UUID.randomUUID().toString(),
                toolName = toolName,
                summary = buildHumanSummary(toolName, args),
                argsPreview = sanitizedArgs,
                timeoutSec = timeoutSec,
                createdAtMs = clockMs()
            )
            val decision = withTimeoutOrNull(timeoutSec * 1_000L) {
                hitlPrompter.requestApproval(request)
            } ?: HitlDecision.TIMEOUT

            when (decision) {
                HitlDecision.ALLOW_ONCE -> Unit
                HitlDecision.ALLOW_5_MIN -> {
                    temporaryApprovals[toolName] = clockMs() + FIVE_MINUTES_MS
                }
                HitlDecision.DENY, HitlDecision.TIMEOUT -> {
                    val status = if (decision == HitlDecision.TIMEOUT) "HITL_TIMEOUT" else "HITL_DENIED"
                    val msg = if (decision == HitlDecision.TIMEOUT) {
                        "Safe denial: HITL approval timed out after ${timeoutSec}s for '$toolName'"
                    } else {
                        "Action '$toolName' denied by user"
                    }
                    activityBus.setIdle()
                    return failAndLog(
                        code = ERR_HITL_DENIED,
                        message = msg,
                        toolName = toolName,
                        method = method,
                        sanitizedArgs = sanitizedArgs,
                        status = status,
                        startMs = startMs,
                        clientIp = clientIp
                    )
                }
            }
        }

        // 4. Execute tool & broadcast live Dynamic Agent Pill status
        activityBus.setExecuting(
            toolName = toolName,
            summary = buildHumanSummary(toolName, args),
            argsOneLiner = formatArgsOneLiner(sanitizedArgs)
        )
        return try {
            val result = toolExecutor.executeTool(toolName, args)
            val duration = (clockMs() - startMs).coerceAtLeast(0L)
            auditSink.record(
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                responsePreview = result.summary,
                status = if (result.isError) "TOOL_ERROR" else "OK",
                durationMs = duration,
                clientIp = clientIp
            )
            Result.success(result)
        } catch (e: Exception) {
            failAndLog(
                code = ERR_INTERNAL,
                message = "Tool execution failed: ${e.message ?: "unknown error"}",
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "EXCEPTION",
                startMs = startMs,
                clientIp = clientIp
            )
        } finally {
            activityBus.setIdle()
        }
    }

    fun clearTemporaryApprovals() {
        temporaryApprovals.clear()
    }

    private fun hasActiveTempApproval(toolName: String): Boolean {
        val expiry = temporaryApprovals[toolName] ?: return false
        if (clockMs() <= expiry) return true
        temporaryApprovals.remove(toolName)
        return false
    }

    private suspend fun failAndLog(
        code: Int,
        message: String,
        toolName: String,
        method: String,
        sanitizedArgs: String,
        status: String,
        startMs: Long,
        clientIp: String
    ): Result<ToolExecutionResult> {
        val duration = (clockMs() - startMs).coerceAtLeast(0L)
        auditSink.record(
            toolName = toolName,
            method = method,
            sanitizedArgs = sanitizedArgs,
            responsePreview = message,
            status = status,
            durationMs = duration,
            clientIp = clientIp
        )
        return Result.failure(JsonRpcErrorException(code, message))
    }

    companion object {
        const val ERR_METHOD_NOT_FOUND = -32601
        const val ERR_INTERNAL = -32603
        const val ERR_TOOL_DISABLED = -32003
        const val ERR_PRIVACY_SHIELD = -32004
        const val ERR_OBSERVE_ONLY = -32005
        const val ERR_HITL_DENIED = -32006

        private const val FIVE_MINUTES_MS = 5 * 60 * 1_000L

        private val SENSITIVE_KEYWORDS = listOf(
            "password", "passwd", "passcode", "otp", "pin", "cvv",
            "transfer", "payment", "wire", "delete account", "factory reset"
        )

        /**
         * Pre-compiled word-bounded regexes so substrings inside innocuous words
         * (e.g., "spinning", "wireless", "prototype", "opinion") do not false-positive.
         */
        private val SENSITIVE_KEYWORD_REGEXES: List<Regex> = SENSITIVE_KEYWORDS.map { keyword ->
            Regex("""\b${Regex.escape(keyword)}\b""", RegexOption.IGNORE_CASE)
        }

        private val SECRET_KEY_REGEX = Regex(
            """\b(?:password|passwd|passcode|token|secret|otp|pin|cvv|authtoken)\b""",
            RegexOption.IGNORE_CASE
        )

        fun containsSensitiveKeywordText(text: String): Boolean {
            if (text.isBlank()) return false
            return SENSITIVE_KEYWORD_REGEXES.any { it.containsMatchIn(text) }
        }

        fun hasSensitiveKeyword(args: JsonObject): Boolean {
            for ((k, v) in args) {
                if (containsSensitiveKeywordText(k)) return true
                val rawValue = runCatching { v.jsonPrimitive.content }.getOrElse { v.toString() }
                if (containsSensitiveKeywordText(rawValue)) return true
            }
            return false
        }

        fun sanitizeArgs(args: JsonObject): String {
            if (args.isEmpty()) return "{}"
            val sanitized = buildJsonObject {
                for ((k, v) in args) {
                    val normalizedKey = k.replace('_', ' ').replace('-', ' ')
                    val isSecretKey = SECRET_KEY_REGEX.containsMatchIn(normalizedKey)
                    if (isSecretKey) {
                        put(k, JsonPrimitive("••••••••"))
                    } else if (k.equals("text", ignoreCase = true) && hasSensitiveKeyword(args)) {
                        put(k, JsonPrimitive("[REDACTED_SENSITIVE_TEXT]"))
                    } else {
                        put(k, v)
                    }
                }
            }
            return sanitized.toString()
        }

        fun formatArgsOneLiner(sanitizedArgs: String): String {
            val compact = sanitizedArgs.replace('\n', ' ').trim()
            if (compact.isBlank() || compact == "{}") return ""
            return compact
                .removePrefix("{")
                .removeSuffix("}")
                .replace("\"", "")
                .trim()
                .take(80)
        }

        fun buildHumanSummary(toolName: String, args: JsonObject): String {
            return when (toolName) {
                "tap" -> {
                    val nid = args["node_id"]?.jsonPrimitive?.content
                    if (!nid.isNullOrBlank()) "Agent tapping node $nid"
                    else "Agent tapping (${args["x"]}, ${args["y"]})"
                }
                "double_tap" -> "Agent double-tapping target"
                "long_press" -> "Agent long-pressing target"
                "swipe" -> "Agent swiping ${args["direction"]?.jsonPrimitive?.content ?: "custom"}"
                "scroll_to" -> "Agent scrolling to '${args["query"]?.jsonPrimitive?.content ?: "target"}'"
                "input_text" -> "Agent typing text into screen"
                "press_key" -> "Agent pressing '${args["key"]?.jsonPrimitive?.content ?: "key"}'"
                "take_screenshot" -> "Agent capturing screenshot"
                "get_accessibility_tree" -> "Agent inspecting UI tree"
                "find_nodes" -> "Agent searching '${args["query"]?.jsonPrimitive?.content ?: ""}'"
                "wait_for_element" -> "Agent waiting for '${args["query"]?.jsonPrimitive?.content ?: "element"}'"
                "wait_for_idle" -> "Agent waiting for UI to settle"
                "launch_app" -> "Agent launching ${args["package_name"]?.jsonPrimitive?.content ?: "app"}"
                "open_url" -> "Agent opening URL"
                else -> "Agent executing $toolName"
            }
        }
    }
}

@Singleton
class RoomPolicyProvider @Inject constructor(
    private val policyRepository: PolicyRepository
) : PolicyProvider {
    override suspend fun getToolPolicy(toolName: String): ToolPolicyEntity? =
        policyRepository.getPolicy(toolName)

    override suspend fun isPackageBlocked(packageName: String?): Boolean =
        policyRepository.isPackageBlocked(packageName)
}

@Singleton
class RoomAuditSink @Inject constructor(
    private val auditRepository: AuditRepository
) : AuditSink {
    override suspend fun record(
        toolName: String,
        method: String,
        sanitizedArgs: String,
        responsePreview: String,
        status: String,
        durationMs: Long,
        clientIp: String
    ) {
        auditRepository.record(
            toolName = toolName,
            method = method,
            sanitizedArgs = sanitizedArgs,
            responsePreview = responsePreview,
            status = status,
            durationMs = durationMs,
            clientIp = clientIp
        )
    }
}
