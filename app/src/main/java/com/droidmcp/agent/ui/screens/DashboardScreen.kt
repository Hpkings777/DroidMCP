package com.droidmcp.agent.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.PermissionSnapshot
import com.droidmcp.agent.domain.ServerMetrics
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.mcp.McpClientPreset
import com.droidmcp.agent.ui.theme.DeckGroupedList
import com.droidmcp.agent.ui.theme.DeckHairlineDivider
import com.droidmcp.agent.ui.theme.DeckHeroSurface
import com.droidmcp.agent.ui.theme.DeckSectionLabel
import com.droidmcp.agent.ui.theme.DeckSegmentedControl
import com.droidmcp.agent.ui.theme.DeckTelemetryReadout
import com.droidmcp.agent.ui.theme.LiquidStatusOrb
import com.droidmcp.agent.ui.theme.OrbMode
import com.droidmcp.agent.ui.theme.StatusBadgePill
import com.droidmcp.agent.ui.theme.tactilePressScale
import com.example.R
import com.example.ui.theme.DotoDisplayFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.coroutines.delay

@Composable
fun DashboardScreen(
    config: AgentConfig,
    metrics: ServerMetrics,
    tunnelState: TunnelState,
    tunnelLogs: List<String>,
    pillState: AgentPillState,
    permissions: PermissionSnapshot,
    localLanIp: String,
    tailscaleIp: String?,
    ngrokBinaryAvailable: Boolean,
    cloudflareBinaryAvailable: Boolean,
    enabledToolsCount: Int,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onToggleServer: () -> Unit,
    onStartTunnel: () -> Unit,
    onStopTunnel: () -> Unit,
    onClearTunnelLogs: () -> Unit,
    onExportTunnelLogs: () -> String,
    onSelectTier: (ExecutionTier) -> Unit,
    onBuildMcpConfig: (McpClientPreset) -> String,
    onBuildQrPayload: (Boolean) -> String,
    onOpenSystemTab: () -> Unit,
    isGeminiLiveActive: Boolean = false,
    onOpenGeminiLive: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current
    val haptics = LocalHapticFeedback.current

    var connectSheetInitialTab by remember { mutableStateOf<ConnectSheetTab?>(null) }
    var tunnelLogsExpanded by remember { mutableStateOf(false) }
    var showFullTunnelLogSheet by remember { mutableStateOf(false) }

    val tunnelActive = tunnelState is TunnelState.Online || tunnelState is TunnelState.Connecting
    val orbMode = when {
        pillState is AgentPillState.Executing || pillState is AgentPillState.AwaitingHitl -> OrbMode.AGENT_ACTIVE
        tunnelState is TunnelState.Online -> OrbMode.TUNNEL_LIVE
        metrics.isRunning -> OrbMode.LOCAL_ACTIVE
        else -> OrbMode.IDLE
    }

    // Restrained state-reactive accenting for the Hero Surface
    val heroAccent = when {
        pillState is AgentPillState.AwaitingHitl -> palette.amber
        pillState is AgentPillState.Error -> palette.signalRed
        pillState is AgentPillState.Executing -> palette.activeCyan
        tunnelState is TunnelState.Error -> palette.signalRed
        tunnelState is TunnelState.Online || metrics.isRunning -> palette.emerald
        else -> palette.slate
    }

    val heroStatusWord = when {
        pillState is AgentPillState.AwaitingHitl -> "HITL WAIT"
        pillState is AgentPillState.Executing -> "EXECUTING"
        tunnelState is TunnelState.Online -> "TUNNEL LIVE"
        metrics.isRunning -> "ONLINE"
        else -> "STANDBY"
    }

    val activeEndpointUrl = remember(tunnelState, config.bindAllInterfaces, config.localPort, localLanIp, tailscaleIp) {
        when (tunnelState) {
            is TunnelState.Online -> "${tunnelState.publicUrl}/mcp"
            else -> {
                val host = when {
                    !config.bindAllInterfaces -> "127.0.0.1"
                    !tailscaleIp.isNullOrBlank() -> tailscaleIp
                    else -> localLanIp
                }
                "http://$host:${config.localPort}/mcp"
            }
        }
    }

    val endpointScopeLabel = remember(tunnelState, config.bindAllInterfaces, tailscaleIp) {
        when (tunnelState) {
            is TunnelState.Online -> "${config.tunnelProvider.shortLabel.uppercase()} HTTPS"
            else -> when {
                !config.bindAllInterfaces -> "LOOPBACK ONLY"
                !tailscaleIp.isNullOrBlank() -> "TAILSCALE MESH"
                else -> "LOCAL WI-FI LAN"
            }
        }
    }

    val missingCriticalCount = remember(permissions) {
        var count = 0
        if (!permissions.accessibilityEnabled) count++
        if (!permissions.overlayGranted) count++
        count
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Compact Control Top Bar
            item(key = "control_top_bar", contentType = "top_bar") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.droidmcp_icon_1796899403946),
                            contentDescription = "DroidMCP Emblem",
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "DROIDMCP",
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontFamily = DotoDisplayFamily,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 20.sp,
                                        letterSpacing = 1.4.sp
                                    ),
                                    color = palette.primaryText
                                )
                                Spacer(modifier = Modifier.width(7.dp))
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(heroAccent)
                                )
                            }
                            Text(
                                text = "LOCAL :${config.localPort} // ${config.tunnelProvider.shortLabel.uppercase()}",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.5.sp,
                                    letterSpacing = 0.6.sp
                                ),
                                color = palette.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GeminiLiveEntryChip(
                            isLiveActive = isGeminiLiveActive,
                            onClick = onOpenGeminiLive
                        )
                        TopBarIconButton(
                            icon = Icons.Default.QrCode2,
                            contentDescription = "Connect MCP Client or QR",
                            onClick = { connectSheetInitialTab = ConnectSheetTab.QR },
                            testTag = "open_qr_connect_button"
                        )
                        TopBarIconButton(
                            icon = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = "Toggle Dark or Light Theme",
                            onClick = onToggleTheme,
                            testTag = "toggle_theme_button"
                        )
                    }
                }
            }

            // 2. Slim Inline Missing Critical Permissions Banner (only if Accessibility or Overlay missing)
            if (missingCriticalCount > 0) {
                item(key = "missing_perms_banner", contentType = "callout") {
                    val missingText = when {
                        !permissions.accessibilityEnabled && !permissions.overlayGranted ->
                            "Accessibility & Overlay permissions needed"
                        !permissions.accessibilityEnabled ->
                            "Enable Accessibility Service for phone automation"
                        else ->
                            "Enable Overlay permission for Agent Pill & FX"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.amber.copy(alpha = if (palette.isDark) 0.13f else 0.10f))
                            .border(1.dp, palette.amber.copy(alpha = 0.38f), RoundedCornerShape(12.dp))
                            .clickable(onClick = onOpenSystemTab)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("missing_permissions_banner"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = palette.amber,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = missingText,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "SYSTEM",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = palette.amber
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Open System tab",
                            tint = palette.amber,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // 3. TIER 1 — Streamlined Hero Engine Console (Visible above the fold)
            item(key = "hero_engine_console", contentType = "hero") {
                DeckHeroSurface(
                    accentColor = heroAccent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hero_engine_console")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            StatusBadgePill(
                                text = when (pillState) {
                                    is AgentPillState.Executing -> "TOOL • ${pillState.toolName}"
                                    is AgentPillState.AwaitingHitl -> "APPROVAL NEEDED"
                                    else -> if (metrics.isRunning) "MCP ENGINE LIVE" else "ENGINE STOPPED"
                                },
                                color = heroAccent
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = heroStatusWord,
                                style = MaterialTheme.typography.displaySmall.copy(
                                    fontFamily = DotoDisplayFamily,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 28.sp,
                                    lineHeight = 30.sp,
                                    letterSpacing = 1.sp
                                ),
                                color = palette.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(10.dp))

                            // Inline Tunnel Quick-Toggle Pill
                            if (config.tunnelProvider.isPublicTunnel) {
                                val tunnelPillInteraction = remember { MutableInteractionSource() }
                                val canQuickToggleTunnel = when (config.tunnelProvider) {
                                    TunnelProviderType.NGROK -> ngrokBinaryAvailable && config.ngrokAuthToken.isNotBlank()
                                    TunnelProviderType.CLOUDFLARE -> cloudflareBinaryAvailable
                                    else -> true
                                }
                                val tunnelPillColor = when (tunnelState) {
                                    is TunnelState.Online -> palette.emerald
                                    is TunnelState.Connecting -> palette.amber
                                    is TunnelState.Error -> palette.signalRed
                                    else -> palette.mutedText
                                }
                                val tunnelLabel = when (tunnelState) {
                                    is TunnelState.Online -> "${config.tunnelProvider.shortLabel} Live • Stop"
                                    is TunnelState.Connecting -> "Connecting…"
                                    is TunnelState.Error -> "Retry ${config.tunnelProvider.shortLabel}"
                                    else -> if (canQuickToggleTunnel) "Start ${config.tunnelProvider.shortLabel}" else "Configure ${config.tunnelProvider.shortLabel}"
                                }
                                Row(
                                    modifier = Modifier
                                        .tactilePressScale(0.96f, tunnelPillInteraction)
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (tunnelActive) tunnelPillColor.copy(alpha = 0.16f)
                                            else palette.surfaceElevated
                                        )
                                        .border(
                                            1.dp,
                                            if (tunnelActive) tunnelPillColor.copy(alpha = 0.50f) else palette.hairline,
                                            RoundedCornerShape(10.dp)
                                        )
                                        .clickable(
                                            interactionSource = tunnelPillInteraction,
                                            indication = ripple(bounded = true, color = tunnelPillColor),
                                            onClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                when {
                                                    tunnelActive -> onStopTunnel()
                                                    !canQuickToggleTunnel -> onOpenSystemTab()
                                                    else -> onStartTunnel()
                                                }
                                            }
                                        )
                                        .padding(horizontal = 11.dp, vertical = 7.dp)
                                        .testTag("hero_tunnel_toggle_button"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (tunnelActive) Icons.Default.Cloud else Icons.Default.CloudOff,
                                        contentDescription = null,
                                        tint = tunnelPillColor,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = tunnelLabel.uppercase(),
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 0.5.sp
                                        ),
                                        color = if (tunnelActive) tunnelPillColor else palette.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else {
                                Text(
                                    text = "Local / Private Mesh mode",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.mutedText
                                )
                            }
                        }

                        // Compact Tactile Hardware Power Dial
                        LiquidStatusOrb(
                            mode = orbMode,
                            size = 88.dp,
                            onClick = onToggleServer
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    DeckHairlineDivider(insetStart = 0.dp)
                    Spacer(modifier = Modifier.height(12.dp))

                    // Compact 3-Metric Inline Telemetry Strip (borderless Tier 3)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        UptimeTelemetryCell(
                            isRunning = metrics.isRunning,
                            startedAtMs = metrics.startedAtMs,
                            modifier = Modifier.weight(1f)
                        )
                        DeckTelemetryReadout(
                            value = metrics.totalRequests.toString(),
                            label = if (metrics.requestsPerMinute > 0) "REQ (${metrics.requestsPerMinute}/M)" else "REQUESTS",
                            valueColor = palette.primaryText,
                            useDisplayFont = true,
                            modifier = Modifier.weight(1f)
                        )
                        DeckTelemetryReadout(
                            value = enabledToolsCount.toString(),
                            label = "ACTIVE TOOLS",
                            valueColor = if (metrics.isRunning) palette.emerald else palette.primaryText,
                            useDisplayFont = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 4. TIER 2 — Clean Endpoint Container + Expandable Tunnel Logs Drawer
            item(key = "endpoint_group", contentType = "endpoint") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeckSectionLabel(
                        title = "Active MCP Endpoint",
                        trailing = {
                            Text(
                                text = endpointScopeLabel,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.5.sp
                                ),
                                color = if (tunnelState is TunnelState.Online) palette.emerald else palette.mutedText
                            )
                        }
                    )

                    DeckGroupedList {
                        // Primary URL Row with 1-tap Copy & QR
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { copyTextToClipboard(context, "MCP Endpoint", activeEndpointUrl) }
                                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
                                .testTag("active_endpoint_row"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeEndpointUrl,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp
                                    ),
                                    color = palette.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (tunnelState is TunnelState.Error) {
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = tunnelState.reason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.signalRed,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(
                                onClick = { copyTextToClipboard(context, "MCP Endpoint", activeEndpointUrl) },
                                modifier = Modifier.testTag("copy_endpoint_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copy MCP Endpoint",
                                    tint = palette.primaryText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { connectSheetInitialTab = ConnectSheetTab.QR },
                                modifier = Modifier.testTag("endpoint_qr_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCode2,
                                    contentDescription = "Open QR Pairing",
                                    tint = palette.primaryText,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }

                        DeckHairlineDivider(insetStart = 14.dp)

                        // Expandable Tunnel Logs Drawer (collapsed by default — zero clutter)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clickable { tunnelLogsExpanded = !tunnelLogsExpanded }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("toggle_tunnel_logs_drawer"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Terminal,
                                    contentDescription = null,
                                    tint = palette.mutedText,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Tunnel Diagnostics",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = palette.primaryText
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${tunnelLogs.size} lines",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp
                                    ),
                                    color = palette.mutedText
                                )
                            }
                            Icon(
                                imageVector = if (tunnelLogsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = "Toggle tunnel logs",
                                tint = palette.mutedText,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        AnimatedVisibility(
                            visible = tunnelLogsExpanded,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val tailPreview = remember(tunnelLogs) {
                                    if (tunnelLogs.isEmpty()) {
                                        "No tunnel log lines captured yet."
                                    } else {
                                        tunnelLogs.takeLast(8).joinToString("\n")
                                    }
                                }
                                Text(
                                    text = tailPreview,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.5.sp,
                                        lineHeight = 15.sp
                                    ),
                                    color = palette.mutedText,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.codeSurface)
                                        .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                                        .padding(10.dp)
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(
                                        onClick = { copyTextToClipboard(context, "Tunnel Log", onExportTunnelLogs()) },
                                        enabled = tunnelLogs.isNotEmpty()
                                    ) {
                                        Text("Copy", color = palette.primaryText)
                                    }
                                    TextButton(
                                        onClick = onClearTunnelLogs,
                                        enabled = tunnelLogs.isNotEmpty()
                                    ) {
                                        Text("Clear", color = palette.mutedText)
                                    }
                                    TextButton(onClick = { showFullTunnelLogSheet = true }) {
                                        Text("Full Console", color = palette.activeCyan)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5. Compact Execution Tier Segmented Control
            item(key = "execution_tier_section", contentType = "tier") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeckSectionLabel(title = "Execution Safety Tier")
                    DeckSegmentedControl(
                        items = ExecutionTier.entries,
                        selectedItem = config.executionTier,
                        labelProvider = { it.shortLabel },
                        onSelect = onSelectTier,
                        testTagProvider = { "tier_${it.name.lowercase()}" },
                        dotColorProvider = { tier ->
                            when (tier) {
                                ExecutionTier.OBSERVE_ONLY -> palette.slate
                                ExecutionTier.GUARDED_CONTROL -> palette.amber
                                ExecutionTier.FULL_AUTONOMOUS -> palette.emerald
                            }
                        }
                    )
                    Text(
                        text = config.executionTier.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }

            // 6. Quick Client Presets Strip (1-tap OpenCode / Claude / Cursor / QR)
            item(key = "client_presets_strip", contentType = "presets") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeckSectionLabel(title = "Client Presets")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ConnectSheetTab.entries.forEach { tab ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(palette.groupedSurface)
                                    .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                                    .clickable { connectSheetInitialTab = tab }
                                    .padding(vertical = 11.dp, horizontal = 6.dp)
                                    .testTag("quick_preset_${tab.name.lowercase()}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = tab.label.uppercase(),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.5.sp
                                    ),
                                    color = palette.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    connectSheetInitialTab?.let { initialTab ->
        ConnectClientQrSheet(
            initialTab = initialTab,
            onBuildPresetJson = onBuildMcpConfig,
            onBuildQrPayload = onBuildQrPayload,
            onDismiss = { connectSheetInitialTab = null }
        )
    }

    if (showFullTunnelLogSheet) {
        TunnelLogBottomSheet(
            logs = tunnelLogs,
            onCopy = { copyTextToClipboard(context, "Tunnel Diagnostic Log", onExportTunnelLogs()) },
            onClear = onClearTunnelLogs,
            onDismiss = { showFullTunnelLogSheet = false }
        )
    }
}

/**
 * Isolated leaf composable for the 1-second uptime clock so ticks NEVER recompose DashboardScreen.
 */
@Composable
private fun UptimeTelemetryCell(
    isRunning: Boolean,
    startedAtMs: Long,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    var uptimeSeconds by remember(isRunning, startedAtMs) { mutableLongStateOf(0L) }

    LaunchedEffect(isRunning, startedAtMs) {
        if (!isRunning || startedAtMs <= 0L) {
            uptimeSeconds = 0L
            return@LaunchedEffect
        }
        while (true) {
            uptimeSeconds = ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    DeckTelemetryReadout(
        value = formatCompactUptime(uptimeSeconds),
        label = "UPTIME",
        valueColor = if (isRunning) palette.primaryText else palette.mutedText,
        useDisplayFont = true,
        modifier = modifier
    )
}

@Composable
private fun TopBarIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String
) {
    val palette = LocalLiquidGlass.current
    val shape = remember { RoundedCornerShape(12.dp) }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .tactilePressScale(0.93f, interaction)
            .size(44.dp)
            .clip(shape)
            .background(palette.groupedSurface)
            .border(1.dp, palette.hairline, shape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = palette.primaryText),
                onClick = onClick
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = palette.primaryText,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun GeminiLiveEntryChip(
    isLiveActive: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalLiquidGlass.current
    val shape = remember { RoundedCornerShape(12.dp) }
    val interaction = remember { MutableInteractionSource() }
    val accent = if (isLiveActive) palette.emerald else palette.activeCyan
    Row(
        modifier = Modifier
            .tactilePressScale(0.93f, interaction)
            .height(44.dp)
            .clip(shape)
            .background(accent.copy(alpha = if (isLiveActive) 0.22f else 0.12f))
            .border(1.dp, accent.copy(alpha = if (isLiveActive) 0.72f else 0.42f), shape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = true, color = accent),
                onClick = onClick
            )
            .padding(horizontal = 11.dp)
            .testTag("open_gemini_live_button"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = Icons.Default.GraphicEq,
            contentDescription = "Open Gemini Live Test Mode",
            tint = accent,
            modifier = Modifier.size(17.dp)
        )
        Text(
            text = if (isLiveActive) "LIVE" else "LIVE",
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp
            ),
            color = if (isLiveActive) accent else palette.primaryText
        )
    }
}

private fun formatCompactUptime(totalSec: Long): String {
    if (totalSec <= 0L) return "0s"
    val hours = totalSec / 3600
    val minutes = (totalSec % 3600) / 60
    val seconds = totalSec % 60
    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}
