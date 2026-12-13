package com.droidmcp.agent.ui.screens

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon as AndroidIcon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.PermissionSnapshot
import com.droidmcp.agent.domain.PillAnchorPosition
import com.droidmcp.agent.domain.SurvivalDiagnosticResult
import com.droidmcp.agent.domain.TokenScope
import com.droidmcp.agent.domain.TunnelProviderType
import com.droidmcp.agent.domain.WakeLockMode
import com.droidmcp.agent.service.DroidMcpTileService
import com.droidmcp.agent.service.PermissionInspector
import com.droidmcp.agent.ui.theme.DeckGroupedList
import com.droidmcp.agent.ui.theme.DeckHairlineDivider
import com.droidmcp.agent.ui.theme.DeckHeroSurface
import com.droidmcp.agent.ui.theme.DeckSectionLabel
import com.droidmcp.agent.ui.theme.DeckSegmentedControl
import com.droidmcp.agent.ui.theme.StatusBadgePill
import com.example.R
import com.example.ui.theme.DotoDisplayFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

private data class CapabilityItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val granted: Boolean,
    val icon: ImageVector,
    val testTag: String,
    val onClick: () -> Unit
)

@Composable
fun SurvivalScreen(
    config: AgentConfig,
    permissions: PermissionSnapshot,
    diagnosticResult: SurvivalDiagnosticResult?,
    runningDiagnostic: Boolean,
    permissionInspector: PermissionInspector,
    endpointBase: String = "http://127.0.0.1:${config.localPort}",
    onRequestPostNotifications: () -> Unit,
    onSelectWakeLockMode: (WakeLockMode) -> Unit,
    onRunDiagnostic: () -> Unit,
    onToggleActionVisualFx: (Boolean) -> Unit,
    onUpdatePillPosition: (PillAnchorPosition, Int) -> Unit,
    onPreviewFx: (String) -> Unit,
    onPreviewPillState: (String) -> Unit,
    onRotateToken: () -> Unit,
    onSaveSettings: (Int, Boolean, TunnelProviderType, String, String, String, String, Boolean, Int, Int, Boolean) -> Unit,
    onTriggerPanicStop: () -> Unit = {},
    onToggleShakePanicStop: (Boolean) -> Unit = {},
    onToggleAutoMaskSensitiveData: (Boolean) -> Unit = {},
    onAddHitlKeyword: (String) -> Unit = {},
    onRemoveHitlKeyword: (String) -> Unit = {},
    onResetHitlKeywords: () -> Unit = {},
    onCreateScopedToken: (String, TokenScope) -> Unit = { _, _ -> },
    onRevokeScopedToken: (String) -> Unit = {},
    onToggleLiveBrowserMirror: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current

    var grantedPermsExpanded by remember { mutableStateOf(false) }
    var showServerConfigSheet by remember { mutableStateOf(false) }
    var revealBearerToken by remember { mutableStateOf(false) }

    val capabilities = remember(permissions) {
        listOf(
            CapabilityItem(
                id = "a11y",
                title = "Accessibility Service",
                subtitle = "UI tree, gestures, text input & zero-prompt screenshots",
                granted = permissions.accessibilityEnabled,
                icon = Icons.Default.AccessibilityNew,
                testTag = "perm_accessibility",
                onClick = { launchSettingsSafely(context, permissionInspector.accessibilitySettingsIntent()) }
            ),
            CapabilityItem(
                id = "battery",
                title = "Battery Optimization Exemption",
                subtitle = "Prevents Android Doze from killing Ktor & tunnels",
                granted = permissions.batteryOptimizationIgnored,
                icon = Icons.Default.BatteryChargingFull,
                testTag = "perm_battery",
                onClick = { launchSettingsSafely(context, permissionInspector.batteryOptimizationIntent()) }
            ),
            CapabilityItem(
                id = "overlay",
                title = "Display Over Other Apps",
                subtitle = "Powers compact Agent Pill, HITL cards & Action FX",
                granted = permissions.overlayGranted,
                icon = Icons.Default.Layers,
                testTag = "perm_overlay",
                onClick = { launchSettingsSafely(context, permissionInspector.overlaySettingsIntent()) }
            ),
            CapabilityItem(
                id = "notif_listener",
                title = "Notification Listener",
                subtitle = "Lets MCP tools read & reply to notifications",
                granted = permissions.notificationListenerEnabled,
                icon = Icons.Default.NotificationsActive,
                testTag = "perm_notification_listener",
                onClick = { launchSettingsSafely(context, permissionInspector.notificationListenerSettingsIntent()) }
            ),
            CapabilityItem(
                id = "post_notif",
                title = "Post Notifications",
                subtitle = "Shows persistent live status & quick Stop/Rotate controls",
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
        )
    }

    val missingCaps = remember(capabilities) { capabilities.filter { !it.granted } }
    val grantedCaps = remember(capabilities) { capabilities.filter { it.granted } }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Clean System Header
            item(key = "system_header", contentType = "header") {
                Column {
                    Text(
                        text = "System",
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.primaryText
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "READINESS • OVERLAY FX STUDIO • SERVER & POWER",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            letterSpacing = 0.7.sp
                        ),
                        color = palette.mutedText
                    )
                }
            }

            // 2. TIER 1 — Compact Readiness Header (Score Ring + 1-line summary + Quick Tile)
            item(key = "readiness_hero", contentType = "readiness") {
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

                DeckHeroSurface(
                    accentColor = ringColor,
                    contentPadding = 16.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .drawWithCache {
                                    val strokeWidth = 6.5.dp.toPx()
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
                            Text(
                                text = "$score%",
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontFamily = DotoDisplayFamily,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 20.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = palette.primaryText
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    score >= 85 -> "Production Ready"
                                    score >= 55 -> "Partial Capabilities"
                                    else -> "Permissions Required"
                                },
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = palette.primaryText
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "${grantedCaps.size}/${capabilities.size} Android shields active",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.surfaceElevated)
                                    .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                                    .clickable { requestAddQuickSettingsTile(context) }
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                                    .testTag("add_qs_tile_button"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DashboardCustomize,
                                    contentDescription = null,
                                    tint = palette.primaryText,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "PIN QUICK SETTINGS TILE",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = palette.primaryText,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // 3. Smart Permission Checklist (missing expanded, granted collapsed into tidy green summary)
            item(key = "smart_permissions", contentType = "permissions") {
                val adbCmd = remember { permissionInspector.adbWriteSecureSettingsCommand() }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeckSectionLabel(
                        title = "Permissions & Capabilities",
                        subtitle = if (missingCaps.isEmpty()) "All core capabilities active" else "${missingCaps.size} action(s) needed"
                    )

                    DeckGroupedList {
                        var hasPreviousRow = false

                        // Missing permissions stay expanded with direct Grant action
                        missingCaps.forEach { cap ->
                            if (hasPreviousRow) DeckHairlineDivider(insetStart = 50.dp)
                            PermissionInsetRow(cap = cap)
                            hasPreviousRow = true
                        }

                        // Already-granted permissions collapse into one tidy emerald summary row
                        if (grantedCaps.isNotEmpty()) {
                            if (hasPreviousRow) DeckHairlineDivider(insetStart = 14.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .clickable { grantedPermsExpanded = !grantedPermsExpanded }
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                                    .testTag("granted_permissions_summary"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = palette.emerald,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = "${grantedCaps.size} of ${capabilities.size} capabilities active",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.primaryText,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = if (grantedPermsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = "Toggle granted capabilities",
                                    tint = palette.mutedText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            AnimatedVisibility(
                                visible = grantedPermsExpanded,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut()
                            ) {
                                Column {
                                    grantedCaps.forEach { cap ->
                                        DeckHairlineDivider(insetStart = 50.dp)
                                        PermissionInsetRow(cap = cap)
                                    }
                                }
                            }
                            hasPreviousRow = true
                        }

                        // Optional ADB WRITE_SECURE_SETTINGS compact row
                        if (hasPreviousRow) DeckHairlineDivider(insetStart = 50.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    copyTextToClipboard(context, "ADB Grant Command", adbCmd)
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp)
                                .testTag("perm_write_secure_settings"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Terminal,
                                contentDescription = null,
                                tint = if (permissions.writeSecureSettingsGranted) palette.emerald else palette.mutedText,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "WRITE_SECURE_SETTINGS (Optional)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Tap to copy ADB grant for headless self-heal",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            StatusBadgePill(
                                text = if (permissions.writeSecureSettingsGranted) "Active" else "Copy ADB",
                                color = if (permissions.writeSecureSettingsGranted) palette.emerald else palette.slate
                            )
                        }
                    }
                }
            }

            // 4. Safety, Privacy & Pro MCP Section (Panic Stop, Auto-Mask, HITL Keywords, Scoped Tokens, Live Mirror)
            item(key = "safety_pro_mcp", contentType = "safety_pro_mcp") {
                SafetyAndProMcpSection(
                    config = config,
                    endpointBase = endpointBase,
                    onTriggerPanicStop = onTriggerPanicStop,
                    onToggleShakePanicStop = onToggleShakePanicStop,
                    onToggleAutoMaskSensitiveData = onToggleAutoMaskSensitiveData,
                    onAddHitlKeyword = onAddHitlKeyword,
                    onRemoveHitlKeyword = onRemoveHitlKeyword,
                    onResetHitlKeywords = onResetHitlKeywords,
                    onCreateScopedToken = onCreateScopedToken,
                    onRevokeScopedToken = onRevokeScopedToken,
                    onToggleLiveBrowserMirror = onToggleLiveBrowserMirror
                )
            }

            // 5. Grouped Overlay & Visual FX Studio (Moved here cleanly from Dashboard modal)
            item(key = "overlay_fx_studio", contentType = "studio") {
                OverlayStudioSection(
                    config = config,
                    onToggleActionVisualFx = onToggleActionVisualFx,
                    onUpdatePillPosition = onUpdatePillPosition,
                    onPreviewFx = onPreviewFx,
                    onPreviewPillState = onPreviewPillState
                )
            }

            // 5. Grouped Server, Tunnel & Power Section
            item(key = "server_tunnel_power", contentType = "settings") {
                val maskedToken = remember(config.mcpBearerToken) {
                    if (config.mcpBearerToken.length > 10) {
                        "${config.mcpBearerToken.take(6)}••••••••${config.mcpBearerToken.takeLast(4)}"
                    } else {
                        "Generating..."
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeckSectionLabel(title = "Server, Tunnel & Power")

                    DeckGroupedList {
                        // Row 1: Server & Tunnel Config Sheet Trigger
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showServerConfigSheet = true }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("open_settings_button"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = null,
                                tint = palette.primaryText,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Server & Tunnel Config",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.primaryText
                                )
                                Text(
                                    text = ":${config.localPort} • ${config.tunnelProvider.shortLabel} • ${if (config.bindAllInterfaces) "LAN" else "127.0.0.1"} • ${if (config.rateLimitRpm == 0) "No cap" else "${config.rateLimitRpm} rpm"}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.5.sp
                                    ),
                                    color = palette.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Edit server and tunnel configuration",
                                tint = palette.mutedText,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        DeckHairlineDivider(insetStart = 45.dp)

                        // Row 2: Bearer Token Reveal / Copy / Rotate
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Key,
                                contentDescription = null,
                                tint = palette.primaryText,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Bearer Auth Token",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.primaryText
                                )
                                Text(
                                    text = if (revealBearerToken) config.mcpBearerToken else maskedToken,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.5.sp
                                    ),
                                    color = palette.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { revealBearerToken = !revealBearerToken }) {
                                Icon(
                                    imageVector = if (revealBearerToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Reveal or hide bearer token",
                                    tint = palette.mutedText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { copyTextToClipboard(context, "Bearer Token", config.mcpBearerToken) }) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copy bearer token",
                                    tint = palette.primaryText,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    onRotateToken()
                                    Toast.makeText(context, "Rotated Bearer Token", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.testTag("rotate_token_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Rotate bearer token",
                                    tint = palette.amber,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        DeckHairlineDivider(insetStart = 14.dp)

                        // Row 3: WakeLock Policy Compact Segmented Control
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "WakeLock & Wi-Fi Policy",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.primaryText
                            )
                            DeckSegmentedControl(
                                items = WakeLockMode.entries,
                                selectedItem = config.wakeLockMode,
                                labelProvider = { mode ->
                                    when (mode) {
                                        WakeLockMode.ALWAYS_ON -> "Always"
                                        WakeLockMode.ACTIVE_SESSION -> "Active"
                                        WakeLockMode.DISABLED -> "Off"
                                    }
                                },
                                onSelect = onSelectWakeLockMode,
                                testTagProvider = { "wakelock_${it.name.lowercase()}" }
                            )
                            Text(
                                text = config.wakeLockMode.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                        }

                        DeckHairlineDivider(insetStart = 14.dp)

                        // Row 4: 1-Tap Survival Diagnostic
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onRunDiagnostic,
                                enabled = !runningDiagnostic,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.invertedSurface,
                                    contentColor = palette.invertedText
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("test_survival_button")
                            ) {
                                if (runningDiagnostic) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = palette.invertedText
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        "CHECKING SURVIVAL...",
                                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.HealthAndSafety,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        "RUN SURVIVAL DIAGNOSTIC",
                                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily)
                                    )
                                }
                            }

                            if (diagnosticResult != null) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.codeSurface)
                                        .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                                        .padding(10.dp),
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
    }

    if (showServerConfigSheet) {
        ServerConfigSheet(
            config = config,
            onDismiss = { showServerConfigSheet = false },
            onSave = { port, bindAll, provider, ngrokToken, ngrokDomain, cfToken, cfHost, autoStart, timeout, rateLimitRpm, poolingEnabled ->
                onSaveSettings(port, bindAll, provider, ngrokToken, ngrokDomain, cfToken, cfHost, autoStart, timeout, rateLimitRpm, poolingEnabled)
                showServerConfigSheet = false
                Toast.makeText(context, "Configuration saved securely", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@Composable
private fun PermissionInsetRow(cap: CapabilityItem) {
    val palette = LocalLiquidGlass.current
    val accent = if (cap.granted) palette.emerald else palette.amber

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable(onClick = cap.onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp)
            .testTag(cap.testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = cap.icon,
            contentDescription = cap.title,
            tint = accent,
            modifier = Modifier.size(19.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = cap.title,
                style = MaterialTheme.typography.titleSmall,
                color = palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = cap.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        StatusBadgePill(
            text = if (cap.granted) "Active" else "Grant",
            color = accent
        )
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
