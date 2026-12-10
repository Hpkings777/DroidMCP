package com.droidmcp.agent.ui.screens

import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon as AndroidIcon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.droidmcp.agent.domain.PermissionSnapshot
import com.droidmcp.agent.domain.SurvivalDiagnosticResult
import com.droidmcp.agent.domain.WakeLockMode
import com.droidmcp.agent.service.DroidMcpTileService
import com.droidmcp.agent.service.PermissionInspector
import com.droidmcp.agent.ui.theme.LiquidGlassCard
import com.droidmcp.agent.ui.theme.LiquidSectionHeader
import com.droidmcp.agent.ui.theme.StatusBadgePill
import com.example.R
import com.example.ui.theme.DotoDisplayFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

@Composable
fun SurvivalScreen(
    permissions: PermissionSnapshot,
    wakeLockMode: WakeLockMode,
    diagnosticResult: SurvivalDiagnosticResult?,
    runningDiagnostic: Boolean,
    permissionInspector: PermissionInspector,
    onRequestPostNotifications: () -> Unit,
    onSelectWakeLockMode: (WakeLockMode) -> Unit,
    onRunDiagnostic: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current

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
            item(key = "survival_header", contentType = "header") {
                Column {
                    Text(
                        text = "SURVIVAL & HEALTH",
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = DotoDisplayFamily,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.2.sp
                        ),
                        color = palette.primaryText
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "DOZE IMMUNITY // ACCESSIBILITY BRIDGE // QUICK TILE",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp,
                            letterSpacing = 0.7.sp
                        ),
                        color = palette.mutedText
                    )
                }
            }

            // Tactile Minimal Health Ring Card (drawWithCache, dot-matrix %)
            item(key = "health_ring", contentType = "health") {
                val score = permissions.healthScore
                val ringColor = when {
                    score >= 85 -> palette.emerald
                    score >= 55 -> palette.amber
                    else -> palette.signalRed
                }
                val trackColor = palette.hairline
                val animatedSweep by animateFloatAsState(
                    targetValue = (score / 100f) * 360f,
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 260f),
                    label = "healthRingSweep"
                )

                LiquidGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    accentBorder = ringColor
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(98.dp)
                                .drawWithCache {
                                    val strokeWidth = 8.dp.toPx()
                                    val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                                    onDrawBehind {
                                        drawArc(
                                            color = trackColor,
                                            startAngle = -90f,
                                            sweepAngle = 360f,
                                            useCenter = false,
                                            style = stroke
                                        )
                                        drawArc(
                                            color = ringColor,
                                            startAngle = -90f,
                                            sweepAngle = animatedSweep.coerceAtLeast(8f),
                                            useCenter = false,
                                            style = stroke
                                        )
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "$score%",
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontFamily = DotoDisplayFamily,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 23.sp
                                    ),
                                    color = palette.primaryText
                                )
                                Text(
                                    text = "READY",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 9.sp
                                    ),
                                    color = palette.mutedText
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    score >= 85 -> "Production Ready"
                                    score >= 55 -> "Partial Capabilities"
                                    else -> "Permissions Required"
                                },
                                style = MaterialTheme.typography.titleLarge,
                                color = palette.primaryText
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Grant Accessibility and Battery Optimization exemption for uninterrupted 24/7 MCP automation.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                        }
                    }
                }
            }

            // Quick Settings Tile One-Tap Card
            item(key = "quick_settings_tile", contentType = "tile") {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.surfaceElevated)
                                .border(1.dp, palette.hairline, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.DashboardCustomize,
                                contentDescription = null,
                                tint = palette.signalRed,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Quick Settings Tile",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.primaryText
                            )
                            Text(
                                text = "Toggle the MCP server from Android's shade with one tap — even when DroidMCP is closed.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { requestAddQuickSettingsTile(context) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("add_qs_tile_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DashboardCustomize,
                            contentDescription = null,
                            tint = palette.primaryText,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                "Add DroidMCP Tile to Quick Settings"
                            } else {
                                "How to Pin DroidMCP Tile"
                            },
                            color = palette.primaryText
                        )
                    }
                }
            }

            // 1-Tap Permission Cards
            item(key = "perm_section", contentType = "section") {
                LiquidSectionHeader(
                    title = "Android System Capabilities",
                    subtitle = "Tap any card to jump directly to its Android system settings screen"
                )
            }

            item(key = "perm_a11y", contentType = "perm") {
                PermissionActionCard(
                    title = "Accessibility Service",
                    subtitle = "Enables UI tree inspection, gestures, text input & zero-prompt screenshots",
                    granted = permissions.accessibilityEnabled,
                    icon = Icons.Default.AccessibilityNew,
                    testTag = "perm_accessibility",
                    onClick = { launchSettingsSafely(context, permissionInspector.accessibilitySettingsIntent()) }
                )
            }

            item(key = "perm_battery", contentType = "perm") {
                PermissionActionCard(
                    title = "Battery Optimization Exemption",
                    subtitle = "Prevents Android Doze and OEM killers from terminating Ktor & tunnels",
                    granted = permissions.batteryOptimizationIgnored,
                    icon = Icons.Default.BatteryChargingFull,
                    testTag = "perm_battery",
                    onClick = { launchSettingsSafely(context, permissionInspector.batteryOptimizationIntent()) }
                )
            }

            item(key = "perm_overlay", contentType = "perm") {
                PermissionActionCard(
                    title = "Display Over Other Apps (Overlay)",
                    subtitle = "Powers the Dynamic Agent Pill & floating HITL approval cards",
                    granted = permissions.overlayGranted,
                    icon = Icons.Default.Layers,
                    testTag = "perm_overlay",
                    onClick = { launchSettingsSafely(context, permissionInspector.overlaySettingsIntent()) }
                )
            }

            item(key = "perm_notif_listener", contentType = "perm") {
                PermissionActionCard(
                    title = "Notification Listener Bridge",
                    subtitle = "Allows MCP clients to inspect active notifications via read_notifications",
                    granted = permissions.notificationListenerEnabled,
                    icon = Icons.Default.NotificationsActive,
                    testTag = "perm_notification_listener",
                    onClick = { launchSettingsSafely(context, permissionInspector.notificationListenerSettingsIntent()) }
                )
            }

            item(key = "perm_post_notif", contentType = "perm") {
                PermissionActionCard(
                    title = "Post Notifications",
                    subtitle = "Displays persistent live status notification with Stop & Rotate Token actions",
                    granted = permissions.postNotificationsGranted,
                    icon = Icons.Default.Notifications,
                    testTag = "perm_post_notifications",
                    onClick = {
                        if (!permissions.postNotificationsGranted) {
                            onRequestPostNotifications()
                        } else {
                            launchSettingsSafely(context, permissionInspector.appNotificationSettingsIntent())
                        }
                    }
                )
            }

            item(key = "perm_adb", contentType = "adb") {
                val adbCmd = permissionInspector.adbWriteSecureSettingsCommand()
                LiquidGlassCard(
                    modifier = Modifier.fillMaxWidth().testTag("perm_write_secure_settings"),
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("ADB Grant Command", adbCmd))
                        Toast.makeText(context, "Copied ADB grant command", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Terminal,
                                contentDescription = null,
                                tint = if (permissions.writeSecureSettingsGranted) palette.emerald else palette.primaryText,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    "WRITE_SECURE_SETTINGS (Optional ADB)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.primaryText
                                )
                                Text(
                                    "Optional power-user grant for headless accessibility self-healing",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.mutedText
                                )
                            }
                        }
                        StatusBadgePill(
                            text = if (permissions.writeSecureSettingsGranted) "Granted" else "Copy ADB",
                            color = if (permissions.writeSecureSettingsGranted) palette.emerald else palette.primaryText
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.codeSurface)
                            .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = adbCmd,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = palette.primaryText,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy ADB command",
                            tint = palette.mutedText,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // WakeLock Mode Selector
            item(key = "wakelock_selector", contentType = "wakelock") {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            tint = palette.amber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "WAKELOCK & WI-FI POLICY",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                letterSpacing = 1.1.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = palette.primaryText
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        WakeLockMode.entries.forEach { mode ->
                            val selected = wakeLockMode == mode
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) palette.invertedSurface else palette.codeSurface)
                                    .border(
                                        width = 1.dp,
                                        color = if (selected) palette.invertedSurface else palette.hairline,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onSelectWakeLockMode(mode) }
                                    .padding(14.dp)
                                    .testTag("wakelock_${mode.name.lowercase()}"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mode.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (selected) palette.invertedText else palette.primaryText
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = mode.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (selected) palette.invertedText.copy(alpha = 0.78f) else palette.mutedText
                                    )
                                }
                                if (selected) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = palette.invertedText,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Background Survival Diagnostic Card
            item(key = "diagnostic", contentType = "diagnostic") {
                LiquidGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.HealthAndSafety,
                            contentDescription = null,
                            tint = palette.emerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "SURVIVAL DIAGNOSTIC",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                letterSpacing = 1.1.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = palette.primaryText
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Verifies live loopback /health latency, WorkManager 15-min Watchdog schedule, WakeLock status, and battery whitelist.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = onRunDiagnostic,
                        enabled = !runningDiagnostic,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.invertedSurface,
                            contentColor = palette.invertedText
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("test_survival_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (runningDiagnostic) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = palette.invertedText
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("RUNNING CHECKS...", style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily))
                        } else {
                            Text("TEST BACKGROUND SURVIVAL", style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily))
                        }
                    }

                    if (diagnosticResult != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.codeSurface)
                                .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = diagnosticResult.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (diagnosticResult.healthEndpointOk) palette.emerald else palette.amber
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatusBadgePill(
                                    text = if (diagnosticResult.healthEndpointOk) "/health ${diagnosticResult.healthLatencyMs}ms" else "/health down",
                                    color = if (diagnosticResult.healthEndpointOk) palette.emerald else palette.signalRed
                                )
                                StatusBadgePill(
                                    text = if (diagnosticResult.watchdogScheduled) "Watchdog Armed" else "Watchdog Idle",
                                    color = if (diagnosticResult.watchdogScheduled) palette.emerald else palette.amber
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
private fun PermissionActionCard(
    title: String,
    subtitle: String,
    granted: Boolean,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit
) {
    val palette = LocalLiquidGlass.current
    val badgeColor = if (granted) palette.emerald else palette.amber

    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth().testTag(testTag),
        cornerRadius = 16.dp,
        contentPadding = 15.dp,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surfaceElevated)
                    .border(1.dp, badgeColor.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = badgeColor,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = palette.primaryText)
                Spacer(modifier = Modifier.height(3.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.mutedText)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                StatusBadgePill(
                    text = if (granted) "Active" else "Grant",
                    color = badgeColor
                )
                Spacer(modifier = Modifier.height(6.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = "Open settings",
                    tint = palette.mutedText,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

private fun requestAddQuickSettingsTile(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val statusBarManager = context.getSystemService(StatusBarManager::class.java)
        if (statusBarManager != null) {
            runCatching {
                statusBarManager.requestAddTileService(
                    ComponentName(context, DroidMcpTileService::class.java),
                    "DroidMCP",
                    AndroidIcon.createWithResource(context, R.drawable.ic_stat_droidmcp),
                    ContextCompat.getMainExecutor(context)
                ) { resultCode ->
                    val message = when (resultCode) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                            "DroidMCP Quick Settings tile added"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                            "DroidMCP tile is already in Quick Settings"
                        else ->
                            "You can pin DroidMCP anytime from the Quick Settings edit panel"
                    }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }.onFailure {
                Toast.makeText(
                    context,
                    "Swipe down Quick Settings, tap Edit, and drag DroidMCP into your active tiles.",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }
    }
    Toast.makeText(
        context,
        "Swipe down Quick Settings, tap Edit, and drag DroidMCP into your active tiles.",
        Toast.LENGTH_LONG
    ).show()
}

private fun launchSettingsSafely(context: Context, intent: Intent) {
    runCatching {
        context.startActivity(intent)
    }.onFailure {
        runCatching {
            val fallback = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(fallback)
        }.onFailure {
            Toast.makeText(context, "Unable to open Android settings on this device", Toast.LENGTH_SHORT).show()
        }
    }
}
