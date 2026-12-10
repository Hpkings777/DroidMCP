package com.droidmcp.agent.ui.screens

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.data.db.BlockedPackageEntity
import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.McpToolSpec
import com.droidmcp.agent.domain.ToolCategory
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.ui.ToolTestState
import com.droidmcp.agent.ui.theme.LiquidGlassCard
import com.droidmcp.agent.ui.theme.LiquidSectionHeader
import com.droidmcp.agent.ui.theme.StatusBadgePill
import com.droidmcp.agent.ui.theme.liquidSwitchColors
import com.droidmcp.agent.ui.theme.liquidTextFieldColors
import com.example.ui.theme.DotoDisplayFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

private enum class ToolsFilterTab(val label: String) {
    ALL("All"),
    PERCEPTION("Perception"),
    ACTION("Action"),
    SYSTEM("System"),
    PRIVACY_SHIELD("Privacy Shield")
}

private data class PlaygroundPreset(
    val id: String,
    val label: String,
    val argsJson: String
)

private fun presetsForTool(spec: McpToolSpec): List<PlaygroundPreset> = when (spec.name) {
    "take_screenshot" -> listOf(
        PlaygroundPreset("webp_fast", "WebP Fast", """{"scale":0.5,"quality":75,"format":"webp","max_dimension":900}"""),
        PlaygroundPreset("crop_top", "Top Crop", """{"scale":0.7,"format":"webp","crop":{"x":0,"y":0,"width":720,"height":480},"redact_status_bar":true}"""),
        PlaygroundPreset("png_ocr", "PNG Redacted", """{"scale":0.6,"format":"png","redact_status_bar":true}""")
    )
    "get_accessibility_tree" -> listOf(
        PlaygroundPreset("cached", "Cached Tree", """{"interactive_only":true,"max_depth":16}"""),
        PlaygroundPreset("fresh", "Force Refresh", """{"interactive_only":true,"max_depth":16,"force_refresh":true}""")
    )
    "batch_actions" -> listOf(
        PlaygroundPreset(
            "inspect_chain",
            "Idle + State",
            """{"steps":[{"tool":"wait_for_idle","arguments":{"stable_ms":300,"timeout_ms":2000}},{"tool":"get_device_state","arguments":{}}],"stop_on_error":true}"""
        ),
        PlaygroundPreset(
            "scroll_shot",
            "Swipe + Shot",
            """{"steps":[{"tool":"swipe","arguments":{"direction":"up"}},{"tool":"wait_for_idle","arguments":{"stable_ms":350}},{"tool":"take_screenshot","arguments":{"format":"webp","scale":0.5}}],"stop_on_error":true}"""
        )
    )
    else -> listOf(
        PlaygroundPreset("sample", "Default Sample", spec.sampleArgsJson)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsAclScreen(
    policies: List<ToolPolicyEntity>,
    blockedPackages: List<BlockedPackageEntity>,
    toolTestState: ToolTestState,
    onSetToolEnabled: (String, Boolean) -> Unit,
    onSetToolRequiresHitl: (String, Boolean) -> Unit,
    onRunToolTest: (String, String) -> Unit,
    onAddBlockedPackage: (String, String) -> Unit,
    onSetBlockedPackageEnabled: (String, Boolean) -> Unit,
    onRemoveBlockedPackage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    val prettyJson = remember { Json { prettyPrint = true } }

    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(ToolsFilterTab.ALL) }
    var testingSpec by remember { mutableStateOf<McpToolSpec?>(null) }
    var showAddPackageDialog by remember { mutableStateOf(false) }

    val policyByName = remember(policies) { policies.associateBy { it.toolName } }

    val filteredTools = remember(searchQuery, selectedFilter, policyByName) {
        McpToolCatalog.allTools.filter { spec ->
            val matchesCat = when (selectedFilter) {
                ToolsFilterTab.ALL -> true
                ToolsFilterTab.PERCEPTION -> spec.category == ToolCategory.PERCEPTION
                ToolsFilterTab.ACTION -> spec.category == ToolCategory.ACTION
                ToolsFilterTab.SYSTEM -> spec.category == ToolCategory.SYSTEM
                ToolsFilterTab.PRIVACY_SHIELD -> false
            }
            val q = searchQuery.trim().lowercase()
            val matchesQuery = q.isBlank() ||
                spec.name.lowercase().contains(q) ||
                spec.description.lowercase().contains(q) ||
                spec.requiredPermission.lowercase().contains(q)
            matchesCat && matchesQuery
        }
    }

    val filteredPackages = remember(searchQuery, blockedPackages) {
        val q = searchQuery.trim().lowercase()
        blockedPackages.filter { pkg ->
            q.isBlank() ||
                pkg.label.lowercase().contains(q) ||
                pkg.packageName.lowercase().contains(q)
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
            item(key = "tools_header", contentType = "header") {
                Column {
                    Text(
                        text = "TOOLS & ACLS",
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = DotoDisplayFamily,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.2.sp
                        ),
                        color = palette.primaryText
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${McpToolCatalog.allTools.size} NATIVE TOOLS // PLAYGROUND & PRIVACY SHIELD",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp,
                            letterSpacing = 0.7.sp
                        ),
                        color = palette.mutedText
                    )
                }
            }

            item(key = "tools_search", contentType = "search") {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search tools, permissions, or packages...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tools_search_input")
                )
            }

            // Monochrome Tactile Filter Pills
            item(key = "tools_filters", contentType = "filters") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ToolsFilterTab.entries.forEach { tab ->
                        val selected = selectedFilter == tab
                        val activeBg = if (tab == ToolsFilterTab.PRIVACY_SHIELD) palette.amber else palette.invertedSurface
                        val activeFg = if (tab == ToolsFilterTab.PRIVACY_SHIELD) Color(0xFF09090B) else palette.invertedText
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) activeBg else palette.glassTop)
                                .border(
                                    width = 1.dp,
                                    color = if (selected) activeBg else palette.hairline,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { selectedFilter = tab }
                                .padding(horizontal = 14.dp, vertical = 9.dp)
                                .testTag("filter_${tab.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tab.label.uppercase(),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    letterSpacing = 0.7.sp
                                ),
                                color = if (selected) activeFg else palette.mutedText
                            )
                        }
                    }
                }
            }

            if (selectedFilter == ToolsFilterTab.PRIVACY_SHIELD) {
                item(key = "shield_banner", contentType = "banner") {
                    LiquidGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        accentBorder = palette.amber
                    ) {
                        LiquidSectionHeader(
                            title = "Sensitive App Privacy Shield",
                            subtitle = "Automatically blocks screenshots, UI trees & typing when any enabled app below is foregrounded",
                            trailing = {
                                FilledAddPackageButton(onClick = { showAddPackageDialog = true })
                            }
                        )
                    }
                }

                items(
                    items = filteredPackages,
                    key = { it.packageName },
                    contentType = { "blocked_pkg" }
                ) { pkg ->
                    LiquidGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 16.dp,
                        contentPadding = 14.dp
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.PrivacyTip,
                                contentDescription = null,
                                tint = if (pkg.enabled) palette.emerald else palette.slate,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pkg.label, style = MaterialTheme.typography.titleSmall, color = palette.primaryText)
                                Text(
                                    pkg.packageName,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                    color = palette.mutedText
                                )
                            }
                            Switch(
                                checked = pkg.enabled,
                                onCheckedChange = { onSetBlockedPackageEnabled(pkg.packageName, it) },
                                colors = liquidSwitchColors(palette.emerald)
                            )
                            if (!pkg.isDefault) {
                                IconButton(onClick = { onRemoveBlockedPackage(pkg.packageName) }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Remove blocked package",
                                        tint = palette.signalRed,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                items(
                    items = filteredTools,
                    key = { it.name },
                    contentType = { "tool_acl" }
                ) { spec ->
                    val policy = policyByName[spec.name]
                    val isEnabled = policy?.enabled ?: spec.defaultEnabled
                    val requiresHitl = policy?.requiresHitl ?: spec.defaultRequiresHitl
                    ToolAclCard(
                        spec = spec,
                        enabled = isEnabled,
                        requiresHitl = requiresHitl,
                        schemaPretty = remember(spec.name) {
                            prettyJson.encodeToString(JsonObject.serializer(), spec.inputSchema)
                        },
                        onToggleEnabled = { onSetToolEnabled(spec.name, it) },
                        onToggleHitl = { onSetToolRequiresHitl(spec.name, it) },
                        onOpenTestSheet = { testingSpec = spec }
                    )
                }
            }
        }
    }

    testingSpec?.let { spec ->
        TestToolRunnerSheet(
            spec = spec,
            state = toolTestState,
            onRun = { argsJson -> onRunToolTest(spec.name, argsJson) },
            onDismiss = { testingSpec = null }
        )
    }

    if (showAddPackageDialog) {
        AddBlockedPackageDialog(
            onDismiss = { showAddPackageDialog = false },
            onAdd = { pkg, label ->
                onAddBlockedPackage(pkg, label)
                showAddPackageDialog = false
            }
        )
    }
}

@Composable
private fun ToolAclCard(
    spec: McpToolSpec,
    enabled: Boolean,
    requiresHitl: Boolean,
    schemaPretty: String,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleHitl: (Boolean) -> Unit,
    onOpenTestSheet: () -> Unit
) {
    val palette = LocalLiquidGlass.current
    var expanded by remember { mutableStateOf(false) }

    val categoryColor = when (spec.category) {
        ToolCategory.PERCEPTION -> palette.primaryText
        ToolCategory.ACTION -> palette.amber
        ToolCategory.SYSTEM -> palette.emerald
    }

    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth().testTag("tool_card_${spec.name}"),
        cornerRadius = 16.dp,
        contentPadding = 15.dp,
        accentBorder = if (enabled && spec.name == "batch_actions") palette.signalRed else null
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = spec.name,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = palette.primaryText
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusBadgePill(text = spec.category.label, color = categoryColor)
                    StatusBadgePill(text = spec.requiredPermission, color = palette.slate)
                }
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggleEnabled,
                colors = liquidSwitchColors(palette.emerald),
                modifier = Modifier.testTag("tool_enable_${spec.name}")
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = spec.description,
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText
        )

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = palette.hairline)
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onToggleHitl(!requiresHitl) }
            ) {
                Text(
                    text = "HITL",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                    color = if (requiresHitl) palette.amber else palette.mutedText
                )
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = requiresHitl,
                    onCheckedChange = onToggleHitl,
                    colors = liquidSwitchColors(palette.amber),
                    modifier = Modifier.testTag("tool_hitl_${spec.name}")
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = onOpenTestSheet,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("test_tool_${spec.name}")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = palette.signalRed, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Playground", color = palette.primaryText)
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = "Expand JSON Schema",
                        tint = palette.mutedText
                    )
                }
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(top = 10.dp)) {
                Text(
                    text = "JSON INPUT SCHEMA",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.mutedText
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = schemaPretty,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = palette.primaryText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                        .padding(12.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TestToolRunnerSheet(
    spec: McpToolSpec,
    state: ToolTestState,
    onRun: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalLiquidGlass.current
    val presets = remember(spec.name) { presetsForTool(spec) }
    var argsText by remember(spec.name) { mutableStateOf(spec.sampleArgsJson) }

    val jsonValid = remember(argsText) {
        val trimmed = argsText.trim()
        if (trimmed.isBlank()) true
        else runCatching { Json.parseToJsonElement(trimmed).jsonObject }.isSuccess
    }

    val decodedPreview = remember(state.lastToolName, state.imageBase64) {
        if (state.lastToolName == spec.name && !state.imageBase64.isNullOrBlank()) {
            runCatching {
                val bytes = Base64.decode(state.imageBase64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        } else {
            null
        }
    }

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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "TOOL PLAYGROUND",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.mutedText
                    )
                    Text(
                        text = spec.name,
                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = JetBrainsMonoFamily),
                        color = palette.primaryText
                    )
                }
                StatusBadgePill(
                    text = if (jsonValid) "Valid JSON" else "Syntax Err",
                    color = if (jsonValid) palette.emerald else palette.signalRed
                )
            }

            // Quick argument preset chips
            if (presets.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presets.forEach { preset ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.surfaceElevated)
                                .border(1.dp, palette.hairline, RoundedCornerShape(8.dp))
                                .clickable { argsText = preset.argsJson }
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                                .testTag("playground_preset_${preset.id}")
                        ) {
                            Text(
                                text = preset.label.uppercase(),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.sp
                                ),
                                color = palette.primaryText
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = argsText,
                onValueChange = { argsText = it },
                label = { Text("JSON Arguments") },
                textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                colors = liquidTextFieldColors(),
                shape = RoundedCornerShape(12.dp),
                minLines = 3,
                maxLines = 7,
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = { onRun(argsText) },
                enabled = !state.running && jsonValid,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.invertedSurface,
                    contentColor = palette.invertedText
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("run_test_tool_button")
            ) {
                if (state.running) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = palette.invertedText
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("EXECUTING...", style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily))
                } else {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("INVOKE TOOL", style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily))
                }
            }

            if (state.lastToolName == spec.name && state.output.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusBadgePill(
                        text = if (state.isError) "Error / Blocked" else "OK",
                        color = if (state.isError) palette.signalRed else palette.emerald
                    )
                    StatusBadgePill(
                        text = "${state.durationMs}ms",
                        color = palette.primaryText
                    )
                }

                if (decodedPreview != null) {
                    Image(
                        bitmap = decodedPreview,
                        contentDescription = "Captured screenshot preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.codeSurface)
                            .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                            .testTag("playground_image_preview")
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = state.output,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = if (state.isError) palette.signalRed else palette.primaryText
                    )
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun FilledAddPackageButton(onClick: () -> Unit) {
    val palette = LocalLiquidGlass.current
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.invertedSurface,
            contentColor = palette.invertedText
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = Modifier.testTag("add_blocked_package_button")
    ) {
        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text("Add")
    }
}

@Composable
private fun AddBlockedPackageDialog(
    onDismiss: () -> Unit,
    onAdd: (String, String) -> Unit
) {
    val palette = LocalLiquidGlass.current
    var packageName by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = palette.primaryText,
        textContentColor = palette.primaryText,
        title = { Text("Add Protected App", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text("Android Package Name") },
                    placeholder = { Text("com.example.bank") },
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(10.dp)
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Display Label") },
                    placeholder = { Text("My Banking App") },
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(10.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(packageName, label) },
                enabled = packageName.trim().contains('.')
            ) {
                Text("Protect App")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = palette.mutedText)
            }
        }
    )
}
