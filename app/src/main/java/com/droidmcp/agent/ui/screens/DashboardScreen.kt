package com.droidmcp.agent.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.PillAnchorPosition
import com.droidmcp.agent.domain.ServerMetrics
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.mcp.McpClientPreset
import com.droidmcp.agent.mcp.QrCodeMatrixEncoder
import com.droidmcp.agent.ui.theme.LiquidGlassCard
import com.droidmcp.agent.ui.theme.LiquidSectionHeader
import com.droidmcp.agent.ui.theme.LiquidStatusOrb
import com.droidmcp.agent.ui.theme.OrbMode
import com.droidmcp.agent.ui.theme.QrCodeCanvas
import com.droidmcp.agent.ui.theme.StatusBadgePill
import com.droidmcp.agent.ui.theme.TactileMetricCell
import com.droidmcp.agent.ui.theme.liquidSwitchColors
import com.droidmcp.agent.ui.theme.liquidTextFieldColors
import com.example.R
import com.example.ui.theme.DotoDisplayFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.coroutines.delay

enum class ConnectSheetTab(val label: String) {
    OPENCODE("OpenCode"),
    CLAUDE("Claude"),
    CURSOR("Cursor"),
    QR("QR")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    config: AgentConfig,
    metrics: ServerMetrics,
    tunnelState: TunnelState,
    tunnelLogs: List<String> = emptyList(),
    pillState: AgentPillState,
    localLanIp: String,
    tailscaleIp: String? = null,
    ngrokBinaryAvailable: Boolean,
    cloudflareBinaryAvailable: Boolean = false,
    enabledToolsCount: Int,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onToggleServer: () -> Unit,
    onStartTunnel: () -> Unit,
    onStopTunnel: () -> Unit,
    onClearTunnelLogs: () -> Unit = {},
    onExportTunnelLogs: () -> String = { tunnelLogs.joinToString("\n") },
    onRotateToken: () -> Unit,
    onSelectTier: (ExecutionTier) -> Unit,
    onBuildMcpConfig: (McpClientPreset) -> String,
    onBuildQrPayload: (Boolean) -> String = { "" },
    onToggleActionVisualFx: (Boolean) -> Unit = {},
    onUpdatePillPosition: (PillAnchorPosition, Int) -> Unit = { _, _ -> },
    onPreviewFx: (String) -> Unit = {},
    onPreviewPillState: (String) -> Unit = {},
    onSaveSettings: (Int, Boolean, TunnelProviderType, String, String, String, String, Boolean, Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current
    val haptics = LocalHapticFeedback.current

    var showSettingsSheet by remember { mutableStateOf(false) }
    var showTunnelLogSheet by remember { mutableStateOf(false) }
    var connectSheetInitialTab by remember { mutableStateOf<ConnectSheetTab?>(null) }
    var revealToken by remember { mutableStateOf(false) }

    val orbMode = when {
        pillState is AgentPillState.Executing || pillState is AgentPillState.AwaitingHitl -> OrbMode.AGENT_ACTIVE
        tunnelState is TunnelState.Online && metrics.isRunning -> OrbMode.TUNNEL_LIVE
        metrics.isRunning -> OrbMode.LOCAL_ACTIVE
        else -> OrbMode.IDLE
    }

    val statusText = when (orbMode) {
        OrbMode.AGENT_ACTIVE -> when (pillState) {
            is AgentPillState.AwaitingHitl -> "HITL Approval"
            is AgentPillState.Executing -> pillState.summary
            else -> "Agent Active"
        }
        OrbMode.TUNNEL_LIVE -> "${config.tunnelProvider.shortLabel} Live"
        OrbMode.LOCAL_ACTIVE -> "Local :${config.localPort}"
        OrbMode.IDLE -> "Standby"
    }

    val statusColor = when (orbMode) {
        OrbMode.AGENT_ACTIVE -> palette.signalRed
        OrbMode.TUNNEL_LIVE -> palette.emerald
        OrbMode.LOCAL_ACTIVE -> palette.emerald
        OrbMode.IDLE -> palette.slate
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 116.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Tactile Minimal Top Brand Bar
            item(key = "header", contentType = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.droidmcp_icon_1796899403946),
                            contentDescription = "DroidMCP Emblem",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "DROIDMCP",
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontFamily = DotoDisplayFamily,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 23.sp,
                                    letterSpacing = 1.4.sp
                                ),
                                color = palette.primaryText
                            )
                            Text(
                                text = "$enabledToolsCount TOOLS READY // STREAMABLE HTTP",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.5.sp,
                                    letterSpacing = 0.7.sp
                                ),
                                color = palette.mutedText
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TactileIconButton(
                            icon = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = "Toggle Light or Dark Theme",
                            onClick = onToggleTheme,
                            testTag = "toggle_theme_button"
                        )
                        TactileIconButton(
                            icon = Icons.Default.Settings,
                            contentDescription = "Open Server and Tunnel Settings",
                            onClick = { showSettingsSheet = true },
                            testTag = "open_settings_button"
                        )
                    }
                }
            }

            // Hero Hardware Control Console
            item(key = "hero_power", contentType = "hero") {
                LiquidGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    accentBorder = if (metrics.isRunning) statusColor else null
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "ENGINE CONTROL",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    letterSpacing = 1.2.sp
                                ),
                                color = palette.mutedText
                            )
                            StatusBadgePill(text = statusText, color = statusColor)
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        LiquidStatusOrb(
                            mode = orbMode,
                            size = 136.dp,
                            onClick = onToggleServer
                        )
                        Spacer(modifier = Modifier.height(16.dp))

                        val ctaBg = if (metrics.isRunning) palette.signalRed else palette.invertedSurface
                        val ctaFg = if (metrics.isRunning) Color.White else palette.invertedText

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(ctaBg)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onToggleServer()
                                }
                                .testTag("master_power_toggle"),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PowerSettingsNew,
                                    contentDescription = null,
                                    tint = ctaFg,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (metrics.isRunning) "STOP MCP SERVER" else "START MCP SERVER",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.8.sp
                                    ),
                                    color = ctaFg
                                )
                            }
                        }

                        if (!metrics.lastError.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = metrics.lastError,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.signalRed
                            )
                        }
                    }
                }
            }

            // Live 3-Column Dot-Matrix Telemetry Strip (Uptime isolated in leaf composable!)
            item(key = "telemetry", contentType = "metrics") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TactileMetricCell(
                        value = "${metrics.requestsPerMinute}",
                        label = "REQ / MIN",
                        valueColor = palette.primaryText,
                        modifier = Modifier.weight(1f)
                    )
                    TactileMetricCell(
                        value = "${metrics.activeSessions}",
                        label = "SESSIONS",
                        valueColor = if (metrics.activeSessions > 0) palette.emerald else palette.primaryText,
                        modifier = Modifier.weight(1f)
                    )
                    UptimeMetricCell(
                        isRunning = metrics.isRunning,
                        startedAtMs = metrics.startedAtMs,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Execution Tier Selector
            item(key = "tier", contentType = "tier") {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = palette.primaryText,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "EXECUTION TIER",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                letterSpacing = 1.1.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = palette.primaryText
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.codeSurface)
                            .border(1.dp, palette.hairline, RoundedCornerShape(14.dp))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ExecutionTier.entries.forEach { tier ->
                            val selected = config.executionTier == tier
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) palette.invertedSurface else Color.Transparent)
                                    .clickable { onSelectTier(tier) }
                                    .padding(vertical = 10.dp)
                                    .testTag("tier_${tier.name.lowercase()}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = tier.shortLabel.uppercase(),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        letterSpacing = 0.6.sp
                                    ),
                                    color = if (selected) palette.invertedText else palette.mutedText
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = config.executionTier.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }
            }

            // Public Tunnel Card (Ngrok / Pure-JVM SSH / Localhost Only)
            item(key = "tunnel", contentType = "tunnel") {
                val provider = config.tunnelProvider
                val tunnelColor = when (tunnelState) {
                    is TunnelState.Online -> palette.emerald
                    is TunnelState.Connecting -> palette.amber
                    is TunnelState.Error, TunnelState.BinaryMissing -> palette.signalRed
                    TunnelState.Disconnected -> palette.slate
                }
                LiquidGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    accentBorder = if (tunnelState is TunnelState.Online) palette.emerald else null
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (tunnelState is TunnelState.Online) Icons.Default.Cloud else Icons.Default.CloudOff,
                                contentDescription = null,
                                tint = tunnelColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "PUBLIC TUNNEL",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        letterSpacing = 1.1.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = palette.primaryText
                                )
                                Text(
                                    text = provider.displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.mutedText
                                )
                            }
                        }
                        val pillLabel = when (tunnelState) {
                            is TunnelState.Online -> if (tunnelState.latencyMs > 0L) "${tunnelState.latencyMs}ms" else "Online"
                            TunnelState.Connecting -> "Connecting"
                            TunnelState.BinaryMissing -> "No Binary"
                            is TunnelState.Error -> "Error"
                            TunnelState.Disconnected -> if (provider == TunnelProviderType.LOCALHOST_ONLY) "Local" else "Offline"
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (tunnelLogs.isNotEmpty()) {
                                IconButton(
                                    onClick = { showTunnelLogSheet = true },
                                    modifier = Modifier.testTag("tunnel_log_header_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Terminal,
                                        contentDescription = "View tunnel diagnostic log",
                                        tint = palette.mutedText,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            StatusBadgePill(text = pillLabel, color = tunnelColor)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    when (tunnelState) {
                        is TunnelState.Online -> {
                            EndpointCopyBox(
                                url = "${tunnelState.publicUrl}/mcp",
                                onCopy = { copyToClipboard(context, "Public MCP URL", "${tunnelState.publicUrl}/mcp") }
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onStopTunnel,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().testTag("stop_tunnel_button")
                            ) {
                                Text("Disconnect Tunnel", color = palette.primaryText)
                            }
                        }

                        TunnelState.BinaryMissing -> {
                            val missingMsg = when (provider) {
                                TunnelProviderType.CLOUDFLARE ->
                                    "libcloudflared.so is not bundled. Run scripts/fetch_cloudflared_arm64.sh or switch to SSH (Pinggy / serveo.net / localhost.run) for zero-binary tunneling."
                                else ->
                                    "libngrok.so is not bundled. Switch to SSH (Pinggy / serveo.net / localhost.run) in Settings for zero-binary tunneling."
                            }
                            Text(
                                text = missingMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = { showSettingsSheet = true },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) { Text("Switch Provider") }
                        }

                        is TunnelState.Error -> {
                            Text(
                                text = tunnelState.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.signalRed
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(
                                    onClick = onStartTunnel,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f).testTag("retry_tunnel_button")
                                ) { Text("Retry") }
                                OutlinedButton(
                                    onClick = { showSettingsSheet = true },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text("Configure", color = palette.primaryText) }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showTunnelLogSheet = true },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("view_tunnel_log_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Terminal,
                                    contentDescription = null,
                                    tint = palette.primaryText,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "View / Copy Tunnel Log (${tunnelLogs.size})",
                                    color = palette.primaryText
                                )
                            }
                        }

                        TunnelState.Connecting -> {
                            val connectingMsg = when (provider) {
                                TunnelProviderType.NGROK -> "Establishing TLS tunnel via Ngrok & polling 127.0.0.1:4040..."
                                TunnelProviderType.SSH_PINGGY -> "Opening pure-JVM SSH reverse tunnel to a.pinggy.io:443..."
                                TunnelProviderType.SSH_LOCALHOST_RUN -> "Opening pure-JVM SSH reverse tunnel to localhost.run..."
                                TunnelProviderType.SSH_SERVEO -> "Opening pure-JVM SSH reverse tunnel to serveo.net:443..."
                                TunnelProviderType.CLOUDFLARE -> if (config.cloudflareTunnelToken.isNotBlank()) {
                                    "Connecting Named Cloudflare Tunnel via libcloudflared.so (token via env)..."
                                } else {
                                    "Starting zero-account Cloudflare Quick Tunnel (*.trycloudflare.com)..."
                                }
                                TunnelProviderType.LOCALHOST_ONLY -> "Local / Tailscale Mesh mode active."
                            }
                            Text(
                                text = connectingMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onStopTunnel,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Cancel", color = palette.primaryText) }
                        }

                        TunnelState.Disconnected -> {
                            val authMissingForPublic = provider.isPublicTunnel && config.mcpBearerToken.trim().length < 16
                            val disconnectedMsg = when (provider) {
                                TunnelProviderType.LOCALHOST_ONLY ->
                                    if (!tailscaleIp.isNullOrBlank()) {
                                        "Zero public exposure. Tailscale private mesh detected ($tailscaleIp) — enable 0.0.0.0 bind or run Tailscale Funnel for HTTPS."
                                    } else {
                                        "Zero public exposure. Connect over loopback, ADB forward, LAN, or Tailscale private mesh (100.x.y.z / optional Funnel HTTPS)."
                                    }
                                TunnelProviderType.SSH_PINGGY ->
                                    "Zero-binary pure-JVM SSH over port 443 (a.pinggy.io) ready. Carrier-friendly — forwards :${config.localPort} over HTTPS."
                                TunnelProviderType.SSH_LOCALHOST_RUN ->
                                    "Zero-binary pure-JVM SSH tunnel ready with persistent app key — forwards :${config.localPort} over HTTPS."
                                TunnelProviderType.SSH_SERVEO ->
                                    "Zero-binary pure-JVM SSH tunnel via serveo.net:443 (port 22 fallback) ready — forwards :${config.localPort} over HTTPS."
                                TunnelProviderType.CLOUDFLARE -> when {
                                    !cloudflareBinaryAvailable ->
                                        "libcloudflared.so not found. Run scripts/fetch_cloudflared_arm64.sh or pick SSH Pinggy (port 443) in Settings."
                                    config.cloudflareTunnelToken.isNotBlank() ->
                                        "libcloudflared.so ready for Named Tunnel (${config.cloudflareHostname.ifBlank { "token via env" }})."
                                    else ->
                                        "libcloudflared.so detected. Ready for zero-account Quick Tunnel (*.trycloudflare.com) — no login required."
                                }
                                TunnelProviderType.NGROK -> when {
                                    !ngrokBinaryAvailable ->
                                        "libngrok.so not found. Switch to SSH Pinggy (port 443) or serveo.net in Settings for zero-binary HTTPS tunneling."
                                    config.ngrokAuthToken.isBlank() ->
                                        "libngrok.so detected. Add your Ngrok Authtoken in Settings (passed via env)."
                                    else ->
                                        "Ready to expose :${config.localPort} over an authenticated HTTPS Ngrok tunnel."
                                }
                            }
                            Text(
                                text = disconnectedMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                            if (provider == TunnelProviderType.LOCALHOST_ONLY && !tailscaleIp.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                val tsUrl = "http://$tailscaleIp:${config.localPort}/mcp"
                                EndpointCopyBox(
                                    url = tsUrl,
                                    onCopy = { copyToClipboard(context, "Tailscale Mesh MCP URL", tsUrl) }
                                )
                            }
                            if (authMissingForPublic) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Guardrail: Strong MCP Bearer Token required before starting a public tunnel.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.signalRed,
                                    modifier = Modifier.testTag("public_tunnel_auth_guardrail_warning")
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (provider != TunnelProviderType.LOCALHOST_ONLY) {
                                    Button(
                                        onClick = onStartTunnel,
                                        enabled = !authMissingForPublic,
                                        modifier = Modifier.weight(1f).testTag("start_tunnel_button"),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("Start Tunnel")
                                    }
                                }
                                OutlinedButton(
                                    onClick = { showSettingsSheet = true },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Settings", color = palette.primaryText)
                                }
                            }
                        }
                    }
                }
            }

            // Local Endpoint, Bearer Token & Multi-Client Connect + QR Card
            item(key = "endpoints", contentType = "endpoints") {
                val localUrl = if (config.bindAllInterfaces) {
                    "http://$localLanIp:${config.localPort}/mcp"
                } else {
                    "http://127.0.0.1:${config.localPort}/mcp"
                }
                val legacySseUrl = localUrl.replace("/mcp", "/sse")

                LiquidGlassCard(modifier = Modifier.fillMaxWidth()) {
                    LiquidSectionHeader(
                        title = "Endpoints & Client Connect",
                        subtitle = if (config.bindAllInterfaces) "0.0.0.0 (LAN + Loopback)" else "127.0.0.1 Loopback (ADB forward)"
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Wifi,
                            contentDescription = null,
                            tint = palette.primaryText,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("STREAMABLE HTTP", style = MaterialTheme.typography.labelMedium, color = palette.mutedText)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    EndpointCopyBox(
                        url = localUrl,
                        onCopy = { copyToClipboard(context, "Local MCP URL", localUrl) }
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Legacy SSE: $legacySseUrl",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Key,
                                contentDescription = null,
                                tint = palette.amber,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("BEARER TOKEN (AES-256)", style = MaterialTheme.typography.labelMedium, color = palette.mutedText)
                        }
                        Row {
                            IconButton(
                                onClick = { revealToken = !revealToken },
                                modifier = Modifier.testTag("reveal_token_button")
                            ) {
                                Icon(
                                    imageVector = if (revealToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Reveal or mask Bearer token",
                                    tint = palette.primaryText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    onRotateToken()
                                    Toast.makeText(context, "Bearer token rotated", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.testTag("rotate_token_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Rotate Bearer token",
                                    tint = palette.signalRed,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    val displayedToken = if (revealToken) {
                        config.mcpBearerToken.ifBlank { "Generating secure key..." }
                    } else {
                        val prefix = config.mcpBearerToken.take(6)
                        if (prefix.isNotEmpty()) "$prefix••••••••••••••••••••••••" else "Generating secure key..."
                    }
                    EndpointCopyBox(
                        url = displayedToken,
                        onCopy = {
                            if (config.mcpBearerToken.isNotBlank()) {
                                copyToClipboard(context, "MCP Bearer Token", config.mcpBearerToken)
                            } else {
                                Toast.makeText(context, "Token still initializing...", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                copyToClipboard(
                                    context,
                                    "OpenCode MCP Config",
                                    onBuildMcpConfig(McpClientPreset.OPENCODE)
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("copy_mcp_config_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy Config", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { connectSheetInitialTab = ConnectSheetTab.OPENCODE },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("preview_mcp_config_button"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Icon(
                                Icons.Default.Code,
                                contentDescription = "Client Presets",
                                tint = palette.primaryText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        OutlinedButton(
                            onClick = { connectSheetInitialTab = ConnectSheetTab.QR },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("qr_connect_button"),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp)
                        ) {
                            Icon(
                                Icons.Default.QrCode2,
                                contentDescription = "Quick-Connect QR Code",
                                tint = palette.signalRed,
                                modifier = Modifier.size(18.dp)
                            )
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

    if (showSettingsSheet) {
        ServerNgrokSettingsSheet(
            config = config,
            onToggleActionVisualFx = onToggleActionVisualFx,
            onUpdatePillPosition = onUpdatePillPosition,
            onPreviewFx = onPreviewFx,
            onPreviewPillState = onPreviewPillState,
            onDismiss = { showSettingsSheet = false },
            onSave = { port, bindAll, provider, ngrokToken, ngrokDomain, cfToken, cfHost, autoStart, timeout, rateLimitRpm ->
                onSaveSettings(port, bindAll, provider, ngrokToken, ngrokDomain, cfToken, cfHost, autoStart, timeout, rateLimitRpm)
                showSettingsSheet = false
                Toast.makeText(context, "Settings saved securely", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (showTunnelLogSheet) {
        TunnelLogBottomSheet(
            logs = tunnelLogs,
            onCopy = {
                copyToClipboard(context, "Tunnel Diagnostic Log", onExportTunnelLogs())
            },
            onClear = onClearTunnelLogs,
            onDismiss = { showTunnelLogSheet = false }
        )
    }
}

/**
 * Isolated leaf composable for the 1-second uptime clock so ticks NEVER recompose DashboardScreen.
 */
@Composable
private fun UptimeMetricCell(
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

    TactileMetricCell(
        value = formatUptime(uptimeSeconds),
        label = "UPTIME",
        valueColor = if (isRunning) palette.primaryText else palette.mutedText,
        modifier = modifier
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectClientQrSheet(
    initialTab: ConnectSheetTab = ConnectSheetTab.OPENCODE,
    onBuildPresetJson: (McpClientPreset) -> String,
    onBuildQrPayload: (Boolean) -> String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var includeBearerInQr by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = palette.primaryText,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "CONNECT MCP CLIENT",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    letterSpacing = 1.2.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = palette.primaryText
            )

            // 4-tab segmented selector: OpenCode / Claude / Cursor / QR
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.codeSurface)
                    .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ConnectSheetTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val tag = when (tab) {
                        ConnectSheetTab.OPENCODE -> "preset_tab_opencode"
                        ConnectSheetTab.CLAUDE -> "preset_tab_claude_desktop"
                        ConnectSheetTab.CURSOR -> "preset_tab_cursor"
                        ConnectSheetTab.QR -> "preset_tab_qr"
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) palette.invertedSurface else Color.Transparent)
                            .clickable { activeTab = tab }
                            .padding(vertical = 8.dp)
                            .testTag(tag),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.label.uppercase(),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) palette.invertedText else palette.mutedText,
                            maxLines = 1
                        )
                    }
                }
            }

            if (activeTab == ConnectSheetTab.QR) {
                val payload = remember(includeBearerInQr) { onBuildQrPayload(includeBearerInQr) }
                val qrMatrix = remember(payload) { QrCodeMatrixEncoder.encode(payload) }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (qrMatrix != null) {
                        QrCodeCanvas(
                            matrix = qrMatrix,
                            modifier = Modifier
                                .size(220.dp)
                                .testTag("qr_code_canvas")
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceElevated)
                            .border(
                                1.dp,
                                if (includeBearerInQr) palette.signalRed.copy(alpha = 0.65f) else palette.hairline,
                                RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "Include Bearer Token",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.primaryText
                            )
                            Text(
                                text = if (includeBearerInQr) {
                                    "Caution: Anyone scanning this QR receives full auth credentials."
                                } else {
                                    "Safe default: QR encodes only the MCP endpoint URL."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (includeBearerInQr) palette.signalRed else palette.mutedText
                            )
                        }
                        Switch(
                            checked = includeBearerInQr,
                            onCheckedChange = { includeBearerInQr = it },
                            colors = liquidSwitchColors(palette.signalRed),
                            modifier = Modifier.testTag("qr_include_token_switch")
                        )
                    }

                    Text(
                        text = payload,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = palette.mutedText,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.codeSurface)
                            .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                            .padding(10.dp)
                    )

                    Button(
                        onClick = { copyToClipboard(context, "QR Pairing Payload", payload) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (includeBearerInQr) "Copy Pairing JSON" else "Copy Endpoint URL")
                    }
                }
            } else {
                val preset = when (activeTab) {
                    ConnectSheetTab.OPENCODE -> McpClientPreset.OPENCODE
                    ConnectSheetTab.CLAUDE -> McpClientPreset.CLAUDE_DESKTOP
                    ConnectSheetTab.CURSOR -> McpClientPreset.CURSOR
                    ConnectSheetTab.QR -> McpClientPreset.OPENCODE
                }
                val snippet = remember(preset) { onBuildPresetJson(preset) }

                Text(
                    text = "Paste into ${preset.fileHint}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText
                )
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = palette.primaryText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                        .padding(14.dp)
                        .testTag("preset_config_preview")
                )
                Button(
                    onClick = {
                        copyToClipboard(context, "${preset.displayName} MCP Config", snippet)
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("copy_preset_config_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy ${preset.displayName} JSON")
                }
            }
            Spacer(modifier = Modifier.height(22.dp))
        }
    }
}

@Composable
private fun TactileIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String
) {
    val palette = LocalLiquidGlass.current
    val shape = remember { RoundedCornerShape(12.dp) }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(shape)
            .background(palette.glassTop)
            .border(1.dp, palette.hairline, shape)
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = palette.primaryText,
            modifier = Modifier.size(20.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerNgrokSettingsSheet(
    config: AgentConfig,
    onToggleActionVisualFx: (Boolean) -> Unit,
    onUpdatePillPosition: (PillAnchorPosition, Int) -> Unit,
    onPreviewFx: (String) -> Unit,
    onPreviewPillState: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: (Int, Boolean, TunnelProviderType, String, String, String, String, Boolean, Int, Int) -> Unit
) {
    val palette = LocalLiquidGlass.current
    var portText by remember(config.localPort) { mutableStateOf(config.localPort.toString()) }
    var bindAll by remember(config.bindAllInterfaces) { mutableStateOf(config.bindAllInterfaces) }
    var selectedProvider by remember(config.tunnelProvider) { mutableStateOf(config.tunnelProvider) }
    var providerMenuExpanded by remember { mutableStateOf(false) }
    var ngrokToken by remember(config.ngrokAuthToken) { mutableStateOf(config.ngrokAuthToken) }
    var ngrokDomain by remember(config.ngrokCustomDomain) { mutableStateOf(config.ngrokCustomDomain) }
    var cfToken by remember(config.cloudflareTunnelToken) { mutableStateOf(config.cloudflareTunnelToken) }
    var cfHostname by remember(config.cloudflareHostname) { mutableStateOf(config.cloudflareHostname) }
    var ngrokAuto by remember(config.ngrokAutoStart) { mutableStateOf(config.ngrokAutoStart) }
    var hitlTimeoutText by remember(config.hitlTimeoutSec) { mutableStateOf(config.hitlTimeoutSec.toString()) }
    var selectedRateLimitRpm by remember(config.rateLimitRpm) { mutableStateOf(config.rateLimitRpm) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = palette.primaryText,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "SERVER & TUNNEL CONFIG",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    letterSpacing = 1.2.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = palette.primaryText
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                    label = { Text("Local Port") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = hitlTimeoutText,
                    onValueChange = { hitlTimeoutText = it.filter(Char::isDigit).take(3) },
                    label = { Text("HITL Timeout (s)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f)
                )
            }

            // Rate Limit Selector (60 / 120 / 300 / Unlimited)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "MCP RATE LIMIT (REQ / MIN)",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.mutedText
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SecureConfigStore.ALLOWED_RATE_LIMIT_PRESETS.forEach { preset ->
                        val isSelected = selectedRateLimitRpm == preset
                        val label = if (preset == 0) "∞" else "$preset"
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (isSelected) palette.invertedSurface else Color.Transparent)
                                .clickable { selectedRateLimitRpm = preset }
                                .padding(vertical = 8.dp)
                                .testTag("rate_limit_$preset"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (isSelected) palette.invertedText else palette.mutedText,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Bind All Interfaces (0.0.0.0)", style = MaterialTheme.typography.titleSmall, color = palette.primaryText)
                    Text(
                        "Off = loopback 127.0.0.1 only (recommended with ADB / Tunnel)",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }
                Switch(
                    checked = bindAll,
                    onCheckedChange = { bindAll = it },
                    colors = liquidSwitchColors(palette.signalRed)
                )
            }

            // Tunnel Provider Dropdown
            ExposedDropdownMenuBox(
                expanded = providerMenuExpanded,
                onExpandedChange = { providerMenuExpanded = !providerMenuExpanded }
            ) {
                OutlinedTextField(
                    value = selectedProvider.displayName,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Outbound Tunnel Provider") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = providerMenuExpanded) },
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                        .testTag("tunnel_provider_dropdown")
                )
                ExposedDropdownMenu(
                    expanded = providerMenuExpanded,
                    onDismissRequest = { providerMenuExpanded = false }
                ) {
                    TunnelProviderType.entries.forEach { provider ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = provider.displayName,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                    )
                                    Text(
                                        text = provider.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.mutedText
                                    )
                                }
                            },
                            onClick = {
                                selectedProvider = provider
                                providerMenuExpanded = false
                            },
                            modifier = Modifier.testTag("tunnel_provider_${provider.name.lowercase()}")
                        )
                    }
                }
            }

            when (selectedProvider) {
                TunnelProviderType.NGROK -> {
                    OutlinedTextField(
                        value = ngrokToken,
                        onValueChange = { ngrokToken = it },
                        label = { Text("Ngrok Authtoken (Encrypted • Passed via Env)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = liquidTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = ngrokDomain,
                        onValueChange = { ngrokDomain = it },
                        label = { Text("Ngrok Static Domain (Optional)") },
                        placeholder = { Text("my-phone.ngrok-free.app") },
                        singleLine = true,
                        colors = liquidTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                TunnelProviderType.CLOUDFLARE -> {
                    OutlinedTextField(
                        value = cfToken,
                        onValueChange = { cfToken = it },
                        label = { Text("Cloudflare Tunnel Token (Optional • Env Only)") },
                        placeholder = { Text("Leave blank for zero-account Quick Tunnel") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        colors = liquidTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("cloudflare_token_input")
                    )

                    OutlinedTextField(
                        value = cfHostname,
                        onValueChange = { cfHostname = it },
                        label = { Text("Named Tunnel Public Hostname (Optional)") },
                        placeholder = { Text("mcp.yourdomain.com") },
                        singleLine = true,
                        colors = liquidTextFieldColors(),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().testTag("cloudflare_hostname_input")
                    )

                    Text(
                        text = "Blank token = free *.trycloudflare.com Quick Tunnel. Named Tunnel token is passed via TUNNEL_TOKEN env (never argv) and supports Cloudflare Access.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.codeSurface)
                            .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    )
                }

                TunnelProviderType.LOCALHOST_ONLY -> {
                    Text(
                        text = "Private Mesh & Local Mode: Zero public exposure. Enable 'Bind All Interfaces (0.0.0.0)' to reach DroidMCP over your Tailscale 100.x IP or LAN, or run 'tailscale funnel <port>' for private-managed HTTPS (*.ts.net allowed automatically).",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.codeSurface)
                            .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    )
                }

                else -> {
                    Text(
                        text = "${selectedProvider.subtitle}. Uses a persistent app-scoped Ed25519 SSH keypair and enforces Bearer auth + per-session loopback rate limiting.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.codeSurface)
                            .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    )
                }
            }

            if (selectedProvider != TunnelProviderType.LOCALHOST_ONLY) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Auto-Start Tunnel", style = MaterialTheme.typography.titleSmall, color = palette.primaryText)
                        Text(
                            "Launch ${selectedProvider.shortLabel} tunnel automatically when MCP server starts",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText
                        )
                    }
                    Switch(
                        checked = ngrokAuto,
                        onCheckedChange = { ngrokAuto = it },
                        colors = liquidSwitchColors(palette.emerald)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        "Action Visual FX",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.primaryText
                    )
                    Text(
                        "Show luminous non-touch-blocking tap ripples, swipe comets, scan edge glow, and shutter cues",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }
                Switch(
                    checked = config.actionVisualFxEnabled,
                    onCheckedChange = onToggleActionVisualFx,
                    colors = liquidSwitchColors(palette.emerald),
                    modifier = Modifier.testTag("action_visual_fx_switch")
                )
            }

            // Compact Agent Pill Position preference (Left / Center / Right + Y-offset below status bar)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.codeSurface)
                    .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "AGENT PILL POSITION",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = palette.primaryText
                    )
                    Text(
                        text = "${config.pillAnchorPosition.label.uppercase()} • +${config.pillOffsetYDp}dp",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Medium
                        ),
                        color = palette.mutedText
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        PillAnchorPosition.TOP_LEFT,
                        PillAnchorPosition.TOP_CENTER,
                        PillAnchorPosition.TOP_RIGHT
                    ).forEach { pos ->
                        val selected = config.pillAnchorPosition == pos
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) palette.invertedSurface else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (selected) Color.Transparent else palette.hairline,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { onUpdatePillPosition(pos, config.pillOffsetYDp) }
                                .padding(vertical = 8.dp)
                                .testTag("pill_anchor_${pos.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = pos.label.uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (selected) palette.invertedText else palette.mutedText
                            )
                        }
                    }
                }

                Column {
                    Text(
                        text = "Below status bar offset (+${config.pillOffsetYDp}dp)",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                    Slider(
                        value = config.pillOffsetYDp.toFloat(),
                        onValueChange = { raw ->
                            val snapped = ((raw / 4f).toInt() * 4).coerceIn(0, 48)
                            if (snapped != config.pillOffsetYDp) {
                                onUpdatePillPosition(config.pillAnchorPosition, snapped)
                            }
                        },
                        valueRange = 0f..48f,
                        steps = 11,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.invertedSurface,
                            activeTrackColor = palette.invertedSurface,
                            inactiveTrackColor = palette.hairline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pill_offset_y_slider")
                    )
                }
            }

            // Compact Preview FX & Pill local test strip
            val settingsContext = LocalContext.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.codeSurface)
                    .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column {
                    Text(
                        text = "PREVIEW FX & PILL",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        ),
                        color = palette.primaryText
                    )
                    Text(
                        text = "Test optical motion & pill choreography locally in one tap",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "tap" to "Tap",
                        "swipe" to "Swipe",
                        "scan" to "Scan",
                        "shutter" to "Shutter"
                    ).forEach { (key, label) ->
                        PreviewChipButton(
                            label = label,
                            onClick = {
                                if (!config.actionVisualFxEnabled) {
                                    Toast.makeText(
                                        settingsContext,
                                        "Enable Action Visual FX above to preview",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    onPreviewFx(key)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("preview_fx_$key")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "exec" to "Exec",
                        "done" to "Done",
                        "error" to "Error",
                        "hitl" to "HITL"
                    ).forEach { (key, label) ->
                        PreviewChipButton(
                            label = label,
                            onClick = { onPreviewPillState(key) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("preview_pill_$key")
                        )
                    }
                }
            }

            Button(
                onClick = {
                    val port = portText.toIntOrNull()?.coerceIn(1024, 65535) ?: 8765
                    val timeout = hitlTimeoutText.toIntOrNull()?.coerceIn(5, 120) ?: 15
                    onSave(
                        port,
                        bindAll,
                        selectedProvider,
                        ngrokToken,
                        ngrokDomain,
                        cfToken,
                        cfHostname,
                        ngrokAuto,
                        timeout,
                        selectedRateLimitRpm
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_settings_button"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.invertedSurface,
                    contentColor = palette.invertedText
                )
            ) {
                Text("SAVE CONFIGURATION", style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily))
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TunnelLogBottomSheet(
    logs: List<String>,
    onCopy: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalLiquidGlass.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = palette.primaryText,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "TUNNEL DIAGNOSTIC LOG",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            letterSpacing = 1.2.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = palette.primaryText
                    )
                    Text(
                        text = "Last ${logs.size} redacted lines (secrets stripped)",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.codeSurface)
                    .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp)
                    .testTag("tunnel_log_console")
            ) {
                Text(
                    text = if (logs.isEmpty()) {
                        "No tunnel log lines captured yet. Start a tunnel to stream live provider diagnostics."
                    } else {
                        logs.joinToString("\n")
                    },
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    ),
                    color = palette.primaryText
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onCopy,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("copy_tunnel_log_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy Log")
                }
                OutlinedButton(
                    onClick = onClear,
                    enabled = logs.isNotEmpty(),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("clear_tunnel_log_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Clear", color = palette.primaryText)
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun EndpointCopyBox(
    url: String,
    onCopy: () -> Unit
) {
    val palette = LocalLiquidGlass.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.codeSurface)
            .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
            .clickable(onClick = onCopy)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = url,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
            color = palette.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onCopy) {
            Icon(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = "Copy to clipboard",
                tint = palette.primaryText,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun PreviewChipButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    val shape = remember { RoundedCornerShape(10.dp) }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(palette.glassTop)
            .border(1.dp, palette.hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp
            ),
            color = palette.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}

private fun formatUptime(totalSec: Long): String {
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
