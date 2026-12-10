package com.example

import android.Manifest
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.ui.DroidMcpViewModel
import com.droidmcp.agent.ui.screens.AuditInspectorScreen
import com.droidmcp.agent.ui.screens.DashboardScreen
import com.droidmcp.agent.ui.screens.SurvivalScreen
import com.droidmcp.agent.ui.screens.ToolsAclScreen
import com.droidmcp.agent.ui.theme.AgentPill
import com.droidmcp.agent.ui.theme.LiquidAmbientBackdrop
import com.droidmcp.agent.ui.theme.LiquidGlassBottomPillBar
import com.droidmcp.agent.ui.theme.NavTabItem
import com.droidmcp.agent.ui.theme.OrbMode
import com.example.ui.theme.DroidMcpTheme
import dagger.hilt.android.AndroidEntryPoint

private const val ROUTE_DASHBOARD = "dashboard"
private const val ROUTE_SURVIVAL = "survival"
private const val ROUTE_TOOLS = "tools"
private const val ROUTE_AUDIT = "audit"

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            // Default to lush Obsidian Liquid Glass Dark Theme; user can toggle to Daylight Crystal anytime
            var darkTheme by rememberSaveable { mutableStateOf(true) }

            SideEffect {
                if (darkTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    )
                }
            }

            DroidMcpTheme(darkTheme = darkTheme) {
                DroidMcpRootApp(
                    darkTheme = darkTheme,
                    onToggleTheme = { darkTheme = !darkTheme }
                )
            }
        }
    }
}

@Composable
fun DroidMcpRootApp(
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    viewModel: DroidMcpViewModel = hiltViewModel()
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val metrics by viewModel.serverMetrics.collectAsStateWithLifecycle()
    val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val toolPolicies by viewModel.toolPolicies.collectAsStateWithLifecycle()
    val blockedPackages by viewModel.blockedPackages.collectAsStateWithLifecycle()
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val pillState by viewModel.pillState.collectAsStateWithLifecycle()
    val isOverlayAttached by viewModel.isOverlayAttached.collectAsStateWithLifecycle()
    val localLanIp by viewModel.localLanIp.collectAsStateWithLifecycle()
    val diagnosticResult by viewModel.diagnosticResult.collectAsStateWithLifecycle()
    val runningDiagnostic by viewModel.runningDiagnostic.collectAsStateWithLifecycle()
    val toolTestState by viewModel.toolTestState.collectAsStateWithLifecycle()
    val ngrokBinaryAvailable by viewModel.ngrokBinaryAvailable.collectAsStateWithLifecycle()

    var currentRoute by rememberSaveable { mutableStateOf(ROUTE_DASHBOARD) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshEnvironment()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshEnvironment()
    }

    if (currentRoute != ROUTE_DASHBOARD) {
        BackHandler { currentRoute = ROUTE_DASHBOARD }
    }

    val tabs = remember {
        listOf(
            NavTabItem(ROUTE_DASHBOARD, "Dashboard", Icons.Default.Dashboard),
            NavTabItem(ROUTE_SURVIVAL, "Survival", Icons.Default.HealthAndSafety),
            NavTabItem(ROUTE_TOOLS, "Tools", Icons.Default.Build),
            NavTabItem(ROUTE_AUDIT, "Audit", Icons.AutoMirrored.Filled.ReceiptLong)
        )
    }

    val orbMode = when {
        pillState is AgentPillState.Executing || pillState is AgentPillState.AwaitingHitl -> OrbMode.AGENT_ACTIVE
        tunnelState is TunnelState.Online && metrics.isRunning -> OrbMode.TUNNEL_LIVE
        metrics.isRunning -> OrbMode.LOCAL_ACTIVE
        else -> OrbMode.IDLE
    }

    val enabledToolsCount = remember(toolPolicies) {
        if (toolPolicies.isEmpty()) McpToolCatalog.allTools.size else toolPolicies.count { it.enabled }
    }

    LiquidAmbientBackdrop(orbMode = orbMode) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 840.dp

            Row(modifier = Modifier.fillMaxSize()) {
                if (useRail) {
                    NavigationRail(
                        containerColor = Color.Transparent,
                        modifier = Modifier.statusBarsPadding()
                    ) {
                        tabs.forEach { tab ->
                            NavigationRailItem(
                                selected = currentRoute == tab.route,
                                onClick = { currentRoute = tab.route },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .statusBarsPadding()
                ) {
                    when (currentRoute) {
                        ROUTE_DASHBOARD -> DashboardScreen(
                            config = config,
                            metrics = metrics,
                            tunnelState = tunnelState,
                            pillState = pillState,
                            localLanIp = localLanIp,
                            ngrokBinaryAvailable = ngrokBinaryAvailable,
                            enabledToolsCount = enabledToolsCount,
                            darkTheme = darkTheme,
                            onToggleTheme = onToggleTheme,
                            onToggleServer = {
                                if (!metrics.isRunning &&
                                    !permissions.postNotificationsGranted &&
                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                                ) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                viewModel.toggleServer()
                            },
                            onStartTunnel = viewModel::startTunnel,
                            onStopTunnel = viewModel::stopTunnel,
                            onRotateToken = viewModel::rotateBearerToken,
                            onSelectTier = viewModel::updateExecutionTier,
                            onBuildMcpConfig = viewModel::buildMcpClientConfigJson,
                            onSaveSettings = viewModel::saveServerAndTunnelSettings
                        )

                        ROUTE_SURVIVAL -> SurvivalScreen(
                            permissions = permissions,
                            wakeLockMode = config.wakeLockMode,
                            diagnosticResult = diagnosticResult,
                            runningDiagnostic = runningDiagnostic,
                            permissionInspector = viewModel.getPermissionInspector(),
                            onRequestPostNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onSelectWakeLockMode = viewModel::updateWakeLockMode,
                            onRunDiagnostic = viewModel::runSurvivalDiagnostic
                        )

                        ROUTE_TOOLS -> ToolsAclScreen(
                            policies = toolPolicies,
                            blockedPackages = blockedPackages,
                            toolTestState = toolTestState,
                            onSetToolEnabled = viewModel::setToolEnabled,
                            onSetToolRequiresHitl = viewModel::setToolRequiresHitl,
                            onRunToolTest = viewModel::runToolTest,
                            onAddBlockedPackage = viewModel::addBlockedPackage,
                            onSetBlockedPackageEnabled = viewModel::setBlockedPackageEnabled,
                            onRemoveBlockedPackage = viewModel::removeBlockedPackage
                        )

                        ROUTE_AUDIT -> AuditInspectorScreen(
                            logs = auditLogs,
                            onClearLogs = viewModel::clearAuditLogs,
                            onExportFile = viewModel::exportAuditLogsToFile
                        )
                    }

                    // Single-source-of-truth in-app fallback: renders only when the system overlay
                    // is not attached so there is never more than one pill visible on screen.
                    if (!isOverlayAttached && pillState !is AgentPillState.Idle) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 6.dp)
                        ) {
                            AgentPill(
                                state = pillState,
                                tunnelState = tunnelState,
                                tunnelProvider = config.tunnelProvider,
                                isVisible = true
                            )
                        }
                    }

                    if (!useRail) {
                        LiquidGlassBottomPillBar(
                            tabs = tabs,
                            selectedRoute = currentRoute,
                            onSelect = { currentRoute = it },
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }
            }
        }
    }
}
