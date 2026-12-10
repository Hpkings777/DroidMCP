package com.droidmcp.agent

import com.droidmcp.agent.accessibility.DeviceToolExecutor
import com.droidmcp.agent.accessibility.McpContentItem
import com.droidmcp.agent.accessibility.ToolExecutionResult
import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.security.AccessControlEngine
import com.droidmcp.agent.security.AuditSink
import com.droidmcp.agent.security.HitlPrompter
import com.droidmcp.agent.security.JsonRpcErrorException
import com.droidmcp.agent.security.PolicyProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessControlEngineTest {

    private data class RecordedAudit(val toolName: String, val status: String, val message: String)

    private fun createFixture(
        tier: ExecutionTier,
        foregroundPackage: String = "com.example.launcher",
        blockedPackages: Set<String> = setOf("com.phonepe.app", "com.google.android.apps.nbu.paisa.user"),
        disabledTools: Set<String> = emptySet(),
        hitlTimeoutSec: Int = 5,
        hitlDecisionProvider: suspend (HitlRequest) -> HitlDecision = { HitlDecision.ALLOW_ONCE }
    ): Triple<AccessControlEngine, MutableList<RecordedAudit>, MutableList<String>> {
        val audits = mutableListOf<RecordedAudit>()
        val executedTools = mutableListOf<String>()

        val engine = AccessControlEngine(
            configProvider = {
                AgentConfig(
                    executionTier = tier,
                    hitlTimeoutSec = hitlTimeoutSec
                )
            },
            policyProvider = object : PolicyProvider {
                override suspend fun getToolPolicy(toolName: String): ToolPolicyEntity? {
                    return if (toolName in disabledTools) {
                        ToolPolicyEntity(
                            toolName = toolName,
                            category = "ACTION",
                            description = "",
                            requiredPermission = "Accessibility",
                            enabled = false,
                            requiresHitl = false
                        )
                    } else {
                        null
                    }
                }

                override suspend fun isPackageBlocked(packageName: String?): Boolean =
                    packageName != null && packageName in blockedPackages
            },
            auditSink = object : AuditSink {
                override suspend fun record(
                    toolName: String,
                    method: String,
                    sanitizedArgs: String,
                    responsePreview: String,
                    status: String,
                    durationMs: Long,
                    clientIp: String
                ) {
                    audits.add(RecordedAudit(toolName, status, responsePreview))
                }
            },
            hitlPrompter = object : HitlPrompter {
                override suspend fun requestApproval(request: HitlRequest): HitlDecision =
                    hitlDecisionProvider(request)
            },
            toolExecutor = object : DeviceToolExecutor {
                override fun getForegroundPackage(): String = foregroundPackage
                override suspend fun executeTool(toolName: String, args: JsonObject): ToolExecutionResult {
                    executedTools.add(toolName)
                    return ToolExecutionResult(
                        isError = false,
                        content = listOf(McpContentItem(type = "text", text = """{"ok":true}""")),
                        summary = "OK"
                    )
                }
            }
        )
        return Triple(engine, audits, executedTools)
    }

    @Test
    fun observeOnlyBlocksTapAndLogsTierBlocked() = runTest {
        val (engine, audits, executed) = createFixture(tier = ExecutionTier.OBSERVE_ONLY)

        val result = engine.evaluateAndExecute(
            toolName = "tap",
            args = buildJsonObject { put("x", 100); put("y", 200) }
        )

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as JsonRpcErrorException
        assertEquals(AccessControlEngine.ERR_OBSERVE_ONLY, err.code)
        assertTrue(executed.isEmpty())
        assertEquals("TIER_BLOCKED", audits.last().status)
    }

    @Test
    fun privacyShieldBlocksScreenshotOnBankingPackage() = runTest {
        val (engine, audits, executed) = createFixture(
            tier = ExecutionTier.FULL_AUTONOMOUS,
            foregroundPackage = "com.phonepe.app"
        )

        val result = engine.evaluateAndExecute(
            toolName = "take_screenshot",
            args = buildJsonObject { put("scale", 0.5) }
        )

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as JsonRpcErrorException
        assertEquals(AccessControlEngine.ERR_PRIVACY_SHIELD, err.code)
        assertTrue(err.message.contains("Privacy Shield"))
        assertTrue(executed.isEmpty())
        assertEquals("PRIVACY_SHIELD", audits.last().status)
    }

    @Test
    fun disabledToolAclReturns32003() = runTest {
        val (engine, audits, executed) = createFixture(
            tier = ExecutionTier.FULL_AUTONOMOUS,
            disabledTools = setOf("swipe")
        )

        val result = engine.evaluateAndExecute(
            toolName = "swipe",
            args = buildJsonObject { put("direction", "up") }
        )

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as JsonRpcErrorException
        assertEquals(AccessControlEngine.ERR_TOOL_DISABLED, err.code)
        assertTrue(executed.isEmpty())
        assertEquals("ACL_DISABLED", audits.last().status)
    }

    @Test
    fun hitlTimeoutDefaultsToSafeDenial() = runTest {
        val (engine, audits, executed) = createFixture(
            tier = ExecutionTier.GUARDED_CONTROL,
            hitlTimeoutSec = 5,
            hitlDecisionProvider = {
                // Simulate unresponsive user beyond the 5-second timeout window
                delay(10_000L)
                HitlDecision.ALLOW_ONCE
            }
        )

        val result = engine.evaluateAndExecute(
            toolName = "tap",
            args = buildJsonObject { put("x", 300); put("y", 400) }
        )

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as JsonRpcErrorException
        assertEquals(AccessControlEngine.ERR_HITL_DENIED, err.code)
        assertTrue(executed.isEmpty())
        assertEquals("HITL_TIMEOUT", audits.last().status)
    }

    @Test
    fun allowFiveMinutesCachesApprovalForSubsequentCalls() = runTest {
        var promptCount = 0
        val (engine, _, executed) = createFixture(
            tier = ExecutionTier.GUARDED_CONTROL,
            hitlDecisionProvider = {
                promptCount++
                HitlDecision.ALLOW_5_MIN
            }
        )

        val first = engine.evaluateAndExecute("tap", buildJsonObject { put("x", 10); put("y", 20) })
        val second = engine.evaluateAndExecute("tap", buildJsonObject { put("x", 30); put("y", 40) })

        assertTrue(first.isSuccess)
        assertTrue(second.isSuccess)
        assertEquals(1, promptCount)
        assertEquals(2, executed.size)
    }
}
