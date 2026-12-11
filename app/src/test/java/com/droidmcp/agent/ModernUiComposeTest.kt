package com.droidmcp.agent

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.data.db.AuditLogEntity
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.PermissionSnapshot
import com.droidmcp.agent.domain.ServerMetrics
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.mcp.McpClientPresets
import com.droidmcp.agent.mcp.McpTrafficEvent
import com.droidmcp.agent.mcp.TrafficStatus
import com.droidmcp.agent.service.PermissionInspector
import com.droidmcp.agent.ui.ToolTestState
import com.droidmcp.agent.ui.screens.AuditInspectorScreen
import com.droidmcp.agent.ui.screens.AuditViewMode
import com.droidmcp.agent.ui.screens.ConnectClientQrSheet
import com.droidmcp.agent.ui.screens.DashboardScreen
import com.droidmcp.agent.ui.screens.SurvivalScreen
import com.droidmcp.agent.ui.screens.ToolsAclScreen
import com.example.ui.theme.DroidMcpTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ModernUiComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun secureConfigStore_persistsDarkThemeAcrossColdRestart() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val prefsFile = File(context.cacheDir, "test_theme_prefs_${UUID.randomUUID()}.preferences_pb")
        try {
            val job1 = SupervisorJob()
            val ds1 = PreferenceDataStoreFactory.create(scope = CoroutineScope(job1 + Dispatchers.IO)) { prefsFile }
            val store1 = SecureConfigStore(context, ds1)
            assertTrue(store1.awaitLoadedConfig().darkTheme)

            store1.updateDarkTheme(false)
            assertFalse(store1.awaitLoadedConfig().darkTheme)
            store1.close()
            job1.cancel()
            job1.join()

            // Simulate cold restart reading the exact same DataStore file
            val job2 = SupervisorJob()
            val ds2 = PreferenceDataStoreFactory.create(scope = CoroutineScope(job2 + Dispatchers.IO)) { prefsFile }
            val store2 = SecureConfigStore(context, ds2)
            assertFalse(store2.awaitLoadedConfig().darkTheme)
            store2.close()
            job2.cancel()
            job2.join()
        } finally {
            prefsFile.delete()
        }
    }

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
    fun dashboardScreen_showsMissingPermissionsBannerAndJumpsToSystem() {
        var openedSystemTab = false
        var selectedTier: ExecutionTier? = null

        composeRule.setContent {
            DroidMcpTheme(darkTheme = true) {
                DashboardScreen(
                    config = AgentConfig(),
                    metrics = ServerMetrics(isRunning = true, port = 8765, totalRequests = 12),
                    tunnelState = TunnelState.Disconnected,
                    tunnelLogs = emptyList(),
                    pillState = AgentPillState.Idle,
                    permissions = PermissionSnapshot(
                        accessibilityEnabled = false,
                        overlayGranted = false,
                        batteryOptimizationIgnored = true,
                        notificationListenerEnabled = true,
                        postNotificationsGranted = true
                    ),
                    localLanIp = "192.168.1.42",
                    tailscaleIp = null,
                    ngrokBinaryAvailable = false,
                    cloudflareBinaryAvailable = false,
                    enabledToolsCount = 24,
                    darkTheme = true,
                    onToggleTheme = {},
                    onToggleServer = {},
                    onStartTunnel = {},
                    onStopTunnel = {},
                    onClearTunnelLogs = {},
                    onExportTunnelLogs = { "" },
                    onSelectTier = { selectedTier = it },
                    onBuildMcpConfig = { "{}" },
                    onBuildQrPayload = { "http://192.168.1.42:8765/mcp" },
                    onOpenSystemTab = { openedSystemTab = true }
                )
            }
        }

        // Above-the-fold hero console and missing-permissions callout banner
        composeRule.onNodeWithTag("hero_engine_console").assertIsDisplayed()
        composeRule.onNodeWithTag("missing_permissions_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("missing_permissions_banner").performClick()
        assertTrue(openedSystemTab)

        // Execution tier segmented control responds to selection
        composeRule.onNode(hasScrollToIndexAction())
            .performScrollToNode(hasTestTag("tier_observe_only"))
        composeRule.onNodeWithTag("tier_observe_only").performClick()
        assertEquals(ExecutionTier.OBSERVE_ONLY, selectedTier)
    }

    @Test
    fun toolsAclScreen_filtersByCategoryAndShowsDenseRows() {
        composeRule.setContent {
            DroidMcpTheme(darkTheme = true) {
                ToolsAclScreen(
                    policies = emptyList(),
                    blockedPackages = emptyList(),
                    toolTestState = ToolTestState(),
                    onSetToolEnabled = { _, _ -> },
                    onSetToolRequiresHitl = { _, _ -> },
                    onRunToolTest = { _, _ -> },
                    onAddBlockedPackage = { _, _ -> },
                    onSetBlockedPackageEnabled = { _, _ -> },
                    onRemoveBlockedPackage = {}
                )
            }
        }

        composeRule.onNodeWithTag("tools_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_perception").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_perception").performClick()
        composeRule.onNodeWithTag("tool_card_get_current_activity").assertIsDisplayed()
    }

    @Test
    fun survivalScreen_collapsesGrantedPermissionsAndShowsOverlayStudio() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val inspector = PermissionInspector(context)

        composeRule.setContent {
            DroidMcpTheme(darkTheme = true) {
                SurvivalScreen(
                    config = AgentConfig(),
                    permissions = PermissionSnapshot(
                        accessibilityEnabled = false,
                        overlayGranted = true,
                        batteryOptimizationIgnored = true,
                        notificationListenerEnabled = true,
                        postNotificationsGranted = true
                    ),
                    diagnosticResult = null,
                    runningDiagnostic = false,
                    permissionInspector = inspector,
                    onRequestPostNotifications = {},
                    onSelectWakeLockMode = {},
                    onRunDiagnostic = {},
                    onToggleActionVisualFx = {},
                    onUpdatePillPosition = { _, _ -> },
                    onPreviewFx = {},
                    onPreviewPillState = {},
                    onRotateToken = {},
                    onSaveSettings = { _, _, _, _, _, _, _, _, _, _, _ -> }
                )
            }
        }

        // Missing permission stays prominent, granted permissions collapse into summary row
        composeRule.onNodeWithTag("perm_accessibility").assertIsDisplayed()
        composeRule.onNodeWithTag("granted_permissions_summary").assertIsDisplayed()

        // Overlay & Visual FX Studio is integrated in System screen
        composeRule.onNode(hasScrollToIndexAction())
            .performScrollToNode(hasTestTag("action_visual_fx_switch"))
        composeRule.onNodeWithTag("action_visual_fx_switch").assertIsDisplayed()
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
        composeRule.onNodeWithTag("activity_filter_errors").assertIsDisplayed()

        // Switch to History tab -> displays export buttons and Room audit card
        composeRule.onNodeWithTag("audit_mode_history").performClick()
        composeRule.onNodeWithTag("export_logs_button").assertIsDisplayed()
        composeRule.onNodeWithTag("audit_log_42").assertIsDisplayed()
    }
}
