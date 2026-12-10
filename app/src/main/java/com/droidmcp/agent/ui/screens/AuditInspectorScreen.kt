package com.droidmcp.agent.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.droidmcp.agent.data.db.AuditLogEntity
import com.droidmcp.agent.mcp.McpTrafficEvent
import com.droidmcp.agent.mcp.TrafficStatus
import com.droidmcp.agent.ui.theme.LiquidGlassCard
import com.droidmcp.agent.ui.theme.StatusBadgePill
import com.example.ui.theme.DotoDisplayFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AuditViewMode {
    LIVE,
    HISTORY
}

@Composable
fun AuditInspectorScreen(
    logs: List<AuditLogEntity>,
    liveTraffic: List<McpTrafficEvent> = emptyList(),
    onClearLogs: () -> Unit,
    onClearLiveTraffic: () -> Unit = {},
    onExportFile: suspend (String) -> Pair<File, String>,
    initialMode: AuditViewMode = AuditViewMode.LIVE,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current
    val scope = rememberCoroutineScope()
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    var viewMode by rememberSaveable { mutableStateOf(initialMode) }
    val inFlightCount = remember(liveTraffic) {
        liveTraffic.count { it.status == TrafficStatus.IN_FLIGHT }
    }

    fun shareAuditExport(extension: String, mimeType: String, title: String) {
        scope.launch {
            runCatching {
                val (file, rawContent) = onExportFile(extension)
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("DroidMCP Audit ($extension)", rawContent))

                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_SUBJECT, "DroidMCP Audit Export (${extension.uppercase()})")
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, title))
            }.onFailure {
                Toast.makeText(context, "Audit $extension copied to clipboard", Toast.LENGTH_SHORT).show()
            }
        }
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "audit_header", contentType = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AUDIT & TRAFFIC",
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = DotoDisplayFamily,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.2.sp
                            ),
                            color = palette.primaryText
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${liveTraffic.size} LIVE // ${logs.size} RECORDED",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 9.5.sp,
                                letterSpacing = 0.7.sp
                            ),
                            color = palette.mutedText
                        )
                    }
                    if (inFlightCount > 0) {
                        StatusBadgePill(text = "$inFlightCount IN FLIGHT", color = palette.signalRed)
                    }
                }
            }

            // Dual-Mode Switch: Live Traffic Stream vs Persistent Room Audit History
            item(key = "audit_mode_toggle", contentType = "toggle") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val liveSelected = viewMode == AuditViewMode.LIVE
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (liveSelected) palette.invertedSurface else Color.Transparent)
                            .clickable { viewMode = AuditViewMode.LIVE }
                            .padding(vertical = 10.dp)
                            .testTag("audit_mode_live"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (inFlightCount > 0) palette.signalRed else palette.emerald)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "LIVE STREAM (${liveTraffic.size})",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = if (liveSelected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (liveSelected) palette.invertedText else palette.mutedText
                            )
                        }
                    }

                    val historySelected = viewMode == AuditViewMode.HISTORY
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (historySelected) palette.invertedSurface else Color.Transparent)
                            .clickable { viewMode = AuditViewMode.HISTORY }
                            .padding(vertical = 10.dp)
                            .testTag("audit_mode_history"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "HISTORY (${logs.size})",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = if (historySelected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (historySelected) palette.invertedText else palette.mutedText
                        )
                    }
                }
            }

            if (viewMode == AuditViewMode.LIVE) {
                item(key = "live_toolbar", contentType = "toolbar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "IN-MEMORY JSON-RPC STREAM (LAST 60)",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.sp),
                            color = palette.mutedText
                        )
                        OutlinedButton(
                            onClick = onClearLiveTraffic,
                            enabled = liveTraffic.isNotEmpty(),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("clear_live_stream_button")
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Clear", maxLines = 1)
                        }
                    }
                }

                if (liveTraffic.isEmpty()) {
                    item(key = "live_empty", contentType = "empty") {
                        LiquidGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp, horizontal = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(palette.surfaceElevated)
                                        .border(1.dp, palette.hairline, RoundedCornerShape(16.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Stream,
                                        contentDescription = null,
                                        tint = palette.signalRed,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = "Listening for MCP Traffic",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.primaryText
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Incoming tool calls from OpenCode, Claude, Cursor, or the Tools Playground stream here in real time.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.mutedText,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                } else {
                    items(
                        items = liveTraffic,
                        key = { it.id },
                        contentType = { "live_event" }
                    ) { event ->
                        LiveTrafficEventCard(
                            event = event,
                            formattedTime = timeFormat.format(Date(event.startedAtMs))
                        )
                    }
                }
            } else {
                item(key = "history_toolbar", contentType = "toolbar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { shareAuditExport("json", "application/json", "Share Audit JSON") },
                            enabled = logs.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("export_logs_button")
                        ) {
                            Icon(Icons.Default.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("JSON", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = { shareAuditExport("csv", "text/csv", "Share Audit CSV") },
                            enabled = logs.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("export_csv_button")
                        ) {
                            Icon(Icons.Default.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("CSV", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                onClearLogs()
                                Toast.makeText(context, "Audit logs cleared", Toast.LENGTH_SHORT).show()
                            },
                            enabled = logs.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("clear_logs_button")
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Clear", maxLines = 1)
                        }
                    }
                }

                if (logs.isEmpty()) {
                    item(key = "history_empty", contentType = "empty") {
                        LiquidGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp, horizontal = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(palette.surfaceElevated)
                                        .border(1.dp, palette.hairline, RoundedCornerShape(16.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                                        contentDescription = null,
                                        tint = palette.primaryText,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = "No Audit History Yet",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.primaryText
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Start the server on Dashboard or invoke any tool from the Tools Playground to inspect persisted JSON-RPC traces.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.mutedText,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                } else {
                    items(
                        items = logs,
                        key = { it.id },
                        contentType = { "audit_log" }
                    ) { log ->
                        AuditLogItemCard(
                            log = log,
                            formattedTime = timeFormat.format(Date(log.timestampMs))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveTrafficEventCard(
    event: McpTrafficEvent,
    formattedTime: String
) {
    val palette = LocalLiquidGlass.current
    var expanded by remember { mutableStateOf(false) }

    val statusColor = when (event.status) {
        TrafficStatus.IN_FLIGHT -> palette.signalRed
        TrafficStatus.OK -> palette.emerald
        TrafficStatus.BLOCKED -> palette.amber
        TrafficStatus.ERROR -> palette.signalRed
    }
    val statusLabel = when (event.status) {
        TrafficStatus.IN_FLIGHT -> "LIVE"
        TrafficStatus.OK -> "OK"
        TrafficStatus.BLOCKED -> "BLOCKED"
        TrafficStatus.ERROR -> "ERROR"
    }

    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth().testTag("live_traffic_${event.id}"),
        cornerRadius = 16.dp,
        contentPadding = 14.dp,
        accentBorder = if (event.status == TrafficStatus.IN_FLIGHT) palette.signalRed else null,
        onClick = { expanded = !expanded }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = event.toolName,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = palette.primaryText
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "$formattedTime • ${event.clientIp}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.mutedText
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (event.status != TrafficStatus.IN_FLIGHT) {
                    StatusBadgePill(text = "${event.durationMs}ms", color = palette.primaryText)
                }
                StatusBadgePill(text = statusLabel, color = statusColor)
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = "Toggle payload details",
                    tint = palette.mutedText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        if (event.summary.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = event.summary,
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("ARGUMENTS (SANITIZED)", style = MaterialTheme.typography.labelMedium, color = palette.mutedText)
                Text(
                    text = event.sanitizedArgs,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = palette.primaryText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                )
            }
        }
    }
}

@Composable
private fun AuditLogItemCard(
    log: AuditLogEntity,
    formattedTime: String
) {
    val palette = LocalLiquidGlass.current
    var expanded by remember { mutableStateOf(false) }

    val statusColor = when (log.status) {
        "OK" -> palette.emerald
        "PRIVACY_SHIELD", "TIER_BLOCKED", "ACL_DISABLED" -> palette.amber
        else -> palette.signalRed
    }

    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth().testTag("audit_log_${log.id}"),
        cornerRadius = 16.dp,
        contentPadding = 14.dp,
        onClick = { expanded = !expanded }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = log.toolName,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = palette.primaryText
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "$formattedTime • ${log.clientIp}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.mutedText
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusBadgePill(text = "${log.durationMs}ms", color = palette.primaryText)
                StatusBadgePill(text = log.status, color = statusColor)
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = "Toggle payload details",
                    tint = palette.mutedText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("ARGUMENTS (SANITIZED)", style = MaterialTheme.typography.labelMedium, color = palette.mutedText)
                Text(
                    text = log.sanitizedArgs,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = palette.primaryText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                )
                Text("OUTCOME", style = MaterialTheme.typography.labelMedium, color = statusColor)
                Text(
                    text = log.responsePreview,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = palette.primaryText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                )
            }
        }
    }
}
