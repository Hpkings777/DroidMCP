package com.droidmcp.agent.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.droidmcp.agent.data.db.AuditLogEntity
import com.droidmcp.agent.mcp.McpTrafficEvent
import com.droidmcp.agent.mcp.TrafficStatus
import com.droidmcp.agent.ui.theme.DeckFilterChip
import com.droidmcp.agent.ui.theme.DeckGroupedList
import com.droidmcp.agent.ui.theme.DeckHairlineDivider
import com.droidmcp.agent.ui.theme.DeckSegmentedControl
import com.droidmcp.agent.ui.theme.StatusBadgePill
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AuditViewMode(val label: String) {
    LIVE("Live"),
    HISTORY("History")
}

private enum class ActivityStatusFilter(val label: String) {
    ALL("All"),
    ERRORS("Errors"),
    DENIED("Denied")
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
    var statusFilter by rememberSaveable { mutableStateOf(ActivityStatusFilter.ALL) }

    val inFlightCount = remember(liveTraffic) {
        liveTraffic.count { it.status == TrafficStatus.IN_FLIGHT }
    }

    val filteredLive = remember(liveTraffic, statusFilter) {
        when (statusFilter) {
            ActivityStatusFilter.ALL -> liveTraffic
            ActivityStatusFilter.ERRORS -> liveTraffic.filter { it.status == TrafficStatus.ERROR }
            ActivityStatusFilter.DENIED -> liveTraffic.filter { it.status == TrafficStatus.BLOCKED }
        }
    }

    val filteredLogs = remember(logs, statusFilter) {
        when (statusFilter) {
            ActivityStatusFilter.ALL -> logs
            ActivityStatusFilter.ERRORS -> logs.filter {
                it.status != "OK" && it.status !in DENIED_STATUSES
            }
            ActivityStatusFilter.DENIED -> logs.filter { it.status in DENIED_STATUSES }
        }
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Clean DevTools Header
            item(key = "activity_header", contentType = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Activity",
                            style = MaterialTheme.typography.headlineSmall,
                            color = palette.primaryText
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${liveTraffic.size} LIVE • ${logs.size} RECORDED",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                letterSpacing = 0.7.sp
                            ),
                            color = palette.mutedText
                        )
                    }
                    if (inFlightCount > 0) {
                        StatusBadgePill(text = "$inFlightCount LIVE", color = palette.activeCyan)
                    }
                }
            }

            // 2. Spring-Animated Segmented Switch (Live / History)
            item(key = "audit_mode_toggle", contentType = "toggle") {
                DeckSegmentedControl(
                    items = AuditViewMode.entries,
                    selectedItem = viewMode,
                    labelProvider = { mode ->
                        when (mode) {
                            AuditViewMode.LIVE -> "Live (${liveTraffic.size})"
                            AuditViewMode.HISTORY -> "History (${logs.size})"
                        }
                    },
                    onSelect = { viewMode = it },
                    testTagProvider = { mode ->
                        if (mode == AuditViewMode.LIVE) "audit_mode_live" else "audit_mode_history"
                    },
                    dotColorProvider = { mode ->
                        if (mode == AuditViewMode.LIVE) {
                            if (inFlightCount > 0) palette.activeCyan else palette.emerald
                        } else {
                            null
                        }
                    }
                )
            }

            // 3. Compact Filter Chips (All / Errors / Denied) + Quick Actions
            item(key = "activity_filter_toolbar", contentType = "toolbar") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ActivityStatusFilter.entries.forEach { filter ->
                            val activeBg = when (filter) {
                                ActivityStatusFilter.ERRORS -> palette.signalRed
                                ActivityStatusFilter.DENIED -> palette.amber
                                ActivityStatusFilter.ALL -> palette.invertedSurface
                            }
                            val activeFg = when (filter) {
                                ActivityStatusFilter.ERRORS -> if (palette.signalRed.luminance() > 0.5f) Color(0xFF09090B) else Color(0xFFFFFFFF)
                                ActivityStatusFilter.DENIED -> if (palette.amber.luminance() > 0.5f) Color(0xFF09090B) else Color(0xFFFFFFFF)
                                ActivityStatusFilter.ALL -> palette.invertedText
                            }
                            DeckFilterChip(
                                label = filter.label,
                                selected = statusFilter == filter,
                                onClick = { statusFilter = filter },
                                activeContainer = activeBg,
                                activeContent = activeFg,
                                modifier = Modifier.testTag("activity_filter_${filter.name.lowercase()}")
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (viewMode == AuditViewMode.HISTORY) {
                            CompactToolbarAction(
                                label = "JSON",
                                icon = Icons.Default.IosShare,
                                enabled = logs.isNotEmpty(),
                                onClick = { shareAuditExport("json", "application/json", "Share Audit JSON") },
                                testTag = "export_logs_button"
                            )
                            CompactToolbarAction(
                                label = "CSV",
                                icon = null,
                                enabled = logs.isNotEmpty(),
                                onClick = { shareAuditExport("csv", "text/csv", "Share Audit CSV") },
                                testTag = "export_csv_button"
                            )
                            CompactToolbarAction(
                                label = null,
                                icon = Icons.Default.DeleteSweep,
                                enabled = logs.isNotEmpty(),
                                onClick = {
                                    onClearLogs()
                                    Toast.makeText(context, "Audit logs cleared", Toast.LENGTH_SHORT).show()
                                },
                                testTag = "clear_logs_button",
                                contentDescription = "Clear audit logs"
                            )
                        } else {
                            CompactToolbarAction(
                                label = "Clear",
                                icon = Icons.Default.DeleteSweep,
                                enabled = liveTraffic.isNotEmpty(),
                                onClick = onClearLiveTraffic,
                                testTag = "clear_live_stream_button"
                            )
                        }
                    }
                }
            }

            // 4. Scannable Timeline Container
            if (viewMode == AuditViewMode.LIVE) {
                if (filteredLive.isEmpty()) {
                    item(key = "live_empty", contentType = "empty") {
                        EmptyActivityState(
                            icon = Icons.Default.Stream,
                            iconTint = palette.activeCyan,
                            title = if (liveTraffic.isEmpty()) "Listening for MCP Traffic" else "No Matching Live Events",
                            subtitle = if (liveTraffic.isEmpty()) {
                                "Incoming JSON-RPC tool calls from OpenCode, Claude, Cursor, or the Playground appear here in real time."
                            } else {
                                "Switch filter back to All to inspect every live event."
                            }
                        )
                    }
                } else {
                    item(key = "live_timeline_list", contentType = "live_group") {
                        DeckGroupedList {
                            filteredLive.forEachIndexed { idx, event ->
                                if (idx > 0) DeckHairlineDivider(insetStart = 12.dp)
                                LiveTrafficTimelineRow(
                                    event = event,
                                    relativeTime = formatRelativeTimestamp(event.startedAtMs, timeFormat)
                                )
                            }
                        }
                    }
                }
            } else {
                if (filteredLogs.isEmpty()) {
                    item(key = "history_empty", contentType = "empty") {
                        EmptyActivityState(
                            icon = Icons.AutoMirrored.Filled.ReceiptLong,
                            iconTint = palette.primaryText,
                            title = if (logs.isEmpty()) "No Recorded History Yet" else "No Matching Audit Entries",
                            subtitle = if (logs.isEmpty()) {
                                "Start the server on Control or invoke any tool from the Tools Playground to inspect persisted traces."
                            } else {
                                "Switch filter back to All to inspect every recorded call."
                            }
                        )
                    }
                } else {
                    item(key = "history_timeline_list", contentType = "history_group") {
                        DeckGroupedList {
                            filteredLogs.forEachIndexed { idx, log ->
                                if (idx > 0) DeckHairlineDivider(insetStart = 12.dp)
                                AuditTimelineRow(
                                    log = log,
                                    relativeTime = formatRelativeTimestamp(log.timestampMs, timeFormat)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveTrafficTimelineRow(
    event: McpTrafficEvent,
    relativeTime: String
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current
    var expanded by remember { mutableStateOf(false) }

    val railColor = when (event.status) {
        TrafficStatus.IN_FLIGHT -> palette.activeCyan
        TrafficStatus.OK -> palette.emerald
        TrafficStatus.BLOCKED -> palette.amber
        TrafficStatus.ERROR -> palette.signalRed
    }
    val latencyLabel = if (event.status == TrafficStatus.IN_FLIGHT) "LIVE" else "${event.durationMs}ms"
    val formattedArgs = remember(event.sanitizedArgs) { formatJsonPayload(event.sanitizedArgs) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable { expanded = !expanded }
            .testTag("live_traffic_${event.id}")
    ) {
        // Thin 3dp Left Status Rail
        Box(
            modifier = Modifier
                .width(3.5.dp)
                .fillMaxHeight()
                .background(railColor)
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp, vertical = 11.dp)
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
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        ),
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "$relativeTime • ${event.clientIp}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp
                        ),
                        color = palette.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (event.tapX != null && event.tapY != null) {
                        LatencyMonoBadge(
                            text = "(${event.tapX},${event.tapY})",
                            accent = palette.activeCyan
                        )
                    }
                    LatencyMonoBadge(
                        text = latencyLabel,
                        accent = if (event.status == TrafficStatus.IN_FLIGHT) palette.activeCyan else palette.primaryText
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = "Toggle details",
                        tint = palette.mutedText,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (event.summary.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = event.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                    maxLines = if (expanded) 6 else 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (event.tapX != null && event.tapY != null) {
                        TapCoordinatePreviewCard(
                            tapX = event.tapX,
                            tapY = event.tapY,
                            accent = railColor
                        )
                    }
                    CopyableCodeBlock(
                        title = "ARGUMENTS (SANITIZED)",
                        content = formattedArgs,
                        accentColor = palette.mutedText,
                        onCopy = { copyTextToClipboard(context, "${event.toolName} args", formattedArgs) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AuditTimelineRow(
    log: AuditLogEntity,
    relativeTime: String
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current
    var expanded by remember { mutableStateOf(false) }

    val railColor = when {
        log.status == "OK" -> palette.emerald
        log.status in DENIED_STATUSES -> palette.amber
        else -> palette.signalRed
    }
    val formattedArgs = remember(log.sanitizedArgs) { formatJsonPayload(log.sanitizedArgs) }
    val formattedResponse = remember(log.responsePreview) { formatJsonPayload(log.responsePreview) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable { expanded = !expanded }
            .testTag("audit_log_${log.id}")
    ) {
        // Thin 3.5dp Left Status Rail
        Box(
            modifier = Modifier
                .width(3.5.dp)
                .fillMaxHeight()
                .background(railColor)
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp, vertical = 11.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = log.toolName,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            ),
                            color = palette.primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (log.status != "OK") {
                            Text(
                                text = log.status,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = railColor,
                                maxLines = 1
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "$relativeTime • ${log.clientIp}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp
                        ),
                        color = palette.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (log.tapX != null && log.tapY != null) {
                        LatencyMonoBadge(
                            text = "(${log.tapX},${log.tapY})",
                            accent = palette.activeCyan
                        )
                    }
                    LatencyMonoBadge(text = "${log.durationMs}ms", accent = palette.primaryText)
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = "Toggle details",
                        tint = palette.mutedText,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (log.tapX != null && log.tapY != null) {
                        TapCoordinatePreviewCard(
                            tapX = log.tapX,
                            tapY = log.tapY,
                            accent = railColor
                        )
                    }
                    CopyableCodeBlock(
                        title = "ARGUMENTS",
                        content = formattedArgs,
                        accentColor = palette.mutedText,
                        onCopy = { copyTextToClipboard(context, "${log.toolName} args", formattedArgs) }
                    )
                    CopyableCodeBlock(
                        title = "OUTCOME (${log.status})",
                        content = formattedResponse,
                        accentColor = railColor,
                        onCopy = { copyTextToClipboard(context, "${log.toolName} outcome", formattedResponse) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TapCoordinatePreviewCard(
    tapX: Int,
    tapY: Int,
    accent: Color
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current
    val dm = context.resources.displayMetrics
    val screenW = dm.widthPixels.coerceAtLeast(1)
    val screenH = dm.heightPixels.coerceAtLeast(1)
    val normX = (tapX.toFloat() / screenW.toFloat()).coerceIn(0f, 1f)
    val normY = (tapY.toFloat() / screenH.toFloat()).coerceIn(0f, 1f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.codeSurface)
            .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
            .padding(10.dp)
            .testTag("tap_coordinate_preview"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Canvas(
            modifier = Modifier
                .width(40.dp)
                .height(74.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(palette.surfaceElevated)
                .border(1.dp, palette.hairline, RoundedCornerShape(7.dp))
        ) {
            if (size.width <= 1f || size.height <= 1f) return@Canvas
            val cx = (normX * size.width).coerceIn(3f, (size.width - 3f).coerceAtLeast(3f))
            val cy = (normY * size.height).coerceIn(3f, (size.height - 3f).coerceAtLeast(3f))
            drawLine(
                color = accent.copy(alpha = 0.35f),
                start = Offset(cx, 0f),
                end = Offset(cx, size.height),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = accent.copy(alpha = 0.35f),
                start = Offset(0f, cy),
                end = Offset(size.width, cy),
                strokeWidth = 1.dp.toPx()
            )
            drawCircle(
                color = accent.copy(alpha = 0.28f),
                radius = 7.dp.toPx(),
                center = Offset(cx, cy)
            )
            drawCircle(
                color = accent,
                radius = 4.dp.toPx(),
                center = Offset(cx, cy),
                style = Stroke(width = 1.5.dp.toPx())
            )
            drawCircle(
                color = accent,
                radius = 1.8.dp.toPx(),
                center = Offset(cx, cy)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "TOUCH TELEMETRY",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    letterSpacing = 0.8.sp
                ),
                color = accent
            )
            Text(
                text = "Tap @ ($tapX px, $tapY px)",
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                ),
                color = palette.primaryText
            )
            Text(
                text = "Normalized ${(normX * 100).toInt()}% X, ${(normY * 100).toInt()}% Y on ${screenW}×${screenH}",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp
                ),
                color = palette.mutedText
            )
        }
    }
}

@Composable
private fun CopyableCodeBlock(
    title: String,
    content: String,
    accentColor: Color,
    onCopy: () -> Unit
) {
    val palette = LocalLiquidGlass.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    letterSpacing = 0.8.sp
                ),
                color = accentColor
            )
            IconButton(
                onClick = onCopy,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copy $title",
                    tint = palette.mutedText,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Text(
            text = content,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                lineHeight = 15.sp
            ),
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

@Composable
private fun LatencyMonoBadge(
    text: String,
    accent: Color
) {
    val palette = LocalLiquidGlass.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(palette.surfaceElevated)
            .border(1.dp, palette.hairline, RoundedCornerShape(7.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            ),
            color = accent,
            maxLines = 1
        )
    }
}

@Composable
private fun CompactToolbarAction(
    label: String?,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String,
    contentDescription: String? = label
) {
    val palette = LocalLiquidGlass.current
    val contentColor = if (enabled) palette.primaryText else palette.mutedText.copy(alpha = 0.45f)
    Row(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(palette.groupedSurface)
            .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 7.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = contentColor,
                modifier = Modifier.size(15.dp)
            )
            if (label != null) Spacer(modifier = Modifier.width(4.dp))
        }
        if (label != null) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun EmptyActivityState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String
) {
    val palette = LocalLiquidGlass.current
    DeckGroupedList {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 32.dp, horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.surfaceElevated)
                    .border(1.dp, palette.hairline, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = palette.primaryText
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
                textAlign = TextAlign.Center
            )
        }
    }
}

private val DENIED_STATUSES = setOf(
    "PRIVACY_SHIELD",
    "PRIVACY_SHIELD_RO",
    "TOKEN_SCOPE_BLOCKED",
    "TIER_BLOCKED",
    "ACL_DISABLED",
    "DENIED",
    "TIMEOUT",
    "PANIC_STOP"
)
private val prettyJsonFormatter = Json { prettyPrint = true; ignoreUnknownKeys = true }

private fun formatJsonPayload(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "{}"
    return runCatching {
        val el = prettyJsonFormatter.parseToJsonElement(trimmed)
        prettyJsonFormatter.encodeToString(JsonElement.serializer(), el)
    }.getOrDefault(trimmed)
}

private fun formatRelativeTimestamp(timestampMs: Long, fallback: SimpleDateFormat): String {
    val diffSec = ((System.currentTimeMillis() - timestampMs) / 1000L)
    return when {
        diffSec in 0..4 -> "just now"
        diffSec in 5..59 -> "${diffSec}s ago"
        diffSec in 60..3599 -> "${diffSec / 60}m ago"
        else -> fallback.format(Date(timestampMs))
    }
}
