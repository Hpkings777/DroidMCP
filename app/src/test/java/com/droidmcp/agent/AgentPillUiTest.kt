package com.droidmcp.agent

import android.graphics.Rect
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.domain.PillAnchorPosition
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.security.AgentActivityBus
import com.droidmcp.agent.service.DynamicAgentOverlayController
import com.droidmcp.agent.ui.theme.AgentPill
import com.droidmcp.agent.ui.theme.CutoutAnchorGeometry
import com.example.ui.theme.DroidMcpTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class AgentPillUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rendersEveryDynamicIslandStateThroughSingleUnifiedPillRoot() {
        var pillState by mutableStateOf<AgentPillState>(AgentPillState.Idle)
        var tunnelState by mutableStateOf<TunnelState>(TunnelState.Online("https://demo.lhr.life", 20L))

        val centerCutout = CutoutAnchorGeometry(
            topOffsetPx = 18,
            horizontalOffsetPx = 0,
            cutoutWidthDp = 28f,
            cutoutHeightDp = 26f,
            idleCapsuleHeightDp = 32f,
            hasCenterCutout = true
        )

        composeRule.setContent {
            DroidMcpTheme(darkTheme = true) {
                AgentPill(
                    state = pillState,
                    tunnelState = tunnelState,
                    tunnelProvider = TunnelProviderType.SSH_LOCALHOST_RUN,
                    reducedMotionOverride = true,
                    cutoutGeometry = centerCutout
                )
            }
        }

        // 1. Idle (Camera-hugging micro-capsule, Online)
        composeRule.onAllNodesWithTag("agent_pill_root").assertCountEquals(1)
        composeRule.onNodeWithTag("agent_pill_idle")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("DroidMCP Live")

        // 2. Idle (Tunnel Offline ambient dot micro-status)
        composeRule.runOnIdle {
            tunnelState = TunnelState.Error("gateway disconnected")
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("agent_pill_root").assertCountEquals(1)
        composeRule.onNodeWithTag("agent_pill_idle")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("DroidMCP Tunnel Offline")

        // 3. Executing (Split-island bloom)
        composeRule.runOnIdle {
            pillState = AgentPillState.Executing(
                toolName = "scroll_to",
                summary = "Agent scrolling to 'About phone'",
                argsOneLiner = "query:About phone, direction:down",
                startedAtMs = System.currentTimeMillis() - 1_500L
            )
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("agent_pill_root").assertCountEquals(1)
        composeRule.onNodeWithTag("agent_pill_executing").assertIsDisplayed()
        composeRule.onNodeWithText("scroll_to").assertIsDisplayed()

        // 4. Done (Brief completion confirmation pulse)
        composeRule.runOnIdle {
            pillState = AgentPillState.Done(
                toolName = "scroll_to",
                summary = "Scrolled",
                durationMs = 420L
            )
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("agent_pill_root").assertCountEquals(1)
        composeRule.onNodeWithTag("agent_pill_done").assertIsDisplayed()
        composeRule.onNodeWithText("scroll_to").assertIsDisplayed()
        composeRule.onNodeWithText("420ms").assertIsDisplayed()

        // 5. AwaitingHitl (Expanded OLED Island card with tactile pill actions)
        composeRule.runOnIdle {
            pillState = AgentPillState.AwaitingHitl(
                request = HitlRequest(
                    requestId = "req-1",
                    toolName = "tap",
                    summary = "Agent tapping node n_4",
                    argsPreview = """{"node_id":"n_4"}""",
                    timeoutSec = 15
                ),
                onDecision = {}
            )
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("agent_pill_root").assertCountEquals(1)
        composeRule.onNodeWithTag("agent_pill_hitl").assertIsDisplayed()
        composeRule.onNodeWithTag("hitl_countdown_ring").assertIsDisplayed()
        composeRule.onNodeWithText("APPROVAL REQUIRED").assertIsDisplayed()
        composeRule.onNodeWithText("Agent tapping node n_4").assertIsDisplayed()

        // 6. Error (Crimson-accented capsule)
        composeRule.runOnIdle {
            pillState = AgentPillState.Error(
                code = -32004,
                message = "Blocked by Sensitive App Privacy Shield"
            )
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("agent_pill_root").assertCountEquals(1)
        composeRule.onNodeWithTag("agent_pill_error").assertIsDisplayed()
        composeRule.onNodeWithText("ERR -32004").assertIsDisplayed()
    }

    @Test
    fun hitlButtonsInvokeAllowOnceAllow5MinAndDenyCallbacks() {
        val recordedDecisions = mutableListOf<HitlDecision>()
        var requestCounter by mutableStateOf(0)

        composeRule.setContent {
            DroidMcpTheme(darkTheme = false) {
                AgentPill(
                    state = AgentPillState.AwaitingHitl(
                        request = HitlRequest(
                            requestId = "hitl-$requestCounter",
                            toolName = "input_text",
                            summary = "Agent typing text into screen",
                            argsPreview = """{"text":"hello"}""",
                            timeoutSec = 20
                        ),
                        onDecision = { recordedDecisions.add(it) }
                    ),
                    reducedMotionOverride = true
                )
            }
        }

        composeRule.onNodeWithTag("hitl_allow_once_button").performClick()
        composeRule.runOnIdle { requestCounter++ }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("hitl_allow_5min_button").performClick()
        composeRule.runOnIdle { requestCounter++ }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("hitl_deny_button").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(HitlDecision.ALLOW_ONCE, HitlDecision.ALLOW_5_MIN, HitlDecision.DENY),
            recordedDecisions
        )
    }

    @Test
    fun rapidHundredStateTransitionsCompleteWithoutExceptions() {
        var pillState by mutableStateOf<AgentPillState>(AgentPillState.Idle)

        composeRule.setContent {
            DroidMcpTheme(darkTheme = true) {
                AgentPill(
                    state = pillState,
                    tunnelState = TunnelState.Online("https://stress.lhr.life", 15L),
                    tunnelProvider = TunnelProviderType.SSH_LOCALHOST_RUN,
                    reducedMotionOverride = false
                )
            }
        }

        val states = listOf(
            AgentPillState.Idle,
            AgentPillState.Executing("tap", "Agent tapping (100, 200)", "x:100, y:200"),
            AgentPillState.Done("tap", "Tapped", 180L),
            AgentPillState.AwaitingHitl(
                HitlRequest("stress-1", "scroll_to", "Agent scrolling to 'Settings'", """{"query":"Settings"}""", 15),
                onDecision = {}
            ),
            AgentPillState.Error(-32006, "Action denied by user")
        )

        repeat(100) { idx ->
            composeRule.runOnIdle {
                pillState = when (val base = states[idx % states.size]) {
                    is AgentPillState.AwaitingHitl -> base.copy(request = base.request.copy(requestId = "stress-$idx"))
                    is AgentPillState.Done -> base.copy(timestampMs = idx.toLong())
                    is AgentPillState.Error -> base.copy(timestampMs = idx.toLong())
                    else -> base
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("agent_pill_root").assertCountEquals(1)
    }

    @Test
    fun executingTickerReservesSlotImmediatelyAndFullLifecycleTransitionsCleanly() {
        var pillState by mutableStateOf<AgentPillState>(AgentPillState.Idle)

        composeRule.setContent {
            DroidMcpTheme(darkTheme = true) {
                AgentPill(
                    state = pillState,
                    tunnelState = TunnelState.Online("https://rnxyz.a.free.pinggy.link", 14L),
                    tunnelProvider = TunnelProviderType.SSH_PINGGY,
                    reducedMotionOverride = true
                )
            }
        }

        // Idle -> Executing (started just now, < 1s: elapsed ticker slot must already be reserved)
        composeRule.runOnIdle {
            pillState = AgentPillState.Executing(
                toolName = "tap",
                summary = "Agent tapping (300, 400)",
                argsOneLiner = "x:300, y:400",
                startedAtMs = System.currentTimeMillis()
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("agent_pill_executing").assertIsDisplayed()
        composeRule.onAllNodesWithTag("agent_pill_elapsed_ticker").assertCountEquals(1)

        // Executing -> Done -> AwaitingHitl -> Idle
        composeRule.runOnIdle {
            pillState = AgentPillState.Done(toolName = "tap", summary = "Tapped", durationMs = 95L)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("agent_pill_done").assertIsDisplayed()

        composeRule.runOnIdle {
            pillState = AgentPillState.AwaitingHitl(
                request = HitlRequest("life-1", "tap", "Approve tap", """{"x":300,"y":400}""", 15),
                onDecision = {}
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("agent_pill_hitl").assertIsDisplayed()
        composeRule.onNodeWithTag("hitl_countdown_ring").assertIsDisplayed()

        composeRule.runOnIdle {
            pillState = AgentPillState.Idle
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("agent_pill_idle").assertIsDisplayed()
    }

    @Test
    fun overlayFlagsPreventHorizontalTouchBlockingInPassiveStatesAndAnchorToCutout() {
        // 1. Passive states must be FLAG_NOT_TOUCHABLE; only AwaitingHitl intercepts touches
        assertFalse(DynamicAgentOverlayController.isInteractivePillState(AgentPillState.Idle))
        assertFalse(DynamicAgentOverlayController.isInteractivePillState(AgentPillState.Executing("tap", "Tap")))
        assertFalse(DynamicAgentOverlayController.isInteractivePillState(AgentPillState.Done("tap", "Done", 100L)))
        assertFalse(DynamicAgentOverlayController.isInteractivePillState(AgentPillState.Error(-1, "Err")))
        assertTrue(
            DynamicAgentOverlayController.isInteractivePillState(
                AgentPillState.AwaitingHitl(HitlRequest("id", "tap", "Tap", "{}", 15), onDecision = {})
            )
        )

        val passiveFlags = DynamicAgentOverlayController.computeOverlayWindowFlags(isInteractive = false)
        assertTrue(
            "Passive overlay MUST set FLAG_NOT_TOUCHABLE so touches beside the pill pass through",
            (passiveFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
        )
        assertTrue(
            "Overlay must set FLAG_LAYOUT_NO_LIMITS to sit inside status bar / display cutout",
            (passiveFlags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS) != 0
        )
        assertTrue(
            "Overlay must never steal keyboard focus",
            (passiveFlags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0
        )

        val interactiveFlags = DynamicAgentOverlayController.computeOverlayWindowFlags(isInteractive = true)
        assertEquals(
            "Interactive HITL overlay must clear FLAG_NOT_TOUCHABLE so buttons are clickable",
            0,
            interactiveFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        )
        assertTrue((interactiveFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0)

        // 2. Below-status-bar anchoring prevents clipping behind the system status bar / display cutout
        val centeredCutoutRect = Rect(504, 24, 576, 96) // 1080px wide, 3x density, center punch-hole
        val cutoutAnchor = DynamicAgentOverlayController.computeCutoutAnchor(
            screenWidthPx = 1080,
            statusBarHeightPx = 114,
            topCutoutRect = centeredCutoutRect,
            density = 3f,
            anchorPosition = PillAnchorPosition.TOP_CENTER,
            offsetYDp = 4
        )
        assertFalse(cutoutAnchor.hasCenterCutout)
        assertEquals("Pill must sit cleanly below status bar (+4dp = +12px)", 126, cutoutAnchor.topOffsetPx)
        assertEquals(0, cutoutAnchor.horizontalOffsetPx)
        assertEquals(22f, cutoutAnchor.idleCapsuleHeightDp, 0.01f)
        assertEquals(PillAnchorPosition.TOP_CENTER, cutoutAnchor.anchorPosition)

        // 3. Deeper cutout than status bar is respected without overlap, plus Top-Left / Top-Right gravity & edge margin
        val deepCutoutAnchor = DynamicAgentOverlayController.computeBelowStatusBarAnchor(
            screenWidthPx = 1080,
            statusBarHeightPx = 96,
            topCutoutSafeInsetPx = 132,
            density = 3f,
            anchorPosition = PillAnchorPosition.TOP_LEFT,
            offsetYDp = 8
        )
        assertEquals("Pill must clear deeper cutout inset + offsetYDp", 132 + 24, deepCutoutAnchor.topOffsetPx)
        assertEquals("Non-center positions apply 10dp horizontal margin", 30, deepCutoutAnchor.horizontalOffsetPx)
        assertEquals(PillAnchorPosition.TOP_LEFT, deepCutoutAnchor.anchorPosition)
        assertEquals(Gravity.TOP or Gravity.START, DynamicAgentOverlayController.gravityForPosition(PillAnchorPosition.TOP_LEFT))
        assertEquals(Gravity.TOP or Gravity.CENTER_HORIZONTAL, DynamicAgentOverlayController.gravityForPosition(PillAnchorPosition.TOP_CENTER))
        assertEquals(Gravity.TOP or Gravity.END, DynamicAgentOverlayController.gravityForPosition(PillAnchorPosition.TOP_RIGHT))

        val noCutoutFallback = DynamicAgentOverlayController.computeCutoutAnchor(
            screenWidthPx = 1080,
            statusBarHeightPx = 96,
            topCutoutRect = null,
            density = 3f,
            anchorPosition = PillAnchorPosition.TOP_RIGHT,
            offsetYDp = 0
        )
        assertEquals(96, noCutoutFallback.topOffsetPx)
        assertEquals(30, noCutoutFallback.horizontalOffsetPx)
        assertEquals(PillAnchorPosition.TOP_RIGHT, noCutoutFallback.anchorPosition)
    }

    @Test
    fun activityBusDonePulseAutoRetractsToIdleAndCancelsWhenNewToolStarts() = runBlocking {
        val bus = AgentActivityBus(minExecutingDwellMs = 0L, clockMs = { System.currentTimeMillis() })
        bus.setDone(toolName = "tap", summary = "Tapped", durationMs = 120L, holdMs = 80L)
        assertTrue(bus.pillState.value is AgentPillState.Done)

        delay(160L)
        assertEquals(AgentPillState.Idle, bus.pillState.value)

        // Starting a new tool while Done is holding cancels the auto-retract timer
        bus.setDone(toolName = "tap", summary = "Tapped", durationMs = 90L, holdMs = 100L)
        delay(25L)
        bus.setExecuting(toolName = "swipe", summary = "Swiping up")
        delay(130L)
        assertTrue(
            "Pending Done auto-retract must not overwrite a subsequent Executing state",
            bus.pillState.value is AgentPillState.Executing
        )
        bus.setIdle()
    }

    @Test
    fun activityBusEnforcesMinimumExecutingDwellAndSupportsTemporaryScreenshotHide() = runBlocking {
        val bus = AgentActivityBus(minExecutingDwellMs = 120L, clockMs = { System.currentTimeMillis() })
        bus.setExecuting(toolName = "tap", summary = "Tapping")
        // Fast tool finishes immediately — Executing must dwell visibly before transitioning to Done
        bus.setDone(toolName = "tap", summary = "Tapped", durationMs = 18L, holdMs = 80L)
        assertTrue(
            "Fast tool completion should dwell in Executing before transitioning to Done",
            bus.pillState.value is AgentPillState.Executing
        )

        delay(150L)
        assertTrue(
            "After minimum dwell, pill should transition to Done",
            bus.pillState.value is AgentPillState.Done
        )

        delay(130L)
        assertEquals(AgentPillState.Idle, bus.pillState.value)

        // Screenshot capture temporarily hides pill without altering logical pillState
        assertFalse(bus.temporarilyHidden.value)
        bus.setTemporarilyHidden(true)
        assertTrue(bus.temporarilyHidden.value)
        bus.setTemporarilyHidden(false)
        assertFalse(bus.temporarilyHidden.value)
    }
}
