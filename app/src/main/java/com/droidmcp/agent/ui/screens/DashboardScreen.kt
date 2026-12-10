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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.ExecutionTier
import com.droidmcp.agent.domain.ServerMetrics
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.TunnelState
import com.droidmcp.agent.ui.theme.LiquidGlassCard
import com.droidmcp.agent.ui.theme.LiquidSectionHeader
import com.droidmcp.agent.ui.theme.LiquidStatusOrb
import com.droidmcp.agent.ui.theme.OrbMode
import com.droidmcp.agent.ui.theme.StatusBadgePill
import com.droidmcp.agent.ui.theme.liquidSwitchColors
import com.droidmcp.agent.ui.theme.liquidTextFieldColors
import com.example.R
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LiquidBlue
import com.example.ui.theme.LiquidCoral
import com.example.ui.theme.LiquidCyan
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    config: AgentConfig,
    metrics: ServerMetrics,
    tunnelState: TunnelState,
    pillState: AgentPillState,
    localLanIp: String,
    ngrokBinaryAvailable: Boolean,
    enabledToolsCount: Int,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onToggleServer: () -> Unit,
    onStartTunnel: () -> Unit,
    onStopTunnel: () -> Unit,
    onRotateToken: () -> Unit,
    onSelectTier: (ExecutionTier) -> Unit,
    onBuildMcpConfig: () -> String,
    onSaveSettings: (Int, Boolean, TunnelProviderType, String, String, Boolean, Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current

    var showSettingsSheet by remember { mutableStateOf(false) }
    var showConfigSnippetSheet by remember { mutableStateOf(false) }
    var revealToken by remember { mutableStateOf(false) }
    var uptimeSeconds by remember { mutableLongStateOf(0L) }

    LaunchedEffect(metrics.isRunning, metrics.startedAtMs) {
        while (metrics.isRunning && metrics.startedAtMs > 0L) {
            uptimeSeconds = ((System.currentTimeMillis() - metrics.startedAtMs) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
        if (!metrics.isRunning) uptimeSeconds = 0L
    }

    val orbMode = when {
        pillState is AgentPillState.Executing || pillState is AgentPillState.AwaitingHitl -> OrbMode.AGENT_ACTIVE
        tunnelState is TunnelState.Online && metrics.isRunning -> OrbMode.TUNNEL_LIVE
        metrics.isRunning -> OrbMode.LOCAL_ACTIVE
        else -> OrbMode.IDLE
    }

    val statusText = when (orbMode) {
        OrbMode.AGENT_ACTIVE -> when (pillState) {
            is AgentPillState.AwaitingHitl -> "Awaiting HITL Approval"
            is AgentPillState.Executing -> pillState.summary
            else -> "Agent Executing"
        }
        OrbMode.TUNNEL_LIVE -> "Public ${config.tunnelProvider.shortLabel} Tunnel Live"
        OrbMode.LOCAL_ACTIVE -> "Local MCP Server Active"
        OrbMode.IDLE -> "MCP Engine Standby"
    }

    val statusColor = when (orbMode) {
        OrbMode.AGENT_ACTIVE -> palette.amber
        OrbMode.TUNNEL_LIVE -> palette.emerald
        OrbMode.LOCAL_ACTIVE -> palette.cyan
        OrbMode.IDLE -> palette.indigo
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Brand Bar with App Emblem + Frosted Action Buttons
            item {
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
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, palette.rimHighlight, RoundedCornerShape(14.dp))
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "DroidMCP",
                                style = MaterialTheme.typography.headlineMedium,
                                color = palette.primaryText
                            )
                            Text(
                                text = "Android MCP Server • $enabledToolsCount Tools Ready",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FrostedCircleIconButton(
                            icon = if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = "Toggle Light or Dark Theme",
                            onClick = onToggleTheme,
                            testTag = "toggle_theme_button"
                        )
                        FrostedCircleIconButton(
                            icon = Icons.Default.Settings,
                            contentDescription = "Open Server and Ngrok Settings",
                            onClick = { showSettingsSheet = true },
                            testTag = "open_settings_button"
                        )
                    }
                }
            }

            // Hero Orb & Master Power Control Card
            item {
                LiquidGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    accentBorder = statusColor
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        StatusBadgePill(text = statusText, color = statusColor)
                        Spacer(modifier = Modifier.height(14.dp))
                        LiquidStatusOrb(
                            mode = orbMode,
                            size = 156.dp,
                            onClick = onToggleServer
                        )
                        Spacer(modifier = Modifier.height(16.dp))

                        val ctaBrush = if (metrics.isRunning) {
                            Brush.horizontalGradient(listOf(LiquidCoral, Color(0xFFE11D48)))
                        } else {
                            Brush.horizontalGradient(listOf(LiquidCyan, LiquidBlue))
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(ctaBrush)
                                .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                                .clickable(onClick = onToggleServer)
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
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (metrics.isRunning) "Stop MCP Server" else "Start MCP Server",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                            }
                        }

                        if (!metrics.lastError.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = metrics.lastError,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.coral
                            )
                        }
                    }
                }
            }

            // Live 3-Column Metrics Strip
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricMiniCard(
                        label = "Req / Min",
                        value = "${metrics.requestsPerMinute}",
                        icon = Icons.Default.Speed,
                        accent = palette.cyan,
                        modifier = Modifier.weight(1f)
                    )
                    MetricMiniCard(
                        label = "Sessions",
                        value = "${metrics.activeSessions}",
                        icon = Icons.Default.Hub,
                        accent = palette.emerald,
                        modifier = Modifier.weight(1f)
                    )
                    MetricMiniCard(
                        label = "Uptime",
                        value = formatUptime(uptimeSeconds),
                        icon = Icons.Default.Schedule,
                        accent = palette.amber,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Execution Tier Selector
            item {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = palette.cyan,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Execution Tier",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.primaryText
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.codeSurface)
                            .border(1.dp, palette.divider, RoundedCornerShape(16.dp))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ExecutionTier.entries.forEach { tier ->
                            val selected = config.executionTier == tier
                            val tierColor = when (tier) {
                                ExecutionTier.OBSERVE_ONLY -> palette.cyan
                                ExecutionTier.GUARDED_CONTROL -> palette.amber
                                ExecutionTier.FULL_AUTONOMOUS -> palette.emerald
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (selected) tierColor.copy(alpha = if (palette.isDark) 0.28f else 0.18f)
                                        else Color.Transparent
                                    )
                                    .border(
                                        width = if (selected) 1.dp else 0.dp,
                                        color = if (selected) tierColor.copy(alpha = 0.80f) else Color.Transparent,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onSelectTier(tier) }
                                    .padding(vertical = 10.dp)
                                    .testTag("tier_${tier.name.lowercase()}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = tier.shortLabel,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (selected) tierColor else palette.mutedText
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
            item {
                val provider = config.tunnelProvider
                val tunnelColor = when (tunnelState) {
                    is TunnelState.Online -> palette.emerald
                    is TunnelState.Connecting -> palette.amber
                    is TunnelState.Error, TunnelState.BinaryMissing -> palette.coral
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
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Public Tunnel",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.primaryText
                                )
                                Text(
                                    text = provider.displayName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.mutedText
                                )
                            }
                        }
                        val pillLabel = when (tunnelState) {
                            is TunnelState.Online -> if (tunnelState.latencyMs > 0L) "${tunnelState.latencyMs}ms" else "Online"
                            TunnelState.Connecting -> "Connecting"
                            TunnelState.BinaryMissing -> "Binary Needed"
                            is TunnelState.Error -> "Error"
                            TunnelState.Disconnected -> if (provider == TunnelProviderType.LOCALHOST_ONLY) "Local Only" else "Offline"
                        }
                        StatusBadgePill(text = pillLabel, color = tunnelColor)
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
                                modifier = Modifier.fillMaxWidth().testTag("stop_tunnel_button")
                            ) {
                                Text("Disconnect Tunnel", color = palette.primaryText)
                            }
                        }

                        TunnelState.BinaryMissing -> {
                            Text(
                                text = "libngrok.so is not bundled. Switch to SSH (localhost.run / serveo.net) in Settings for zero-binary tunneling, or run scripts/fetch_ngrok_arm64.sh.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { showSettingsSheet = true },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp)
                                ) { Text("Switch Provider") }
                            }
                        }

                        is TunnelState.Error -> {
                            Text(
                                text = tunnelState.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.coral
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(
                                    onClick = onStartTunnel,
                                    modifier = Modifier.weight(1f).testTag("retry_tunnel_button")
                                ) { Text("Retry Tunnel") }
                                OutlinedButton(
                                    onClick = { showSettingsSheet = true },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Configure", color = palette.primaryText) }
                            }
                        }

                        TunnelState.Connecting -> {
                            val connectingMsg = when (provider) {
                                TunnelProviderType.NGROK -> "Establishing TLS tunnel via Ngrok & polling 127.0.0.1:4040..."
                                TunnelProviderType.SSH_LOCALHOST_RUN -> "Opening pure-JVM SSH reverse tunnel to localhost.run..."
                                TunnelProviderType.SSH_SERVEO -> "Opening pure-JVM SSH reverse tunnel to serveo.net..."
                                TunnelProviderType.LOCALHOST_ONLY -> "Localhost Only mode active."
                            }
                            Text(
                                text = connectingMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onStopTunnel,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Cancel", color = palette.primaryText) }
                        }

                        TunnelState.Disconnected -> {
                            val disconnectedMsg = when (provider) {
                                TunnelProviderType.LOCALHOST_ONLY ->
                                    "Outbound tunneling is disabled. Connect over loopback, ADB forward, or LAN."
                                TunnelProviderType.SSH_LOCALHOST_RUN ->
                                    "Zero-binary pure-JVM SSH tunnel ready. No signup or native binary required — forwards port :${config.localPort} over HTTPS."
                                TunnelProviderType.SSH_SERVEO ->
                                    "Zero-binary pure-JVM SSH tunnel via serveo.net ready — forwards port :${config.localPort} over HTTPS."
                                TunnelProviderType.NGROK -> when {
                                    !ngrokBinaryAvailable ->
                                        "libngrok.so not found. Switch to SSH (localhost.run) in Settings for zero-binary HTTPS tunneling, or bundle libngrok.so."
                                    config.ngrokAuthToken.isBlank() ->
                                        "libngrok.so detected! Add your Ngrok Authtoken in Settings (passed safely via env) to publish an HTTPS endpoint."
                                    else ->
                                        "Ready to expose port :${config.localPort} over an authenticated HTTPS Ngrok tunnel."
                                }
                            }
                            Text(
                                text = disconnectedMsg,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (provider != TunnelProviderType.LOCALHOST_ONLY) {
                                    Button(
                                        onClick = onStartTunnel,
                                        modifier = Modifier.weight(1f).testTag("start_tunnel_button"),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Text("Start Tunnel")
                                    }
                                }
                                OutlinedButton(
                                    onClick = { showSettingsSheet = true },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text("Provider & Settings", color = palette.primaryText)
                                }
                            }
                        }
                    }
                }
            }

            // Local Endpoint, Bearer Token & MCP Config Snippet Card
            item {
                val localUrl = if (config.bindAllInterfaces) {
                    "http://$localLanIp:${config.localPort}/mcp"
                } else {
                    "http://127.0.0.1:${config.localPort}/mcp"
                }
                val legacySseUrl = localUrl.replace("/mcp", "/sse")

                LiquidGlassCard(modifier = Modifier.fillMaxWidth()) {
                    LiquidSectionHeader(
                        title = "Local MCP Endpoints & Auth",
                        subtitle = if (config.bindAllInterfaces) "Bound to 0.0.0.0 (LAN + Loopback)" else "Loopback 127.0.0.1 only (ADB forward)"
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Wifi,
                            contentDescription = null,
                            tint = palette.cyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Streamable HTTP", style = MaterialTheme.typography.labelMedium, color = palette.mutedText)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    EndpointCopyBox(
                        url = localUrl,
                        onCopy = { copyToClipboard(context, "Local MCP URL", localUrl) }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Legacy SSE (2024-11-05): $legacySseUrl",
                        style = MaterialTheme.typography.bodySmall,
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
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Bearer Token (Tink AES-256)", style = MaterialTheme.typography.labelMedium, color = palette.mutedText)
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
                                    tint = palette.cyan,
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
                                copyToClipboard(context, "MCP Client JSON Config", onBuildMcpConfig())
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("copy_mcp_config_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy MCP Config", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { showConfigSnippetSheet = true },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("preview_mcp_config_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                Icons.Default.Code,
                                contentDescription = "Preview JSON",
                                tint = palette.primaryText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showConfigSnippetSheet) {
        val snippet = remember(config, tunnelState, localLanIp) { onBuildMcpConfig() }
        ModalBottomSheet(
            onDismissRequest = { showConfigSnippetSheet = false },
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = palette.primaryText,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text("Claude Desktop / Cursor MCP Config", style = MaterialTheme.typography.titleLarge, color = palette.primaryText)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Paste into claude_desktop_config.json or .cursor/mcp.json",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = palette.primaryText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.divider, RoundedCornerShape(14.dp))
                        .padding(14.dp)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = {
                        copyToClipboard(context, "MCP Config JSON", snippet)
                        showConfigSnippetSheet = false
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Copy to Clipboard")
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showSettingsSheet) {
        ServerNgrokSettingsSheet(
            config = config,
            onDismiss = { showSettingsSheet = false },
            onSave = { port, bindAll, provider, token, domain, autoStart, timeout, rateLimitRpm ->
                onSaveSettings(port, bindAll, provider, token, domain, autoStart, timeout, rateLimitRpm)
                showSettingsSheet = false
                Toast.makeText(context, "Settings saved securely", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@Composable
private fun FrostedCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String
) {
    val palette = LocalLiquidGlass.current
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(palette.glassTop)
            .border(1.dp, palette.rimHighlight, CircleShape)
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
    onDismiss: () -> Unit,
    onSave: (Int, Boolean, TunnelProviderType, String, String, Boolean, Int, Int) -> Unit
) {
    val palette = LocalLiquidGlass.current
    var portText by remember(config.localPort) { mutableStateOf(config.localPort.toString()) }
    var bindAll by remember(config.bindAllInterfaces) { mutableStateOf(config.bindAllInterfaces) }
    var selectedProvider by remember(config.tunnelProvider) { mutableStateOf(config.tunnelProvider) }
    var providerMenuExpanded by remember { mutableStateOf(false) }
    var ngrokToken by remember(config.ngrokAuthToken) { mutableStateOf(config.ngrokAuthToken) }
    var ngrokDomain by remember(config.ngrokCustomDomain) { mutableStateOf(config.ngrokCustomDomain) }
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
            Text("Server & Tunnel Configuration", style = MaterialTheme.typography.titleLarge, color = palette.primaryText)

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                    label = { Text("Local Port") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = hitlTimeoutText,
                    onValueChange = { hitlTimeoutText = it.filter(Char::isDigit).take(3) },
                    label = { Text("HITL Timeout (s)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                )
            }

            // Rate Limit Selector (60 / 120 / 300 / Unlimited)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "MCP Rate Limit (req / min)",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.primaryText
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.divider, RoundedCornerShape(14.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SecureConfigStore.ALLOWED_RATE_LIMIT_PRESETS.forEach { preset ->
                        val isSelected = selectedRateLimitRpm == preset
                        val label = if (preset == 0) "Unlimited" else "$preset"
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isSelected) palette.cyan.copy(alpha = if (palette.isDark) 0.28f else 0.18f)
                                    else Color.Transparent
                                )
                                .border(
                                    width = if (isSelected) 1.dp else 0.dp,
                                    color = if (isSelected) palette.cyan.copy(alpha = 0.85f) else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { selectedRateLimitRpm = preset }
                                .padding(vertical = 8.dp)
                                .testTag("rate_limit_$preset"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (isSelected) palette.cyan else palette.mutedText,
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
                    colors = liquidSwitchColors(palette.cyan)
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
                    shape = RoundedCornerShape(14.dp),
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

            if (selectedProvider == TunnelProviderType.NGROK) {
                OutlinedTextField(
                    value = ngrokToken,
                    onValueChange = { ngrokToken = it },
                    label = { Text("Ngrok Authtoken (Encrypted • Passed via Env)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = ngrokDomain,
                    onValueChange = { ngrokDomain = it },
                    label = { Text("Ngrok Static Domain (Optional)") },
                    placeholder = { Text("my-phone.ngrok-free.app") },
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Text(
                    text = selectedProvider.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.divider, RoundedCornerShape(12.dp))
                        .padding(12.dp)
                )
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
                        ngrokAuto,
                        timeout,
                        selectedRateLimitRpm
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_settings_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Save Configuration", style = MaterialTheme.typography.titleSmall)
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun MetricMiniCard(
    label: String,
    value: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    LiquidGlassCard(
        modifier = modifier,
        cornerRadius = 20.dp,
        contentPadding = 14.dp,
        accentBorder = accent.copy(alpha = 0.35f)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = palette.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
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
            .clip(RoundedCornerShape(12.dp))
            .background(palette.codeSurface)
            .border(1.dp, palette.divider, RoundedCornerShape(12.dp))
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
                tint = palette.cyan,
                modifier = Modifier.size(17.dp)
            )
        }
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
