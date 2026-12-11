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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import com.droidmcp.agent.domain.PillAnchorPosition
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.ui.DroidMcpViewModel
import com.droidmcp.agent.ui.fx.ToolActionFxCanvas
import com.droidmcp.agent.ui.screens.AuditInspectorScreen
import com.droidmcp.agent.ui.screens.DashboardScreen
import com.droidmcp.agent.ui.screens.SurvivalScreen
import com.droidmcp.agent.ui.screens.ToolsAclScreen
import com.droidmcp.agent.ui.theme.AgentPill
import com.droidmcp.agent.ui.theme.CutoutAnchorGeometry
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
            // Default to Tactile Minimal OLED Obsidian Dark Theme; user can toggle to Hardware Chalk Light anytime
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

/**
 * 120fps Scoped State Root:
 * Only navigation chrome and fallback overlay visibility live here. Each screen route collects
 * strictly its own StateFlows so updates in Audit/Tools/Uptime never trigger root recompositions.
 */
@Composable
fun DroidMcpRootApp(
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    viewModel: DroidMcpViewModel = hiltViewModel()
) {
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

    LiquidAmbientBackdrop(orbMode = OrbMode.IDLE) {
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
                    AnimatedContent(
                        targetState = currentRoute,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(durationMillis = 150)) togetherWith
                                fadeOut(animationSpec = tween(durationMillis = 110))
                        },
                        label = "routeCrossfade"
                    ) { route ->
                        when (route) {
                            ROUTE_DASHBOARD -> DashboardRoute(
                                viewModel = viewModel,
                                darkTheme = darkTheme,
                                onToggleTheme = onToggleTheme,
                                onRequestPostNotifications = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }
                            )

                            ROUTE_SURVIVAL -> SurvivalRoute(
                                viewModel = viewModel,
                                onRequestPostNotifications = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }
                            )

                            ROUTE_TOOLS -> ToolsRoute(viewModel = viewModel)

                            ROUTE_AUDIT -> AuditRoute(viewModel = viewModel)
                        }
                    }

                    // Isolated fallback pill host so pill changes never recompose the active route
                    FallbackAgentPillHost(
                        viewModel = viewModel,
                        modifier = Modifier.fillMaxSize()
                    )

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

            // Full-bleed in-app FX fallback when system overlay isn't attached yet (0% idle CPU)
            FallbackActionFxHost(viewModel = viewModel)
        }
    }
}

@Composable
private fun FallbackActionFxHost(viewModel: DroidMcpViewModel) {
    val isFxOverlayAttached by viewModel.isActionFxOverlayAttached.collectAsStateWithLifecycle()
    if (!isFxOverlayAttached) {
        ToolActionFxCanvas(
            fxBus = viewModel.getActionFxBus(),
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun FallbackAgentPillHost(
    viewModel: DroidMcpViewModel,
    modifier: Modifier = Modifier
) {
    val pillState by viewModel.pillState.collectAsStateWithLifecycle()
    val temporarilyHidden by viewModel.pillTemporarilyHidden.collectAsStateWithLifecycle()
    val isOverlayAttached by viewModel.isOverlayAttached.collectAsStateWithLifecycle()
    if (!isOverlayAttached && !temporarilyHidden && pillState !is AgentPillState.Idle) {
        val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
        val config by viewModel.config.collectAsStateWithLifecycle()
        val alignment = when (config.pillAnchorPosition) {
            PillAnchorPosition.TOP_LEFT -> Alignment.TopStart
            PillAnchorPosition.TOP_RIGHT -> Alignment.TopEnd
            PillAnchorPosition.TOP_CENTER -> Alignment.TopCenter
        }
        Box(
            modifier = modifier.padding(top = config.pillOffsetYDp.dp),
            contentAlignment = alignment
        ) {
            AgentPill(
                state = pillState,
                tunnelState = tunnelState,
                tunnelProvider = config.tunnelProvider,
                isVisible = true,
                cutoutGeometry = CutoutAnchorGeometry(anchorPosition = config.pillAnchorPosition)
            )
        }
    }
}

@Composable
private fun DashboardRoute(
    viewModel: DroidMcpViewModel,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onRequestPostNotifications: () -> Unit
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val metrics by viewModel.serverMetrics.collectAsStateWithLifecycle()
    val tunnelState by viewModel.tunnelState.collectAsStateWithLifecycle()
    val tunnelLogs by viewModel.tunnelLogs.collectAsStateWithLifecycle()
    val pillState by viewModel.pillState.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val localLanIp by viewModel.localLanIp.collectAsStateWithLifecycle()
    val tailscaleIp by viewModel.tailscaleIp.collectAsStateWithLifecycle()
    val ngrokBinaryAvailable by viewModel.ngrokBinaryAvailable.collectAsStateWithLifecycle()
    val cloudflareBinaryAvailable by viewModel.cloudflareBinaryAvailable.collectAsStateWithLifecycle()
    val toolPolicies by viewModel.toolPolicies.collectAsStateWithLifecycle()

    val enabledToolsCount = remember(toolPolicies) {
        if (toolPolicies.isEmpty()) McpToolCatalog.allTools.size else toolPolicies.count { it.enabled }
    }

    DashboardScreen(
        config = config,
        metrics = metrics,
        tunnelState = tunnelState,
        tunnelLogs = tunnelLogs,
        pillState = pillState,
        localLanIp = localLanIp,
        tailscaleIp = tailscaleIp,
        ngrokBinaryAvailable = ngrokBinaryAvailable,
        cloudflareBinaryAvailable = cloudflareBinaryAvailable,
        enabledToolsCount = enabledToolsCount,
        darkTheme = darkTheme,
        onToggleTheme = onToggleTheme,
        onToggleServer = {
            if (!metrics.isRunning && !permissions.postNotificationsGranted) {
                onRequestPostNotifications()
            }
            viewModel.toggleServer()
        },
        onStartTunnel = viewModel::startTunnel,
        onStopTunnel = viewModel::stopTunnel,
        onClearTunnelLogs = viewModel::clearTunnelLogs,
        onExportTunnelLogs = viewModel::exportTunnelLogs,
        onRotateToken = viewModel::rotateBearerToken,
        onSelectTier = viewModel::updateExecutionTier,
        onBuildMcpConfig = viewModel::buildMcpClientConfigJson,
        onBuildQrPayload = viewModel::buildQrPairingPayload,
        onToggleActionVisualFx = viewModel::updateActionVisualFxEnabled,
        onUpdatePillPosition = viewModel::updatePillPosition,
        onPreviewFx = viewModel::previewFx,
        onPreviewPillState = viewModel::previewPillState,
        onSaveSettings = viewModel::saveServerAndTunnelSettings
    )
}

@Composable
private fun SurvivalRoute(
    viewModel: DroidMcpViewModel,
    onRequestPostNotifications: () -> Unit
) {
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val diagnosticResult by viewModel.diagnosticResult.collectAsStateWithLifecycle()
    val runningDiagnostic by viewModel.runningDiagnostic.collectAsStateWithLifecycle()

    SurvivalScreen(
        permissions = permissions,
        wakeLockMode = config.wakeLockMode,
        diagnosticResult = diagnosticResult,
        runningDiagnostic = runningDiagnostic,
        permissionInspector = viewModel.getPermissionInspector(),
        onRequestPostNotifications = onRequestPostNotifications,
        onSelectWakeLockMode = viewModel::updateWakeLockMode,
        onRunDiagnostic = viewModel::runSurvivalDiagnostic
    )
}

@Composable
private fun ToolsRoute(viewModel: DroidMcpViewModel) {
    val toolPolicies by viewModel.toolPolicies.collectAsStateWithLifecycle()
    val blockedPackages by viewModel.blockedPackages.collectAsStateWithLifecycle()
    val toolTestState by viewModel.toolTestState.collectAsStateWithLifecycle()

    ToolsAclScreen(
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
}

@Composable
private fun AuditRoute(viewModel: DroidMcpViewModel) {
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val trafficEvents by viewModel.trafficEvents.collectAsStateWithLifecycle()

    AuditInspectorScreen(
        logs = auditLogs,
        liveTraffic = trafficEvents,
        onClearLogs = viewModel::clearAuditLogs,
        onClearLiveTraffic = viewModel::clearTrafficStream,
        onExportFile = viewModel::exportAuditLogsToFile
    )
}
