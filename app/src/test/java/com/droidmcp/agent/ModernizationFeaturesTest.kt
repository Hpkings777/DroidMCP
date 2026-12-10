package com.droidmcp.agent

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import com.droidmcp.agent.accessibility.AccessibilityTreeCache
import com.droidmcp.agent.accessibility.DeviceAutomationBridge
import com.droidmcp.agent.accessibility.DeviceToolExecutor
import com.droidmcp.agent.accessibility.McpContentItem
import com.droidmcp.agent.accessibility.NodeBounds
import com.droidmcp.agent.accessibility.RawUiNode
import com.droidmcp.agent.accessibility.ToolExecutionResult
import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.mcp.McpClientPreset
import com.droidmcp.agent.mcp.McpClientPresets
import com.droidmcp.agent.mcp.McpTrafficBus
import com.droidmcp.agent.mcp.QrCodeMatrixEncoder
import com.droidmcp.agent.mcp.TrafficStatus
import com.droidmcp.agent.security.AccessControlEngine
import com.droidmcp.agent.security.AuditSink
import com.droidmcp.agent.security.HitlPrompter
import com.droidmcp.agent.security.JsonRpcErrorException
import com.droidmcp.agent.security.PolicyProvider
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ModernizationFeaturesTest {

    // --- 1. Accessibility Tree Cache ---

    @Test
    fun accessibilityTreeCache_hitsWithinTtl_andInvalidatesOnEventOrForceRefresh() {
        val cache = AccessibilityTreeCache(ttlMs = 250L)
        var captureCount = 0
        val sampleNode = listOf(
            RawUiNode(className = "android.widget.Button", text = "Continue", bounds = NodeBounds.of(0, 0, 100, 50))
        )

        val (_, hit1) = cache.getOrCapture(maxDepth = 20, eventVersion = 1L, nowMs = 1_000L) {
            captureCount++
            sampleNode
        }
        assertFalse(hit1)
        assertEquals(1, captureCount)

        // Within 250ms TTL & same eventVersion -> cache hit
        val (_, hit2) = cache.getOrCapture(maxDepth = 16, eventVersion = 1L, nowMs = 1_150L) {
            captureCount++
            sampleNode
        }
        assertTrue(hit2)
        assertEquals(1, captureCount)

        // forceRefresh = true -> bypasses cache
        val (_, hit3) = cache.getOrCapture(maxDepth = 16, eventVersion = 1L, forceRefresh = true, nowMs = 1_160L) {
            captureCount++
            sampleNode
        }
        assertFalse(hit3)
        assertEquals(2, captureCount)

        // Event version bump -> invalidates immediately even within 10ms
        val (_, hit4) = cache.getOrCapture(maxDepth = 16, eventVersion = 2L, nowMs = 1_170L) {
            captureCount++
            sampleNode
        }
        assertFalse(hit4)
        assertEquals(3, captureCount)

        // TTL expiry (> 250ms later) -> cache miss
        val (_, hit5) = cache.getOrCapture(maxDepth = 16, eventVersion = 2L, nowMs = 1_500L) {
            captureCount++
            sampleNode
        }
        assertFalse(hit5)
        assertEquals(4, captureCount)

        // Explicit invalidate() -> cache miss
        cache.invalidate()
        val (_, hit6) = cache.getOrCapture(maxDepth = 16, eventVersion = 2L, nowMs = 1_510L) {
            captureCount++
            sampleNode
        }
        assertFalse(hit6)
        assertEquals(5, captureCount)
    }

    // --- 2. Cropped & Max-Dimension Screenshots ---

    @Test
    fun encodeScreenshotBitmap_cropsAdjustsStatusBarRedactionAndCapsMaxDimension() {
        val src = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        // Crop region starts at y=20 with height 200; status bar height is 50 -> top 30px of crop should be black
        val crop = DeviceAutomationBridge.ScreenshotCropRect(x = 50, y = 20, width = 300, height = 200)
        val result = DeviceAutomationBridge.encodeScreenshotBitmap(
            rawBitmap = src,
            scale = 1.0f,
            quality = 80,
            format = "png",
            redactStatusBar = true,
            statusBarHeightPx = 50,
            crop = crop,
            maxDimension = 150
        )

        assertFalse(result.isError)
        val meta = Json.parseToJsonElement(result.content.first { it.type == "text" }.text!!).jsonObject
        assertEquals(true, meta["cropped"]!!.jsonPrimitive.boolean)
        assertEquals(150, meta["width"]!!.jsonPrimitive.int)
        assertEquals(100, meta["height"]!!.jsonPrimitive.int)
        assertEquals(400, meta["original_width"]!!.jsonPrimitive.int)
        assertEquals(800, meta["original_height"]!!.jsonPrimitive.int)
        assertEquals("image/png", meta["mimeType"]!!.jsonPrimitive.content)

        // Verify cropBitmap clamps out-of-bounds dimensions safely
        val smallSrc = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val (clamped, top) = DeviceAutomationBridge.cropBitmap(
            smallSrc,
            DeviceAutomationBridge.ScreenshotCropRect(x = 80, y = 90, width = 500, height = 500)
        )
        assertEquals(20, clamped.width)
        assertEquals(10, clamped.height)
        assertEquals(90, top)
        if (clamped !== smallSrc) clamped.recycle()
        smallSrc.recycle()
    }

    // --- 3. Composite batch_actions Tool & Consolidated HITL + Mid-Batch Privacy Shield ---

    @Test
    fun batchActions_executesOrderedStepsWithSingleConsolidatedHitlPrompt() = runTest {
        var hitlPrompts = 0
        val executedTools = mutableListOf<String>()
        val trafficBus = McpTrafficBus()

        val engine = buildTestEngine(
            tier = ExecutionTier.GUARDED_CONTROL,
            trafficBus = trafficBus,
            onHitl = { req ->
                hitlPrompts++
                assertTrue(req.summary.contains("tap"))
                assertTrue(req.summary.contains("input_text"))
                HitlDecision.ALLOW_ONCE
            },
            onExecute = { tool, _ ->
                executedTools += tool
                if (tool == "take_screenshot") {
                    ToolExecutionResult(
                        isError = false,
                        content = listOf(
                            McpContentItem(type = "image", data = "AAAA", mimeType = "image/webp"),
                            McpContentItem(type = "text", text = """{"ok":true}""")
                        ),
                        summary = "Captured test screenshot"
                    )
                } else {
                    ToolExecutionResult(
                        isError = false,
                        content = listOf(McpContentItem(type = "text", text = """{"ok":true}""")),
                        summary = "Executed $tool"
                    )
                }
            }
        )

        val batchArgs = buildJsonObject {
            put("steps", buildJsonArray {
                add(buildJsonObject {
                    put("tool", "tap")
                    putJsonObject("arguments") { put("x", 100); put("y", 200) }
                })
                add(buildJsonObject {
                    put("tool", "input_text")
                    putJsonObject("arguments") { put("text", "hello") }
                })
                add(buildJsonObject {
                    put("tool", "take_screenshot")
                    putJsonObject("arguments") { put("format", "webp") }
                })
            })
            put("stop_on_error", true)
        }

        val res = engine.evaluateAndExecute("batch_actions", batchArgs)
        assertTrue(res.isSuccess)
        assertEquals(1, hitlPrompts) // Consolidated single prompt!
        assertEquals(listOf("tap", "input_text", "take_screenshot"), executedTools)

        val exec = res.getOrThrow()
        assertEquals(1, exec.content.count { it.type == "image" }) // Image forwarded!
        val payload = Json.parseToJsonElement(exec.content.first { it.type == "text" }.text!!).jsonObject
        assertEquals(3, payload["completed"]!!.jsonPrimitive.int)
        assertEquals(true, payload["all_succeeded"]!!.jsonPrimitive.boolean)
        assertEquals(3, payload["steps"]!!.jsonArray.size)

        // Verify live traffic bus recorded completion
        val liveEvent = trafficBus.events.value.first()
        assertEquals("batch_actions", liveEvent.toolName)
        assertEquals(TrafficStatus.OK, liveEvent.status)
    }

    @Test
    fun batchActions_rejectsNestedBatch_observeOnlyMutating_andMidBatchPrivacyShield() = runTest {
        // 1. Nested batch_actions rejected
        val engine = buildTestEngine(tier = ExecutionTier.FULL_AUTONOMOUS)
        val nestedArgs = buildJsonObject {
            put("steps", buildJsonArray {
                add(buildJsonObject {
                    put("tool", "batch_actions")
                    putJsonObject("arguments") {}
                })
            })
        }
        val nestedRes = engine.evaluateAndExecute("batch_actions", nestedArgs)
        assertTrue(nestedRes.isFailure)
        assertEquals(AccessControlEngine.ERR_INVALID_PARAMS, (nestedRes.exceptionOrNull() as JsonRpcErrorException).code)

        // 2. OBSERVE_ONLY blocks mutating batch step
        val observeEngine = buildTestEngine(tier = ExecutionTier.OBSERVE_ONLY)
        val mutatingBatch = buildJsonObject {
            put("steps", buildJsonArray {
                add(buildJsonObject { put("tool", "get_device_state"); putJsonObject("arguments") {} })
                add(buildJsonObject { put("tool", "tap"); putJsonObject("arguments") { put("x", 10); put("y", 10) } })
            })
        }
        val observeRes = observeEngine.evaluateAndExecute("batch_actions", mutatingBatch)
        assertTrue(observeRes.isFailure)
        assertEquals(AccessControlEngine.ERR_OBSERVE_ONLY, (observeRes.exceptionOrNull() as JsonRpcErrorException).code)

        // 3. Mid-batch Privacy Shield blocks when step 1 switches foreground to a blocked banking app
        var currentFg = "com.example.launcher"
        val shieldEngine = buildTestEngine(
            tier = ExecutionTier.FULL_AUTONOMOUS,
            foregroundProvider = { currentFg },
            blockedPackages = setOf("com.bank.secure"),
            onExecute = { tool, _ ->
                if (tool == "launch_app") {
                    currentFg = "com.bank.secure"
                }
                ToolExecutionResult(false, listOf(McpContentItem("text", "{}")), "ok")
            }
        )
        val shieldBatch = buildJsonObject {
            put("steps", buildJsonArray {
                add(buildJsonObject {
                    put("tool", "launch_app")
                    putJsonObject("arguments") { put("package_name", "com.bank.secure") }
                })
                add(buildJsonObject {
                    put("tool", "take_screenshot")
                    putJsonObject("arguments") {}
                })
            })
        }
        val shieldRes = shieldEngine.evaluateAndExecute("batch_actions", shieldBatch)
        assertTrue(shieldRes.isFailure)
        assertEquals(AccessControlEngine.ERR_PRIVACY_SHIELD, (shieldRes.exceptionOrNull() as JsonRpcErrorException).code)
    }

    @Test
    fun batchActions_honorsStopOnErrorTrueVsFalse() = runTest {
        val executedTrue = mutableListOf<String>()
        val engineStop = buildTestEngine(
            tier = ExecutionTier.FULL_AUTONOMOUS,
            onExecute = { tool, _ ->
                executedTrue += tool
                if (tool == "tap") {
                    ToolExecutionResult(true, listOf(McpContentItem("text", "boom")), "boom")
                } else {
                    ToolExecutionResult(false, listOf(McpContentItem("text", "ok")), "ok")
                }
            }
        )
        val steps = buildJsonArray {
            add(buildJsonObject { put("tool", "tap"); putJsonObject("arguments") { put("x", 1); put("y", 1) } })
            add(buildJsonObject { put("tool", "get_device_state"); putJsonObject("arguments") {} })
        }

        val resStop = engineStop.evaluateAndExecute(
            "batch_actions",
            buildJsonObject { put("steps", steps); put("stop_on_error", true) }
        )
        assertTrue(resStop.isSuccess)
        assertTrue(resStop.getOrThrow().isError)
        assertEquals(listOf("tap"), executedTrue)

        val executedFalse = mutableListOf<String>()
        val engineContinue = buildTestEngine(
            tier = ExecutionTier.FULL_AUTONOMOUS,
            onExecute = { tool, _ ->
                executedFalse += tool
                if (tool == "tap") {
                    ToolExecutionResult(true, listOf(McpContentItem("text", "boom")), "boom")
                } else {
                    ToolExecutionResult(false, listOf(McpContentItem("text", "ok")), "ok")
                }
            }
        )
        val resCont = engineContinue.evaluateAndExecute(
            "batch_actions",
            buildJsonObject { put("steps", steps); put("stop_on_error", false) }
        )
        assertTrue(resCont.isSuccess)
        assertEquals(listOf("tap", "get_device_state"), executedFalse)
    }

    // --- 4. Live Traffic Bus Ring Buffer ---

    @Test
    fun trafficBus_tracksInFlightTransitionsAndCapsAt60Events() {
        val bus = McpTrafficBus()
        val id = bus.onCallStarted(
            toolName = "get_device_state",
            method = "tools/call",
            clientIp = "127.0.0.1",
            sanitizedArgs = "{}",
            summary = "Reading state"
        )
        assertEquals(TrafficStatus.IN_FLIGHT, bus.events.value.first().status)

        bus.onCallFinished(id, TrafficStatus.OK, "Battery 90%", 12L)
        assertEquals(TrafficStatus.OK, bus.events.value.first().status)
        assertEquals(12L, bus.events.value.first().durationMs)

        repeat(75) { i ->
            bus.onCallStarted(
                toolName = "tool_$i",
                method = "tools/call",
                clientIp = "127.0.0.1",
                sanitizedArgs = "{}",
                summary = "Step $i"
            )
        }
        assertEquals(McpTrafficBus.MAX_EVENTS, bus.events.value.size)
        bus.clear()
        assertTrue(bus.events.value.isEmpty())
    }

    // --- 5. Client Presets & Secure QR Code Encoder ---

    @Test
    fun clientPresets_generateValidJsonForOpenCodeClaudeAndCursor_andQrDefaultsToUrlOnly() {
        val endpoint = "https://phone.example.lhr.life"
        val token = "super-secret-token-xyz"

        val openCodeJson = McpClientPresets.buildConfigJson(McpClientPreset.OPENCODE, endpoint, token)
        val ocObj = Json.parseToJsonElement(openCodeJson).jsonObject
        val ocEntry = ocObj["mcp"]!!.jsonObject["droidmcp-android"]!!.jsonObject
        assertEquals("remote", ocEntry["type"]!!.jsonPrimitive.content)
        assertEquals("$endpoint/mcp", ocEntry["url"]!!.jsonPrimitive.content)
        assertEquals("Bearer $token", ocEntry["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content)

        val claudeJson = McpClientPresets.buildConfigJson(McpClientPreset.CLAUDE_DESKTOP, endpoint, token)
        val claudeEntry = Json.parseToJsonElement(claudeJson).jsonObject["mcpServers"]!!.jsonObject["droidmcp-android"]!!.jsonObject
        assertEquals("streamable-http", claudeEntry["transport"]!!.jsonPrimitive.content)

        val cursorJson = McpClientPresets.buildConfigJson(McpClientPreset.CURSOR, endpoint, token)
        val cursorEntry = Json.parseToJsonElement(cursorJson).jsonObject["mcpServers"]!!.jsonObject["droidmcp-android"]!!.jsonObject
        assertEquals("$endpoint/mcp", cursorEntry["url"]!!.jsonPrimitive.content)

        // Secure QR default: URL-only, never leaks bearer token
        val safeQr = McpClientPresets.buildQrPairingPayload(endpoint, token, includeToken = false)
        assertEquals("$endpoint/mcp", safeQr)
        assertFalse(safeQr.contains(token))

        // Opt-in QR payload: includes compact JSON with token
        val optInQr = McpClientPresets.buildQrPairingPayload(endpoint, token, includeToken = true)
        val qrObj = Json.parseToJsonElement(optInQr).jsonObject
        assertEquals("$endpoint/mcp", qrObj["url"]!!.jsonPrimitive.content)
        assertEquals(token, qrObj["token"]!!.jsonPrimitive.content)

        // ZXing matrix encoder produces a valid square QR matrix with dark modules
        val matrix = QrCodeMatrixEncoder.encode(safeQr)
        assertNotNull(matrix)
        assertTrue(matrix!!.size >= 21)
        assertTrue(matrix.modules.any { it })
    }

    private fun buildTestEngine(
        tier: ExecutionTier,
        trafficBus: McpTrafficBus = McpTrafficBus(),
        foregroundProvider: () -> String? = { "com.example.app" },
        blockedPackages: Set<String> = emptySet(),
        onHitl: (HitlRequest) -> HitlDecision = { HitlDecision.ALLOW_ONCE },
        onExecute: (String, JsonObject) -> ToolExecutionResult = { tool, _ ->
            ToolExecutionResult(false, listOf(McpContentItem("text", "{}")), "ok $tool")
        }
    ): AccessControlEngine {
        val policyProvider = object : PolicyProvider {
            override suspend fun getToolPolicy(toolName: String): ToolPolicyEntity? = null
            override suspend fun isPackageBlocked(packageName: String?): Boolean =
                packageName != null && packageName in blockedPackages
        }
        val auditSink = object : AuditSink {
            override suspend fun record(
                toolName: String,
                method: String,
                sanitizedArgs: String,
                responsePreview: String,
                status: String,
                durationMs: Long,
                clientIp: String
            ) = Unit
        }
        val hitlPrompter = object : HitlPrompter {
            override suspend fun requestApproval(request: HitlRequest): HitlDecision = onHitl(request)
        }
        val executor = object : DeviceToolExecutor {
            override fun getForegroundPackage(): String? = foregroundProvider()
            override suspend fun executeTool(toolName: String, args: JsonObject): ToolExecutionResult =
                onExecute(toolName, args)
        }
        return AccessControlEngine(
            configProvider = { AgentConfig(executionTier = tier) },
            policyProvider = policyProvider,
            auditSink = auditSink,
            hitlPrompter = hitlPrompter,
            toolExecutor = executor,
            trafficBus = trafficBus
        )
    }
}
