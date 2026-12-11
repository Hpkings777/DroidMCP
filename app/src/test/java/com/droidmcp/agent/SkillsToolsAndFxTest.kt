package com.droidmcp.agent

import android.app.Application
import android.view.WindowManager
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ApplicationProvider
import com.droidmcp.agent.accessibility.AccessibilityTreeSerializer
import com.droidmcp.agent.accessibility.DeviceToolExecutor
import com.droidmcp.agent.accessibility.McpContentItem
import com.droidmcp.agent.accessibility.NodeBounds
import com.droidmcp.agent.accessibility.RawUiNode
import com.droidmcp.agent.accessibility.SystemDeviceTools
import com.droidmcp.agent.accessibility.ToolExecutionResult
import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.mcp.McpJsonRpcHandler
import com.droidmcp.agent.mcp.McpPromptCatalog
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.security.AccessControlEngine
import com.droidmcp.agent.security.AuditSink
import com.droidmcp.agent.security.HitlPrompter
import com.droidmcp.agent.security.PolicyProvider
import androidx.compose.ui.geometry.Offset
import com.droidmcp.agent.ui.fx.FxRect
import com.droidmcp.agent.ui.fx.NavCueKind
import com.droidmcp.agent.ui.fx.SystemPulseKind
import com.droidmcp.agent.ui.fx.ToolActionFxBus
import com.droidmcp.agent.ui.fx.ToolActionFxCanvas
import com.droidmcp.agent.ui.fx.ToolActionFxOverlayController
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SkillsToolsAndFxTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val json = Json { ignoreUnknownKeys = true }

    private fun buildRpcHandler(): McpJsonRpcHandler {
        val fakeExecutor = object : DeviceToolExecutor {
            override fun getForegroundPackage(): String = "com.example.demo"
            override suspend fun executeTool(toolName: String, args: JsonObject): ToolExecutionResult =
                ToolExecutionResult(
                    isError = false,
                    content = listOf(McpContentItem(type = "text", text = """{"ok":true}""")),
                    summary = "OK"
                )
        }
        val fakePolicy = object : PolicyProvider {
            override suspend fun getToolPolicy(toolName: String): ToolPolicyEntity? = null
            override suspend fun isPackageBlocked(packageName: String?): Boolean = false
        }
        val fakeAudit = object : AuditSink {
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
        val fakeHitl = object : HitlPrompter {
            override suspend fun requestApproval(request: HitlRequest): HitlDecision = HitlDecision.ALLOW_ONCE
        }
        val acl = AccessControlEngine(
            configProvider = { AgentConfig(executionTier = ExecutionTier.FULL_AUTONOMOUS) },
            policyProvider = fakePolicy,
            auditSink = fakeAudit,
            hitlPrompter = fakeHitl,
            toolExecutor = fakeExecutor
        )
        return McpJsonRpcHandler(acl, fakePolicy)
    }

    @Test
    fun mcpInitializeExposesUniversalInstructionsPromptsAndResources() = runBlocking {
        val handler = buildRpcHandler()

        val initResp = handler.handleMessage(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}"""
        )!!
        val initResult = initResp["result"]!!.jsonObject
        val capabilities = initResult["capabilities"]!!.jsonObject
        assertNotNull(capabilities["tools"])
        assertNotNull(capabilities["prompts"])
        assertNotNull(capabilities["resources"])
        val instructions = initResult["instructions"]!!.jsonPrimitive.content
        assertTrue(instructions.contains("get_current_activity"))
        assertTrue(instructions.contains("extract_screen_text"))
        assertTrue(instructions.contains("click_node"))
        assertTrue(instructions.contains("batch_actions"))

        // prompts/list
        val promptsList = handler.handleMessage(
            """{"jsonrpc":"2.0","id":2,"method":"prompts/list"}"""
        )!!["result"]!!.jsonObject["prompts"]!!.jsonArray
        assertEquals(McpPromptCatalog.prompts.size, promptsList.size)

        // prompts/get with argument substitution
        val promptGet = handler.handleMessage(
            """{"jsonrpc":"2.0","id":3,"method":"prompts/get","params":{"name":"navigate_and_complete_task","arguments":{"goal":"Set 5 minute timer","app_hint":"Clock"}}}"""
        )!!["result"]!!.jsonObject
        val renderedText = promptGet["messages"]!!.jsonArray[0].jsonObject["content"]!!
            .jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(renderedText.contains("Set 5 minute timer"))
        assertTrue(renderedText.contains("Clock"))

        // unknown prompt returns -32602
        val badPrompt = handler.handleMessage(
            """{"jsonrpc":"2.0","id":4,"method":"prompts/get","params":{"name":"does_not_exist"}}"""
        )!!
        assertEquals(-32602, badPrompt["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())

        // resources/list & resources/read
        val resList = handler.handleMessage(
            """{"jsonrpc":"2.0","id":5,"method":"resources/list"}"""
        )!!["result"]!!.jsonObject["resources"]!!.jsonArray
        assertEquals(McpPromptCatalog.resources.size, resList.size)

        val resRead = handler.handleMessage(
            """{"jsonrpc":"2.0","id":6,"method":"resources/read","params":{"uri":"droidmcp://skills/android-agent"}}"""
        )!!["result"]!!.jsonObject["contents"]!!.jsonArray
        assertEquals(1, resRead.size)
        assertTrue(resRead[0].jsonObject["text"]!!.jsonPrimitive.content.contains("DroidMCP Universal Android Agent Skill"))
    }

    @Test
    fun expandedToolCatalogHasUniqueNamesValidSchemasAndSafeHitlDefaults() {
        val names = McpToolCatalog.allTools.map { it.name }
        assertEquals(names.size, names.toSet().size)

        val requiredNewTools = listOf(
            "get_current_activity",
            "extract_screen_text",
            "click_node",
            "clear_and_type",
            "media_control",
            "set_volume",
            "toggle_flashlight",
            "set_brightness",
            "open_system_settings",
            "open_panel",
            "wake_screen",
            "dismiss_notification",
            "reply_notification",
            "set_alarm_or_timer",
            "share_content",
            "haptic_feedback",
            "show_toast"
        )
        requiredNewTools.forEach { name ->
            val spec = McpToolCatalog.find(name)
            assertNotNull("Missing tool spec for $name", spec)
            assertEquals("object", spec!!.inputSchema["type"]?.jsonPrimitive?.content)
            assertTrue("Tool description should not be blank: $name", spec.description.isNotBlank())
        }

        // High-risk tools must enforce HITL by default
        assertTrue(McpToolCatalog.find("clear_and_type")!!.defaultRequiresHitl)
        assertTrue(McpToolCatalog.find("reply_notification")!!.defaultRequiresHitl)
        assertTrue(McpToolCatalog.find("share_content")!!.defaultRequiresHitl)

        // Human summaries cover all new tools cleanly
        assertTrue(
            AccessControlEngine.buildHumanSummary(
                "click_node",
                buildJsonObject { put("text", "Allow") }
            ).contains("Allow")
        )
        assertTrue(
            AccessControlEngine.buildHumanSummary(
                "open_system_settings",
                buildJsonObject { put("panel", "wifi") }
            ).contains("wifi")
        )
    }

    @Test
    fun serializerClickNodeWalksUpToClickableAncestorAndExtractsCleanTextAndRecoveryNodes() {
        val serializer = AccessibilityTreeSerializer()
        val rawTree = listOf(
            RawUiNode(
                className = "android.widget.LinearLayout",
                bounds = NodeBounds.of(0, 0, 1080, 2400),
                children = listOf(
                    RawUiNode(
                        className = "android.widget.RelativeLayout",
                        bounds = NodeBounds.of(24, 200, 1056, 360),
                        clickable = true,
                        children = listOf(
                            RawUiNode(
                                className = "android.widget.TextView",
                                text = "Network & internet",
                                bounds = NodeBounds.of(60, 240, 620, 310),
                                clickable = false
                            ),
                            RawUiNode(
                                className = "android.widget.TextView",
                                text = "Wi-Fi, mobile, hotspot",
                                bounds = NodeBounds.of(60, 312, 620, 350),
                                clickable = false
                            )
                        )
                    ),
                    RawUiNode(
                        className = "android.widget.Button",
                        text = "Network & internet", // duplicate label to test deduplication
                        bounds = NodeBounds.of(24, 400, 400, 500),
                        clickable = true
                    ),
                    RawUiNode(
                        className = "android.widget.Button",
                        contentDescription = "Search settings",
                        bounds = NodeBounds.of(900, 80, 1040, 180),
                        clickable = true
                    )
                )
            )
        )

        val payload = serializer.serialize(rawTree, foregroundPackage = "com.android.settings", interactiveOnly = false)

        // 1. Clickable ancestor walk: leaf TextView "Wi-Fi, mobile" -> parent RelativeLayout
        val resolved = serializer.findClickableTarget(payload, query = "Wi-Fi, mobile", matchBy = "text")
        assertNotNull(resolved)
        val (matchedLeaf, tapTarget) = resolved!!
        assertFalse(matchedLeaf.clickable)
        assertTrue(tapTarget.clickable)
        assertEquals("RelativeLayout", tapTarget.className)
        assertEquals(540, tapTarget.bounds.centerX)
        assertEquals(280, tapTarget.bounds.centerY)

        // 2. Deduplicated screen text extraction
        val lines = serializer.extractScreenTextLines(payload)
        assertEquals(listOf("Network & internet", "Wi-Fi, mobile, hotspot", "Search settings"), lines)

        // 3. Actionable recovery clickable nodes
        val nearby = serializer.collectNearbyClickableNodes(payload)
        assertEquals(2, nearby.size)
        assertEquals("Network & internet", nearby[0].text)
        assertEquals("Search settings", nearby[1].text)
    }

    @Test
    fun systemDeviceToolsValidateInputsAndExecuteSafelyUnderRobolectric() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val tools = SystemDeviceTools(context)

        val mediaOk = tools.mediaControl(buildJsonObject { put("action", "play_pause") })
        assertFalse(mediaOk.isError)

        val mediaBad = tools.mediaControl(buildJsonObject { put("action", "warp_speed") })
        assertTrue(mediaBad.isError)

        val volOk = tools.setVolume(buildJsonObject {
            put("stream", "media")
            put("level_percent", 50)
        })
        assertFalse(volOk.isError)

        val settingsOk = tools.openSystemSettings(buildJsonObject { put("panel", "wifi") })
        assertFalse(settingsOk.isError)

        val alarmBad = tools.setAlarmOrTimer(buildJsonObject {
            put("type", "alarm")
            put("hour", 99)
            put("minute", 0)
        })
        assertTrue(alarmBad.isError)

        val timerOk = tools.setAlarmOrTimer(buildJsonObject {
            put("type", "timer")
            put("duration_sec", 90)
            put("label", "Coffee")
        })
        assertFalse(timerOk.isError)

        val shareOk = tools.shareContent(buildJsonObject {
            put("text", "Hello DroidMCP")
            put("subject", "Test")
        })
        assertFalse(shareOk.isError)

        var canWriteSettings = false
        val brightnessTools = SystemDeviceTools(context, canWriteSettingsProvider = { canWriteSettings })
        val brightnessDenied = brightnessTools.setBrightness(buildJsonObject { put("level_percent", 70) })
        assertTrue(brightnessDenied.isError)
        val brightnessBody = json.parseToJsonElement(brightnessDenied.content.first().text!!).jsonObject
        assertEquals("ERR_WRITE_SETTINGS_REQUIRED", brightnessBody["error"]?.jsonPrimitive?.content)

        canWriteSettings = true
        val brightnessGranted = brightnessTools.setBrightness(buildJsonObject { put("level_percent", 70) })
        assertFalse(brightnessGranted.isError)

        val toastOk = tools.showToast(buildJsonObject { put("message", "Done") })
        assertFalse(toastOk.isError)
    }

    @Test
    fun fxOverlayFlagsArePermanentlyNonTouchableAndBusHonorsToggleAndExpiry() {
        // Overlay MUST permanently include FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE
        val flags = ToolActionFxOverlayController.OVERLAY_FLAGS
        assertTrue((flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
        assertTrue((flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0)

        var enabled = false
        var fakeNowNanos = 1_000_000_000L
        val bus = ToolActionFxBus(
            isEnabledProvider = { enabled },
            nanoClock = { fakeNowNanos }
        )

        // When disabled, emitting does nothing
        bus.emitTap(200f, 300f)
        assertTrue(bus.activeEffects.value.isEmpty())

        // When enabled, emits and caps highlight boxes
        enabled = true
        val manyRects = (1..10).map { i -> FxRect(i * 10f, 10f, i * 10f + 50f, 60f) }
        bus.emitPerceptionAura(manyRects)
        assertEquals(1, bus.activeEffects.value.size)
        val aura = bus.activeEffects.value.first() as com.droidmcp.agent.ui.fx.ToolActionFx.PerceptionAura
        assertEquals(ToolActionFxBus.MAX_HIGHLIGHT_BOXES, aura.highlightBounds.size)

        // Exact OEM coordinate subtraction aligns physical screen coordinates to canvas origin
        assertEquals(
            Offset(500f, 704f),
            ToolActionFxOverlayController.mapScreenPointToCanvas(500f, 800f, viewOriginX = 0, viewOriginY = 96)
        )
        assertEquals(
            Offset(420f, 680f),
            ToolActionFxOverlayController.mapScreenPointToCanvas(500f, 800f, viewOriginX = 80, viewOriginY = 120)
        )

        // PerceptionAura uses 860ms expressive choreography: still active at +600ms, expired by +950ms
        fakeNowNanos += 600_000_000L
        bus.pruneExpired(fakeNowNanos)
        assertEquals(1, bus.activeEffects.value.size)

        fakeNowNanos += 350_000_000L // +950ms total > 860ms aura duration
        bus.pruneExpired(fakeNowNanos)
        assertTrue(bus.activeEffects.value.isEmpty())

        // Cap concurrent effects at MAX_CONCURRENT_EFFECTS
        repeat(20) { idx ->
            bus.emitTap(idx * 10f, 100f)
        }
        assertEquals(ToolActionFxBus.MAX_CONCURRENT_EFFECTS, bus.activeEffects.value.size)
    }

    @Test
    fun fxCanvasRendersAllEffectTypesWithoutErrorsAndIdlesWhenEmpty() {
        var fakeNowNanos = 10_000_000_000L
        val bus = ToolActionFxBus(
            isEnabledProvider = { true },
            nanoClock = { fakeNowNanos }
        )

        composeRule.setContent {
            ToolActionFxCanvas(
                fxBus = bus,
                reducedMotionOverride = false,
                nanoClock = { fakeNowNanos },
                animateFrames = false
            )
        }

        // Empty bus -> canvas does not mount at all (zero idle rendering overhead)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("tool_action_fx_canvas").assertCountEquals(0)

        // Emit all 9 FX types including SystemMicroPulse variants and confirm clean draw-phase rendering
        bus.emitTap(300f, 400f)
        bus.emitDoubleTap(420f, 520f, 100L)
        bus.emitLongPress(500f, 600f, 500L)
        bus.emitSwipe(500f, 1500f, 520f, 950f, 500f, 400f, 300L)
        bus.emitPerceptionAura(listOf(FxRect(40f, 80f, 420f, 180f)))
        bus.emitScreenshotShutter(FxRect(100f, 200f, 700f, 900f))
        bus.emitInputShimmer(FxRect(60f, 700f, 900f, 820f))
        bus.emitNavCue(NavCueKind.BACK)
        bus.emitNavCue(NavCueKind.HOME)
        bus.emitNavCue(NavCueKind.QUICK_SETTINGS)
        bus.emitSystemPulse(SystemPulseKind.FLASHLIGHT, 1f)
        bus.emitSystemPulse(SystemPulseKind.VOLUME, 0.72f)
        bus.emitSystemPulse(SystemPulseKind.BRIGHTNESS, 0.55f)
        bus.emitSystemPulse(SystemPulseKind.MEDIA, 1f)
        bus.emitSystemPulse(SystemPulseKind.NOTIFICATION_REPLY, 1f)

        fakeNowNanos += 180_000_000L // +180ms mid-animation
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("tool_action_fx_canvas").assertCountEquals(1)

        // Clearing immediately unmounts canvas back to zero-idle state
        bus.clear()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("tool_action_fx_canvas").assertCountEquals(0)
        assertNull(bus.activeEffects.value.firstOrNull())
    }

    @Test
    fun fxCanvasRealFrameLoopAutoPrunesExpiredEffectsAndStopsIdle() {
        var fakeNowNanos = 20_000_000_000L
        val bus = ToolActionFxBus(
            isEnabledProvider = { true },
            nanoClock = { fakeNowNanos }
        )

        composeRule.setContent {
            ToolActionFxCanvas(
                fxBus = bus,
                reducedMotionOverride = false,
                nanoClock = {
                    fakeNowNanos += 80_000_000L // Advance 80ms per frame tick
                    fakeNowNanos
                },
                animateFrames = true
            )
        }

        bus.emitTap(250f, 350f)
        // waitForIdle() pumps the real withFrameNanos loop until effects expire and loop breaks
        composeRule.waitForIdle()
        assertTrue(bus.activeEffects.value.isEmpty())
        composeRule.onAllNodesWithTag("tool_action_fx_canvas").assertCountEquals(0)
    }
}
