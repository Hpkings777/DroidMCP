package com.droidmcp.agent.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.data.config.SecureConfigStore
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.ui.theme.DeckGroupedList
import com.droidmcp.agent.ui.theme.DeckHairlineDivider
import com.droidmcp.agent.ui.theme.DeckSectionLabel
import com.droidmcp.agent.ui.theme.liquidSwitchColors
import com.droidmcp.agent.ui.theme.liquidTextFieldColors
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerConfigSheet(
    config: AgentConfig,
    onDismiss: () -> Unit,
    onSave: (Int, Boolean, TunnelProviderType, String, String, String, String, Boolean, Int, Int, Boolean) -> Unit
) {
    val palette = LocalLiquidGlass.current
    var portText by remember(config.localPort) { mutableStateOf(config.localPort.toString()) }
    var bindAll by remember(config.bindAllInterfaces) { mutableStateOf(config.bindAllInterfaces) }
    var selectedProvider by remember(config.tunnelProvider) { mutableStateOf(config.tunnelProvider) }
    var providerMenuExpanded by remember { mutableStateOf(false) }
    var ngrokToken by remember(config.ngrokAuthToken) { mutableStateOf(config.ngrokAuthToken) }
    var ngrokDomain by remember(config.ngrokCustomDomain) { mutableStateOf(config.ngrokCustomDomain) }
    var ngrokPooling by remember(config.ngrokPoolingEnabled) { mutableStateOf(config.ngrokPoolingEnabled) }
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
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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

            // Network & Bind Settings
            DeckSectionLabel(title = "Local MCP Server")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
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

            DeckGroupedList {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("Bind All Interfaces (0.0.0.0)", style = MaterialTheme.typography.titleSmall, color = palette.primaryText)
                        Text(
                            "Expose on local Wi-Fi / Tailscale LAN (OFF = 127.0.0.1 only)",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText
                        )
                    }
                    Switch(
                        checked = bindAll,
                        onCheckedChange = { bindAll = it },
                        colors = liquidSwitchColors(palette.emerald)
                    )
                }

                DeckHairlineDivider(insetStart = 14.dp)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "HTTP RATE LIMIT (REQ / MIN)",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp
                        ),
                        color = palette.mutedText
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SecureConfigStore.ALLOWED_RATE_LIMIT_PRESETS.forEach { preset ->
                            val selected = selectedRateLimitRpm == preset
                            val label = if (preset == 0) "Off" else "$preset"
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) palette.invertedSurface else palette.codeSurface)
                                    .border(
                                        1.dp,
                                        if (selected) Color.Transparent else palette.hairline,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable { selectedRateLimitRpm = preset }
                                    .padding(vertical = 8.dp)
                                    .testTag("rate_limit_preset_$preset"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label.uppercase(),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (selected) palette.invertedText else palette.mutedText
                                )
                            }
                        }
                    }
                }
            }

            // Tunnel Provider & Credentials
            DeckSectionLabel(title = "Public Tunnel Provider")
            Box(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.groupedSurface)
                        .border(1.dp, palette.hairline, RoundedCornerShape(14.dp))
                        .clickable { providerMenuExpanded = true }
                        .padding(14.dp)
                        .testTag("tunnel_provider_dropdown")
                ) {
                    Text(
                        text = selectedProvider.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.primaryText
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = selectedProvider.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }

                DropdownMenu(
                    expanded = providerMenuExpanded,
                    onDismissRequest = { providerMenuExpanded = false },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                ) {
                    TunnelProviderType.entries.forEach { provider ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = provider.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.primaryText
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
                            }
                        )
                    }
                }
            }

            if (selectedProvider == TunnelProviderType.NGROK) {
                OutlinedTextField(
                    value = ngrokToken,
                    onValueChange = { ngrokToken = it },
                    label = { Text("Ngrok Authtoken (Encrypted via Tink)") },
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
                DeckGroupedList {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("Endpoint Pooling", style = MaterialTheme.typography.titleSmall, color = palette.primaryText)
                            Text(
                                "Enables --pooling-enabled for zero-downtime restarts (auto-disables if unsupported by plan)",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                        }
                        Switch(
                            checked = ngrokPooling,
                            onCheckedChange = { ngrokPooling = it },
                            colors = liquidSwitchColors(palette.emerald),
                            modifier = Modifier.testTag("ngrok_pooling_switch")
                        )
                    }
                }
            }

            if (selectedProvider == TunnelProviderType.CLOUDFLARE) {
                OutlinedTextField(
                    value = cfToken,
                    onValueChange = { cfToken = it },
                    label = { Text("Cloudflare Tunnel Token (Optional for Quick Tunnel)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = cfHostname,
                    onValueChange = { cfHostname = it },
                    label = { Text("Named Tunnel Hostname (Optional)") },
                    placeholder = { Text("mcp.yourdomain.com") },
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (selectedProvider.isPublicTunnel) {
                DeckGroupedList {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("Auto-Start Tunnel", style = MaterialTheme.typography.titleSmall, color = palette.primaryText)
                            Text(
                                "Connect ${selectedProvider.shortLabel} automatically when MCP starts",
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
                        selectedRateLimitRpm,
                        ngrokPooling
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
                Text(
                    "SAVE CONFIGURATION",
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily)
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}
