package com.droidmcp.agent

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.droidmcp.agent.data.db.AuditLogEntity
import com.droidmcp.agent.mcp.McpClientPresets
import com.droidmcp.agent.mcp.McpTrafficEvent
import com.droidmcp.agent.mcp.TrafficStatus
import com.droidmcp.agent.ui.screens.AuditInspectorScreen
import com.droidmcp.agent.ui.screens.AuditViewMode
import com.droidmcp.agent.ui.screens.ConnectClientQrSheet
import com.example.ui.theme.DroidMcpTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ModernUiComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun connectClientQrSheet_switchesPresetsAndTogglesSecureBearerInQr() {
        val endpoint = "https://droid.example.lhr.life"
        val token = "tok_test_999"

        composeRule.setContent {
            DroidMcpTheme(darkTheme = true) {
                ConnectClientQrSheet(
                    onBuildPresetJson = { preset ->
                        McpClientPresets.buildConfigJson(preset, endpoint, token)
                    },
                    onBuildQrPayload = { includeToken ->
                        McpClientPresets.buildQrPairingPayload(endpoint, token, includeToken)
                    },
                    onDismiss = {}
                )
            }
        }

        // OpenCode preset shown initially
        composeRule.onNodeWithText("Paste into opencode.json").assertIsDisplayed()

        // Switch to Claude preset
        composeRule.onNodeWithTag("preset_tab_claude_desktop").performClick()
        composeRule.onNodeWithText("Paste into claude_desktop_config.json").assertIsDisplayed()

        // Switch to Cursor preset
        composeRule.onNodeWithTag("preset_tab_cursor").performClick()
        composeRule.onNodeWithText("Paste into .cursor/mcp.json").assertIsDisplayed()

        // Switch to QR tab — defaults to safe URL-only mode
        composeRule.onNodeWithTag("preset_tab_qr").performClick()
        composeRule.onNodeWithTag("qr_code_canvas").assertIsDisplayed()
        composeRule.onNodeWithText("Safe default: QR encodes only the MCP endpoint URL.").assertIsDisplayed()

        // Opt-in toggle reveals warning & updates QR payload
        composeRule.onNodeWithTag("qr_include_token_switch").performClick()
        composeRule.onNodeWithText("Caution: Anyone scanning this QR receives full auth credentials.").assertIsDisplayed()
    }

    @Test
    fun auditInspectorScreen_rendersLiveStreamAndSwitchesToHistory() {
        val liveEvents = listOf(
            McpTrafficEvent(
                id = "live-1",
                toolName = "batch_actions",
                method = "tools/call",
                sanitizedArgs = """{"steps":[]}""",
                clientIp = "127.0.0.1",
                startedAtMs = 1_700_000_000_000L,
                status = TrafficStatus.IN_FLIGHT,
                summary = "Executing batch..."
            )
        )
        val historyLogs = listOf(
            AuditLogEntity(
                id = 42L,
                timestampMs = 1_700_000_000_000L,
                toolName = "get_device_state",
                method = "tools/call",
                sanitizedArgs = "{}",
                responsePreview = "Battery 88%",
                status = "OK",
                durationMs = 14L,
                clientIp = "127.0.0.1"
            )
        )

        composeRule.setContent {
            DroidMcpTheme(darkTheme = true) {
                AuditInspectorScreen(
                    logs = historyLogs,
                    liveTraffic = liveEvents,
                    onClearLogs = {},
                    onClearLiveTraffic = {},
                    onExportFile = { File("audit.json") to "[]" },
                    initialMode = AuditViewMode.LIVE
                )
            }
        }

        // Live Stream tab displays in-flight badge and live traffic card
        composeRule.onNodeWithTag("live_traffic_live-1").assertIsDisplayed()
        composeRule.onNodeWithText("batch_actions").assertIsDisplayed()

        // Switch to History tab -> displays export buttons and Room audit card
        composeRule.onNodeWithTag("audit_mode_history").performClick()
        composeRule.onNodeWithTag("export_logs_button").assertIsDisplayed()
        composeRule.onNodeWithTag("audit_log_42").assertIsDisplayed()
    }
}
