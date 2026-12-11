package com.droidmcp.agent.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.mcp.McpClientPreset
import com.droidmcp.agent.mcp.QrCodeMatrixEncoder
import com.droidmcp.agent.ui.theme.DeckSegmentedControl
import com.droidmcp.agent.ui.theme.QrCodeCanvas
import com.droidmcp.agent.ui.theme.liquidSwitchColors
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

enum class ConnectSheetTab(val label: String) {
    OPENCODE("OpenCode"),
    CLAUDE("Claude"),
    CURSOR("Cursor"),
    QR("QR")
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

            DeckSegmentedControl(
                items = ConnectSheetTab.entries,
                selectedItem = activeTab,
                labelProvider = { it.label },
                onSelect = { activeTab = it },
                testTagProvider = { tab ->
                    when (tab) {
                        ConnectSheetTab.OPENCODE -> "preset_tab_opencode"
                        ConnectSheetTab.CLAUDE -> "preset_tab_claude_desktop"
                        ConnectSheetTab.CURSOR -> "preset_tab_cursor"
                        ConnectSheetTab.QR -> "preset_tab_qr"
                    }
                }
            )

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
                                .size(216.dp)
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
                        onClick = { copyTextToClipboard(context, "QR Pairing Payload", payload) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.invertedSurface,
                            contentColor = palette.invertedText
                        )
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
                        copyTextToClipboard(context, "${preset.displayName} MCP Config", snippet)
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("copy_preset_config_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.invertedSurface,
                        contentColor = palette.invertedText
                    )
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
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.invertedSurface,
                        contentColor = palette.invertedText
                    )
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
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

internal fun copyTextToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
}
