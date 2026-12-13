package com.droidmcp.agent.security

import com.droidmcp.agent.accessibility.DeviceToolExecutor
import com.droidmcp.agent.accessibility.ToolExecutionResult
import com.droidmcp.agent.data.db.AuditRepository
import com.droidmcp.agent.data.db.PolicyRepository
import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.AppPrivacyMode
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.accessibility.McpContentItem
import com.droidmcp.agent.domain.McpToolSpec
import com.droidmcp.agent.domain.TokenScope
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.mcp.McpTrafficBus
import com.droidmcp.agent.mcp.TrafficStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Collections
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
    suspend fun getPackagePrivacyMode(packageName: String?): AppPrivacyMode =
        if (isPackageBlocked(packageName)) AppPrivacyMode.BLOCKED else AppPrivacyMode.FULL_CONTROL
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

    suspend fun record(
        toolName: String,
        method: String,
        sanitizedArgs: String,
        responsePreview: String,
        status: String,
        durationMs: Long,
        clientIp: String,
        tapX: Int?,
        tapY: Int?
    ) {
        record(toolName, method, sanitizedArgs, responsePreview, status, durationMs, clientIp)
    }
}

@Singleton
class AgentActivityBus internal constructor(
    private val minExecutingDwellMs: Long,
    private val clockMs: () -> Long
) {
    @Inject
    constructor() : this(
        minExecutingDwellMs = DEFAULT_MIN_EXECUTING_DWELL_MS,
        clockMs = { System.currentTimeMillis() }
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _pillState = MutableStateFlow<AgentPillState>(AgentPillState.Idle)
    val pillState: StateFlow<AgentPillState> = _pillState.asStateFlow()

    private val _temporarilyHidden = MutableStateFlow(false)
    val temporarilyHidden: StateFlow<Boolean> = _temporarilyHidden.asStateFlow()

    @Volatile
    private var autoClearJob: Job? = null

    @Volatile
    private var executingStartedMs: Long = 0L

    fun setTemporarilyHidden(hidden: Boolean) {
        _temporarilyHidden.value = hidden
    }

    fun setExecuting(toolName: String, summary: String, argsOneLiner: String = "") {
        autoClearJob?.cancel()
        autoClearJob = null
        val now = clockMs()
        executingStartedMs = now
        _pillState.value = AgentPillState.Executing(
            toolName = toolName,
            summary = summary,
            argsOneLiner = argsOneLiner,
            startedAtMs = now
        )
    }

    fun setDone(
        toolName: String,
        summary: String = "",
        durationMs: Long = 0L,
        holdMs: Long = DEFAULT_DONE_HOLD_MS
    ) {
        autoClearJob?.cancel()
        autoClearJob = null

        val current = _pillState.value
        val doneState = AgentPillState.Done(
            toolName = toolName,
            summary = summary,
            durationMs = durationMs,
            timestampMs = clockMs()
        )

        val remainingExecDwell = if (current is AgentPillState.Executing && minExecutingDwellMs > 0L) {
            (minExecutingDwellMs - (clockMs() - executingStartedMs).coerceAtLeast(0L)).coerceAtLeast(0L)
        } else {
            0L
        }

        if (remainingExecDwell > 0L) {
            val expectedExecuting = current
            autoClearJob = scope.launch {
                delay(remainingExecDwell)
                if (_pillState.value !== expectedExecuting) return@launch
                _pillState.value = doneState
                if (holdMs > 0L) {
                    delay(holdMs)
                    if (_pillState.value === doneState) {
                        _pillState.value = AgentPillState.Idle
                    }
                }
            }
        } else {
            _pillState.value = doneState
            if (holdMs > 0L) {
                autoClearJob = scope.launch {
                    delay(holdMs)
                    if (_pillState.value === doneState) {
                        _pillState.value = AgentPillState.Idle
                    }
                }
            }
        }
    }

    fun setAwaitingHitl(request: HitlRequest, onDecision: (HitlDecision) -> Unit) {
        autoClearJob?.cancel()
        autoClearJob = null
        _pillState.value = AgentPillState.AwaitingHitl(request, onDecision)
    }

    fun setError(
        code: Int,
        message: String,
        holdMs: Long = DEFAULT_ERROR_HOLD_MS
    ) {
        autoClearJob?.cancel()
        autoClearJob = null
        val errorState = AgentPillState.Error(code = code, message = message, timestampMs = clockMs())
        _pillState.value = errorState
        if (holdMs > 0L) {
            autoClearJob = scope.launch {
                delay(holdMs)
                if (_pillState.value === errorState) {
                    _pillState.value = AgentPillState.Idle
                }
            }
        }
    }

    fun setIdle() {
        autoClearJob?.cancel()
        autoClearJob = null
        _pillState.value = AgentPillState.Idle
    }

    companion object {
        const val DEFAULT_MIN_EXECUTING_DWELL_MS = 350L
        const val DEFAULT_DONE_HOLD_MS = 900L
        const val DEFAULT_ERROR_HOLD_MS = 2_600L
    }
}

class AccessControlEngine(
    private val configProvider: () -> AgentConfig,
    private val policyProvider: PolicyProvider,
    private val auditSink: AuditSink,
    private val hitlPrompter: HitlPrompter,
    private val toolExecutor: DeviceToolExecutor,
    private val activityBus: AgentActivityBus = AgentActivityBus(),
    private val trafficBus: McpTrafficBus = McpTrafficBus(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val macroLookup: suspend (String) -> com.droidmcp.agent.data.db.MacroEntity? = { null }
) {
    private val temporaryApprovals = ConcurrentHashMap<String, Long>()
    private val activeExecutionJobs: MutableSet<Job> = Collections.newSetFromMap(ConcurrentHashMap())

    fun cancelAllActiveExecutions() {
        activeExecutionJobs.forEach { job ->
            runCatching { job.cancel(CancellationException("Halted by Panic Stop")) }
        }
        activeExecutionJobs.clear()
    }

    private data class ParsedBatchStep(
        val tool: String,
        val spec: McpToolSpec,
        val args: JsonObject,
        val policy: ToolPolicyEntity?,
        val effectiveMutating: Boolean
    )

    suspend fun evaluateAndExecute(
        toolName: String,
        args: JsonObject,
        clientIp: String = "127.0.0.1",
        method: String = "tools/call",
        tokenScope: TokenScope = TokenScope.FULL_CONTROL
    ): Result<ToolExecutionResult> {
        val currentJob = currentCoroutineContext()[Job]
        if (currentJob != null) activeExecutionJobs.add(currentJob)
        return try {
            evaluateAndExecuteInternal(
                toolName = toolName,
                args = args,
                clientIp = clientIp,
                method = method,
                tokenScope = tokenScope
            )
        } finally {
            if (currentJob != null) activeExecutionJobs.remove(currentJob)
        }
    }

    private suspend fun evaluateAndExecuteInternal(
        toolName: String,
        args: JsonObject,
        clientIp: String,
        method: String,
        tokenScope: TokenScope
    ): Result<ToolExecutionResult> {
        val startMs = clockMs()
        val sanitizedArgs = sanitizeArgs(args)
        val initialTapCoords = extractTapCoordsFromArgs(toolName, args)
        val trafficId = trafficBus.onCallStarted(
            toolName = toolName,
            method = method,
            clientIp = clientIp,
            sanitizedArgs = sanitizedArgs,
            summary = buildHumanSummary(toolName, args),
            tapX = initialTapCoords?.first,
            tapY = initialTapCoords?.second
        )
        val spec = McpToolCatalog.find(toolName)
            ?: return failAndLog(
                code = ERR_METHOD_NOT_FOUND,
                message = "Unknown MCP tool: $toolName",
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "UNKNOWN_TOOL",
                startMs = startMs,
                clientIp = clientIp,
                trafficId = trafficId,
                trafficStatus = TrafficStatus.ERROR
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
                clientIp = clientIp,
                trafficId = trafficId,
                trafficStatus = TrafficStatus.BLOCKED
            )
        }

        // Composite batch execution path with full per-step policy & mid-batch Privacy Shield checks
        if (toolName == "batch_actions" || toolName == "run_steps") {
            return executeBatchActions(
                batchPolicy = policy,
                batchSpec = spec,
                args = args,
                sanitizedArgs = sanitizedArgs,
                clientIp = clientIp,
                method = method,
                startMs = startMs,
                trafficId = trafficId,
                tokenScope = tokenScope
            )
        }

        // Recorded macro replay: expands saved steps and executes safely through batch gate
        if (toolName == "run_macro") {
            val macroName = args["name"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (macroName.isBlank()) {
                return failAndLog(
                    code = ERR_INVALID_PARAMS,
                    message = "Missing required argument 'name' for run_macro.",
                    toolName = "run_macro",
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "INVALID_PARAMS",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.ERROR
                )
            }
            val macro = macroLookup(macroName)
                ?: return failAndLog(
                    code = ERR_INVALID_PARAMS,
                    message = "Recorded macro '$macroName' not found. Call list_macros to view available macros.",
                    toolName = "run_macro",
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "MACRO_NOT_FOUND",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.ERROR
                )
            val steps = com.droidmcp.agent.mcp.MacroRecorder.decodeSteps(macro.stepsJson)
            val expandedArgs = buildJsonObject {
                put("stop_on_error", args["stop_on_error"]?.jsonPrimitive?.booleanOrNull ?: true)
                put("steps", kotlinx.serialization.json.buildJsonArray {
                    steps.forEach { step ->
                        add(
                            buildJsonObject {
                                put("tool", step.tool)
                                put("arguments", com.droidmcp.agent.mcp.MacroRecorder.parseStepArgs(step.argsJson))
                            }
                        )
                    }
                })
            }
            return executeBatchActions(
                batchPolicy = policy,
                batchSpec = spec,
                args = expandedArgs,
                sanitizedArgs = sanitizedArgs,
                clientIp = clientIp,
                method = method,
                startMs = startMs,
                trafficId = trafficId,
                tokenScope = tokenScope
            )
        }

        val config = configProvider()
        val effectiveMutating = isEffectivelyMutating(toolName, spec, args)

        // 2. Scoped Bearer Token check (READ_ONLY tokens cannot execute mutating tools)
        if (tokenScope == TokenScope.READ_ONLY && effectiveMutating) {
            return failAndLog(
                code = ERR_OBSERVE_ONLY,
                message = "Blocked: Read-Only scoped bearer token cannot run mutating tool '$toolName'.",
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "TOKEN_SCOPE_BLOCKED",
                startMs = startMs,
                clientIp = clientIp,
                trafficId = trafficId,
                trafficStatus = TrafficStatus.BLOCKED
            )
        }

        // 3. 3-Tier Per-App Privacy Matrix check (BLOCKED vs READ_ONLY vs FULL_CONTROL)
        val foregroundPkg = toolExecutor.getForegroundPackage()
        val privacyMode = policyProvider.getPackagePrivacyMode(foregroundPkg)
        if (privacyMode == AppPrivacyMode.BLOCKED && (spec.isPrivacySensitive || effectiveMutating)) {
            return failAndLog(
                code = ERR_PRIVACY_SHIELD,
                message = "Blocked by Privacy Shield (${foregroundPkg ?: "protected"} — Completely Blocked)",
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "PRIVACY_SHIELD",
                startMs = startMs,
                clientIp = clientIp,
                trafficId = trafficId,
                trafficStatus = TrafficStatus.BLOCKED
            )
        }
        if (privacyMode == AppPrivacyMode.READ_ONLY && effectiveMutating) {
            return failAndLog(
                code = ERR_PRIVACY_SHIELD,
                message = "Blocked by Read-Only Privacy Shield (${foregroundPkg ?: "protected"}): mutating tool '$toolName' denied.",
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "PRIVACY_SHIELD_RO",
                startMs = startMs,
                clientIp = clientIp,
                trafficId = trafficId,
                trafficStatus = TrafficStatus.BLOCKED
            )
        }

        // 4. Execution Tier & HITL Policy enforcement
        if (config.executionTier == ExecutionTier.OBSERVE_ONLY && effectiveMutating) {
            return failAndLog(
                code = ERR_OBSERVE_ONLY,
                message = "Blocked by OBSERVE_ONLY execution tier: '$toolName' is a mutating action.",
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "TIER_BLOCKED",
                startMs = startMs,
                clientIp = clientIp,
                trafficId = trafficId,
                trafficStatus = TrafficStatus.BLOCKED
            )
        }

        val toolRequiresHitl = policy?.requiresHitl ?: spec.defaultRequiresHitl
        val matchedKeyword = findMatchedSensitiveKeyword(args, config.hitlSensitiveKeywords)
        val containsSensitiveKeyword = matchedKeyword != null
        val needsHitl = when (config.executionTier) {
            ExecutionTier.OBSERVE_ONLY -> toolRequiresHitl || containsSensitiveKeyword
            ExecutionTier.GUARDED_CONTROL -> effectiveMutating || toolRequiresHitl || containsSensitiveKeyword
            ExecutionTier.FULL_AUTONOMOUS -> toolRequiresHitl || containsSensitiveKeyword
        }

        // Sensitive keyword triggers ALWAYS require fresh confirmation (never bypassed by 5-min approval)
        if (needsHitl && (containsSensitiveKeyword || !hasActiveTempApproval(toolName))) {
            val timeoutSec = config.hitlTimeoutSec.coerceIn(5, 120)
            val baseSummary = buildHumanSummary(toolName, args)
            val hitlSummary = if (matchedKeyword != null) {
                "Sensitive action ('$matchedKeyword'): $baseSummary"
            } else {
                baseSummary
            }
            val request = HitlRequest(
                requestId = UUID.randomUUID().toString(),
                toolName = toolName,
                summary = hitlSummary,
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
                        clientIp = clientIp,
                        trafficId = trafficId,
                        trafficStatus = TrafficStatus.BLOCKED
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
            val tapCoords = initialTapCoords ?: extractTapCoordsFromResult(toolName, result)
            auditSink.record(
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                responsePreview = result.summary,
                status = if (result.isError) "TOOL_ERROR" else "OK",
                durationMs = duration,
                clientIp = clientIp,
                tapX = tapCoords?.first,
                tapY = tapCoords?.second
            )
            trafficBus.onCallFinished(
                eventId = trafficId,
                status = if (result.isError) TrafficStatus.ERROR else TrafficStatus.OK,
                summary = result.summary,
                durationMs = duration,
                tapX = tapCoords?.first,
                tapY = tapCoords?.second
            )
            if (result.isError) {
                activityBus.setError(ERR_INTERNAL, result.summary.ifBlank { "$toolName failed" })
            } else {
                activityBus.setDone(toolName = toolName, summary = result.summary, durationMs = duration)
            }
            Result.success(result)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val errMsg = "Tool execution failed: ${e.message ?: "unknown error"}"
            activityBus.setError(ERR_INTERNAL, errMsg)
            failAndLog(
                code = ERR_INTERNAL,
                message = errMsg,
                toolName = toolName,
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "EXCEPTION",
                startMs = startMs,
                clientIp = clientIp,
                trafficId = trafficId,
                trafficStatus = TrafficStatus.ERROR
            )
        }
    }

    private suspend fun executeBatchActions(
        batchPolicy: ToolPolicyEntity?,
        batchSpec: McpToolSpec,
        args: JsonObject,
        sanitizedArgs: String,
        clientIp: String,
        method: String,
        startMs: Long,
        trafficId: String,
        tokenScope: TokenScope = TokenScope.FULL_CONTROL
    ): Result<ToolExecutionResult> {
        val rawSteps = args["steps"] as? JsonArray
            ?: return failAndLog(
                code = ERR_INVALID_PARAMS,
                message = "Missing or invalid 'steps' array for batch_actions.",
                toolName = "batch_actions",
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "INVALID_PARAMS",
                startMs = startMs,
                clientIp = clientIp,
                trafficId = trafficId,
                trafficStatus = TrafficStatus.ERROR
            )

        if (rawSteps.isEmpty() || rawSteps.size > MAX_BATCH_STEPS) {
            return failAndLog(
                code = ERR_INVALID_PARAMS,
                message = "batch_actions requires between 1 and $MAX_BATCH_STEPS steps (received ${rawSteps.size}).",
                toolName = "batch_actions",
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "INVALID_PARAMS",
                startMs = startMs,
                clientIp = clientIp,
                trafficId = trafficId,
                trafficStatus = TrafficStatus.ERROR
            )
        }

        val stopOnError = args["stop_on_error"]?.jsonPrimitive?.booleanOrNull ?: true
        val config = configProvider()
        val parsedSteps = mutableListOf<ParsedBatchStep>()

        // Pre-validate every step against catalog, ACL, TokenScope, Tier, and initial 3-Tier Privacy Matrix
        val initialForeground = toolExecutor.getForegroundPackage()
        val initialPrivacyMode = policyProvider.getPackagePrivacyMode(initialForeground)

        for ((index, element) in rawSteps.withIndex()) {
            val stepObj = element as? JsonObject
                ?: return failAndLog(
                    code = ERR_INVALID_PARAMS,
                    message = "Batch step #${index + 1} must be a JSON object.",
                    toolName = "batch_actions",
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "INVALID_PARAMS",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.ERROR
                )
            val stepTool = stepObj["tool"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (stepTool.isBlank()) {
                return failAndLog(
                    code = ERR_INVALID_PARAMS,
                    message = "Batch step #${index + 1} is missing 'tool'.",
                    toolName = "batch_actions",
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "INVALID_PARAMS",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.ERROR
                )
            }
            if (stepTool == "batch_actions" || stepTool == "run_steps" || stepTool == "run_macro") {
                return failAndLog(
                    code = ERR_INVALID_PARAMS,
                    message = "Nested batch/macro calls ('$stepTool') are not permitted (step #${index + 1}).",
                    toolName = batchSpec.name,
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "INVALID_PARAMS",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.ERROR
                )
            }
            val stepSpec = McpToolCatalog.find(stepTool)
                ?: return failAndLog(
                    code = ERR_METHOD_NOT_FOUND,
                    message = "Unknown MCP tool in batch step #${index + 1}: $stepTool",
                    toolName = "batch_actions",
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "UNKNOWN_TOOL",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.ERROR
                )

            val rawStepArgs = stepObj["arguments"]
            val stepArgs = when (rawStepArgs) {
                is JsonObject -> rawStepArgs
                is JsonPrimitive -> if (rawStepArgs.isString) {
                    val trimmed = rawStepArgs.content.trim()
                    if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                        runCatching { Json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                    } else null
                } else null
                else -> null
            } ?: JsonObject(emptyMap())
            val stepPolicy = policyProvider.getToolPolicy(stepTool)
            val stepEnabled = stepPolicy?.enabled ?: stepSpec.defaultEnabled
            if (!stepEnabled) {
                return failAndLog(
                    code = ERR_TOOL_DISABLED,
                    message = "Batch blocked: tool '$stepTool' (step #${index + 1}) is disabled by user ACL.",
                    toolName = "batch_actions",
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "ACL_DISABLED",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.BLOCKED
                )
            }

            val stepMutating = isEffectivelyMutating(stepTool, stepSpec, stepArgs)
            if (tokenScope == TokenScope.READ_ONLY && stepMutating) {
                return failAndLog(
                    code = ERR_OBSERVE_ONLY,
                    message = "Blocked: Read-Only scoped bearer token cannot run mutating step #${index + 1} ('$stepTool').",
                    toolName = batchSpec.name,
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "TOKEN_SCOPE_BLOCKED",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.BLOCKED
                )
            }

            if (initialPrivacyMode == AppPrivacyMode.BLOCKED && (stepSpec.isPrivacySensitive || stepMutating)) {
                return failAndLog(
                    code = ERR_PRIVACY_SHIELD,
                    message = "Blocked by Privacy Shield (${initialForeground ?: "protected"}) before step #${index + 1} ($stepTool)",
                    toolName = batchSpec.name,
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "PRIVACY_SHIELD",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.BLOCKED
                )
            }
            if (initialPrivacyMode == AppPrivacyMode.READ_ONLY && stepMutating) {
                return failAndLog(
                    code = ERR_PRIVACY_SHIELD,
                    message = "Blocked by Read-Only Privacy Shield (${initialForeground ?: "protected"}) before mutating step #${index + 1} ($stepTool)",
                    toolName = batchSpec.name,
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "PRIVACY_SHIELD_RO",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.BLOCKED
                )
            }

            if (config.executionTier == ExecutionTier.OBSERVE_ONLY && stepMutating) {
                return failAndLog(
                    code = ERR_OBSERVE_ONLY,
                    message = "Blocked by OBSERVE_ONLY execution tier: batch step #${index + 1} ('$stepTool') is mutating.",
                    toolName = batchSpec.name,
                    method = method,
                    sanitizedArgs = sanitizedArgs,
                    status = "TIER_BLOCKED",
                    startMs = startMs,
                    clientIp = clientIp,
                    trafficId = trafficId,
                    trafficStatus = TrafficStatus.BLOCKED
                )
            }

            parsedSteps += ParsedBatchStep(
                tool = stepTool,
                spec = stepSpec,
                args = stepArgs,
                policy = stepPolicy,
                effectiveMutating = stepMutating
            )
        }

        // Consolidated single HITL prompt for the entire batch
        val batchRequiresHitl = batchPolicy?.requiresHitl ?: batchSpec.defaultRequiresHitl
        var batchHasSensitiveKeyword = false
        val anyStepRequiresHitl = parsedSteps.any { step ->
            val perToolHitl = step.policy?.requiresHitl ?: step.spec.defaultRequiresHitl
            val sensitive = findMatchedSensitiveKeyword(step.args, config.hitlSensitiveKeywords) != null
            if (sensitive) batchHasSensitiveKeyword = true
            when (config.executionTier) {
                ExecutionTier.OBSERVE_ONLY -> perToolHitl || sensitive
                ExecutionTier.GUARDED_CONTROL -> step.effectiveMutating || perToolHitl || sensitive
                ExecutionTier.FULL_AUTONOMOUS -> perToolHitl || sensitive
            }
        }
        val needsBatchHitl = batchRequiresHitl || anyStepRequiresHitl

        if (needsBatchHitl && (batchHasSensitiveKeyword || !hasActiveTempApproval("batch_actions"))) {
            val timeoutSec = config.hitlTimeoutSec.coerceIn(5, 120)
            val chainPreview = parsedSteps.joinToString(" → ") { it.tool }
            val request = HitlRequest(
                requestId = UUID.randomUUID().toString(),
                toolName = "batch_actions",
                summary = "Batch (${parsedSteps.size} steps): $chainPreview",
                argsPreview = parsedSteps.mapIndexed { i, step ->
                    "${i + 1}. ${step.tool}(${formatArgsOneLiner(sanitizeArgs(step.args))})"
                }.joinToString(" | ").take(240),
                timeoutSec = timeoutSec,
                createdAtMs = clockMs()
            )
            val decision = withTimeoutOrNull(timeoutSec * 1_000L) {
                hitlPrompter.requestApproval(request)
            } ?: HitlDecision.TIMEOUT

            when (decision) {
                HitlDecision.ALLOW_ONCE -> Unit
                HitlDecision.ALLOW_5_MIN -> {
                    temporaryApprovals["batch_actions"] = clockMs() + FIVE_MINUTES_MS
                }
                HitlDecision.DENY, HitlDecision.TIMEOUT -> {
                    val status = if (decision == HitlDecision.TIMEOUT) "HITL_TIMEOUT" else "HITL_DENIED"
                    val msg = if (decision == HitlDecision.TIMEOUT) {
                        "Safe denial: HITL approval timed out after ${timeoutSec}s for batch_actions"
                    } else {
                        "Batch (${parsedSteps.size} steps) denied by user"
                    }
                    activityBus.setIdle()
                    return failAndLog(
                        code = ERR_HITL_DENIED,
                        message = msg,
                        toolName = "batch_actions",
                        method = method,
                        sanitizedArgs = sanitizedArgs,
                        status = status,
                        startMs = startMs,
                        clientIp = clientIp,
                        trafficId = trafficId,
                        trafficStatus = TrafficStatus.BLOCKED
                    )
                }
            }
        }

        // Execute steps sequentially with live mid-batch Privacy Shield re-checks
        val stepSummaries = mutableListOf<JsonObject>()
        val forwardedImages = mutableListOf<McpContentItem>()
        var hadError = false
        var completedCount = 0

        return try {
            for ((idx, step) in parsedSteps.withIndex()) {
                // Re-check 3-Tier Privacy Matrix before every step in case foreground changed mid-batch
                val liveFg = toolExecutor.getForegroundPackage()
                val liveMode = policyProvider.getPackagePrivacyMode(liveFg)
                if (liveMode == AppPrivacyMode.BLOCKED && (step.spec.isPrivacySensitive || step.effectiveMutating)) {
                    return failAndLog(
                        code = ERR_PRIVACY_SHIELD,
                        message = "Batch halted at step #${idx + 1} (${step.tool}): Blocked by Privacy Shield (${liveFg ?: "protected"})",
                        toolName = batchSpec.name,
                        method = method,
                        sanitizedArgs = sanitizedArgs,
                        status = "PRIVACY_SHIELD",
                        startMs = startMs,
                        clientIp = clientIp,
                        trafficId = trafficId,
                        trafficStatus = TrafficStatus.BLOCKED
                    )
                }
                if (liveMode == AppPrivacyMode.READ_ONLY && step.effectiveMutating) {
                    return failAndLog(
                        code = ERR_PRIVACY_SHIELD,
                        message = "Batch halted at step #${idx + 1} (${step.tool}): Blocked by Read-Only Privacy Shield (${liveFg ?: "protected"})",
                        toolName = batchSpec.name,
                        method = method,
                        sanitizedArgs = sanitizedArgs,
                        status = "PRIVACY_SHIELD_RO",
                        startMs = startMs,
                        clientIp = clientIp,
                        trafficId = trafficId,
                        trafficStatus = TrafficStatus.BLOCKED
                    )
                }

                activityBus.setExecuting(
                    toolName = "batch_actions",
                    summary = "Batch ${idx + 1}/${parsedSteps.size}: ${step.tool}",
                    argsOneLiner = formatArgsOneLiner(sanitizeArgs(step.args))
                )

                val stepStart = clockMs()
                val stepRes = toolExecutor.executeTool(step.tool, step.args)
                val stepDuration = (clockMs() - stepStart).coerceAtLeast(0L)
                completedCount++

                val firstText = stepRes.content.firstOrNull { it.type == "text" }?.text.orEmpty()
                stepRes.content.filter { it.type == "image" }.forEach { forwardedImages += it }

                stepSummaries += buildJsonObject {
                    put("index", idx)
                    put("tool", step.tool)
                    put("ok", !stepRes.isError)
                    put("duration_ms", stepDuration)
                    put("summary", stepRes.summary)
                    if (firstText.isNotBlank()) {
                        put("output", firstText.take(2_000))
                    }
                }

                if (stepRes.isError) {
                    hadError = true
                    if (stopOnError) break
                }
            }

            val totalDuration = (clockMs() - startMs).coerceAtLeast(0L)
            val aggregatePayload = buildJsonObject {
                put("completed", completedCount)
                put("total_steps", parsedSteps.size)
                put("all_succeeded", !hadError && completedCount == parsedSteps.size)
                put("stop_on_error", stopOnError)
                put("total_duration_ms", totalDuration)
                put("steps", buildJsonArray { stepSummaries.forEach { add(it) } })
            }.toString()

            val summary = "Batch $completedCount/${parsedSteps.size} steps (${if (hadError) "partial error" else "ok"}, ${totalDuration}ms)"
            val contentItems = buildList {
                addAll(forwardedImages)
                add(McpContentItem(type = "text", text = aggregatePayload))
            }
            val result = ToolExecutionResult(
                isError = hadError,
                content = contentItems,
                summary = summary
            )

            auditSink.record(
                toolName = "batch_actions",
                method = method,
                sanitizedArgs = sanitizedArgs,
                responsePreview = summary,
                status = if (hadError) "TOOL_ERROR" else "OK",
                durationMs = totalDuration,
                clientIp = clientIp
            )
            trafficBus.onCallFinished(
                eventId = trafficId,
                status = if (hadError) TrafficStatus.ERROR else TrafficStatus.OK,
                summary = summary,
                durationMs = totalDuration
            )
            if (hadError) {
                activityBus.setError(ERR_INTERNAL, summary)
            } else {
                activityBus.setDone(
                    toolName = "batch_actions",
                    summary = "${completedCount}/${parsedSteps.size} done",
                    durationMs = totalDuration
                )
            }
            Result.success(result)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val errMsg = "Batch execution failed: ${e.message ?: "unknown error"}"
            activityBus.setError(ERR_INTERNAL, errMsg)
            failAndLog(
                code = ERR_INTERNAL,
                message = errMsg,
                toolName = "batch_actions",
                method = method,
                sanitizedArgs = sanitizedArgs,
                status = "EXCEPTION",
                startMs = startMs,
                clientIp = clientIp,
                trafficId = trafficId,
                trafficStatus = TrafficStatus.ERROR
            )
        }
    }

    private fun isEffectivelyMutating(toolName: String, spec: McpToolSpec, args: JsonObject): Boolean {
        return spec.isMutating ||
            (toolName == "clipboard_io" && args["action"]?.jsonPrimitive?.content?.equals("write", ignoreCase = true) == true)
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
        clientIp: String,
        trafficId: String? = null,
        trafficStatus: TrafficStatus = TrafficStatus.ERROR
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
        if (trafficId != null) {
            trafficBus.onCallFinished(
                eventId = trafficId,
                status = trafficStatus,
                summary = message,
                durationMs = duration
            )
        }
        return Result.failure(JsonRpcErrorException(code, message))
    }

    companion object {
        const val ERR_METHOD_NOT_FOUND = -32601
        const val ERR_INVALID_PARAMS = -32602
        const val ERR_INTERNAL = -32603
        const val ERR_TOOL_DISABLED = -32003
        const val ERR_PRIVACY_SHIELD = -32004
        const val ERR_OBSERVE_ONLY = -32005
        const val ERR_HITL_DENIED = -32006

        const val MAX_BATCH_STEPS = 12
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

        fun containsSensitiveKeywordText(
            text: String,
            extraKeywords: List<String> = emptyList()
        ): Boolean = findMatchedSensitiveKeywordText(text, extraKeywords) != null

        fun findMatchedSensitiveKeywordText(
            text: String,
            extraKeywords: List<String> = emptyList()
        ): String? {
            if (text.isBlank()) return null
            for (i in SENSITIVE_KEYWORDS.indices) {
                if (SENSITIVE_KEYWORD_REGEXES[i].containsMatchIn(text)) {
                    return SENSITIVE_KEYWORDS[i]
                }
            }
            for (kw in extraKeywords) {
                val clean = kw.trim()
                if (clean.isEmpty()) continue
                val regex = Regex("""\b${Regex.escape(clean)}\b""", RegexOption.IGNORE_CASE)
                if (regex.containsMatchIn(text)) return clean
            }
            return null
        }

        fun hasSensitiveKeyword(
            args: JsonObject,
            extraKeywords: List<String> = emptyList()
        ): Boolean = findMatchedSensitiveKeyword(args, extraKeywords) != null

        fun findMatchedSensitiveKeyword(
            args: JsonObject,
            extraKeywords: List<String> = emptyList()
        ): String? {
            for ((k, v) in args) {
                findMatchedSensitiveKeywordText(k, extraKeywords)?.let { return it }
                val rawValue = runCatching { v.jsonPrimitive.content }.getOrElse { v.toString() }
                findMatchedSensitiveKeywordText(rawValue, extraKeywords)?.let { return it }
            }
            return null
        }

        private fun extractTapCoordsFromArgs(toolName: String, args: JsonObject): Pair<Int, Int>? {
            if (toolName !in setOf("tap", "double_tap", "long_press", "swipe")) return null
            val x = args["x"]?.jsonPrimitive?.intOrNull ?: args["start_x"]?.jsonPrimitive?.intOrNull
            val y = args["y"]?.jsonPrimitive?.intOrNull ?: args["start_y"]?.jsonPrimitive?.intOrNull
            return if (x != null && y != null) x to y else null
        }

        private fun extractTapCoordsFromResult(toolName: String, result: ToolExecutionResult): Pair<Int, Int>? {
            if (toolName !in setOf("click_node", "tap", "double_tap", "long_press")) return null
            val raw = result.content.firstOrNull { it.type == "text" }?.text ?: return null
            val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
            val x = obj["x"]?.jsonPrimitive?.intOrNull
            val y = obj["y"]?.jsonPrimitive?.intOrNull
            return if (x != null && y != null) x to y else null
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
                "get_current_activity" -> "Checking foreground screen"
                "extract_screen_text" -> "Reading visible screen text"
                "click_node" -> {
                    val target = args["text"]?.jsonPrimitive?.content
                        ?: args["desc"]?.jsonPrimitive?.content
                        ?: args["id"]?.jsonPrimitive?.content
                        ?: args["node_id"]?.jsonPrimitive?.content
                        ?: "target"
                    "Clicking '$target'"
                }
                "clear_and_type" -> "Replacing text in input field"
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
                "open_system_settings" -> "Opening ${args["panel"]?.jsonPrimitive?.content ?: "system"} settings"
                "open_panel" -> "Opening ${args["panel"]?.jsonPrimitive?.content ?: "system"} shade"
                "media_control" -> "Media: ${args["action"]?.jsonPrimitive?.content ?: "control"}"
                "set_volume" -> "Adjusting ${args["stream"]?.jsonPrimitive?.content ?: "media"} volume"
                "toggle_flashlight" -> "Toggling flashlight"
                "set_brightness" -> "Adjusting screen brightness"
                "wake_screen" -> "Waking screen"
                "dismiss_notification" -> "Dismissing notification"
                "reply_notification" -> "Replying to notification"
                "set_alarm_or_timer" -> "Setting ${args["type"]?.jsonPrimitive?.content ?: "alarm/timer"}"
                "share_content" -> "Sharing text content"
                "haptic_feedback" -> "Triggering haptic cue"
                "show_toast" -> "Showing on-screen toast"
                "batch_actions", "run_steps" -> {
                    val count = (args["steps"] as? JsonArray)?.size ?: 0
                    "Agent running $count-step sequence"
                }
                "run_macro" -> "Running macro '${args["name"]?.jsonPrimitive?.content ?: "saved"}'"
                "wait_for_ui" -> "Waiting for UI state"
                "open_uri" -> "Opening URI"
                "save_file_to_downloads" -> "Saving file to Downloads"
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

    override suspend fun getPackagePrivacyMode(packageName: String?): AppPrivacyMode =
        policyRepository.getPackagePrivacyMode(packageName)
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
        record(toolName, method, sanitizedArgs, responsePreview, status, durationMs, clientIp, null, null)
    }

    override suspend fun record(
        toolName: String,
        method: String,
        sanitizedArgs: String,
        responsePreview: String,
        status: String,
        durationMs: Long,
        clientIp: String,
        tapX: Int?,
        tapY: Int?
    ) {
        auditRepository.record(
            toolName = toolName,
            method = method,
            sanitizedArgs = sanitizedArgs,
            responsePreview = responsePreview,
            status = status,
            durationMs = durationMs,
            clientIp = clientIp,
            tapX = tapX,
            tapY = tapY
        )
    }
}
