package com.droidmcp.agent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.ui.theme.AgentPill
import com.example.ui.theme.DroidMcpTheme
import org.junit.Assert.assertEquals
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
    fun rendersEveryStateThroughSingleUnifiedPillRoot() {
        var pillState by mutableStateOf<AgentPillState>(AgentPillState.Idle)
        var tunnelState by mutableStateOf<TunnelState>(TunnelState.Online("https://demo.lhr.life", 20L))

        composeRule.setContent {
            DroidMcpTheme(darkTheme = true) {
                AgentPill(
                    state = pillState,
                    tunnelState = tunnelState,
                    tunnelProvider = TunnelProviderType.SSH_LOCALHOST_RUN,
                    reducedMotionOverride = true
                )
            }
        }

        // 1. Idle (Online)
        composeRule.onAllNodesWithTag("agent_pill_root").assertCountEquals(1)
        composeRule.onNodeWithTag("agent_pill_idle").assertIsDisplayed()
        composeRule.onNodeWithText("DroidMCP Live").assertIsDisplayed()

        // 2. Idle (Tunnel Offline micro-status)
        composeRule.runOnIdle {
            tunnelState = TunnelState.Error("gateway disconnected")
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("agent_pill_root").assertCountEquals(1)
        composeRule.onNodeWithText("Tunnel Offline").assertIsDisplayed()

        // 3. Executing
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

        // 4. AwaitingHitl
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
        composeRule.onNodeWithText("Agent tapping node n_4").assertIsDisplayed()

        // 5. Error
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

        // Executing -> AwaitingHitl -> Idle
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
}
