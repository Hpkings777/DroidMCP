package com.droidmcp.agent.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

private enum class ToolsFilterTab(val label: String) {
    ALL("All Tools"),
    PERCEPTION("Perception"),
    ACTION("Action"),
    SYSTEM("System"),
    PRIVACY_SHIELD("Privacy Shield")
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
            item {
                Column {
                    Text(
                        text = "MCP Tools & ACLs",
                        style = MaterialTheme.typography.headlineMedium,
                        color = palette.primaryText
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${McpToolCatalog.allTools.size} native tools • Per-tool HITL & Sensitive App Privacy Shield",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search tools, permissions, or packages...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tools_search_input")
                )
            }

            // Custom Hydrated Liquid Glass Filter Pills
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ToolsFilterTab.entries.forEach { tab ->
                        val selected = selectedFilter == tab
                        val accent = if (tab == ToolsFilterTab.PRIVACY_SHIELD) palette.amber else palette.cyan
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (selected) accent.copy(alpha = if (palette.isDark) 0.28f else 0.18f)
                                    else palette.glassTop
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (selected) accent.copy(alpha = 0.85f) else palette.divider,
                                    shape = RoundedCornerShape(50)
                                )
                                .clickable { selectedFilter = tab }
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                .testTag("filter_${tab.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (selected) accent else palette.primaryText
                            )
                        }
                    }
                }
            }

            if (selectedFilter == ToolsFilterTab.PRIVACY_SHIELD) {
                item {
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

                items(filteredPackages, key = { it.packageName }) { pkg ->
                    LiquidGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 18.dp,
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
                                modifier = Modifier.size(22.dp)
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
                                        tint = palette.coral,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                items(filteredTools, key = { it.name }) { spec ->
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
        ToolCategory.PERCEPTION -> palette.cyan
        ToolCategory.ACTION -> palette.amber
        ToolCategory.SYSTEM -> palette.emerald
    }

    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth().testTag("tool_card_${spec.name}"),
        cornerRadius = 20.dp,
        contentPadding = 16.dp,
        accentBorder = if (enabled) categoryColor.copy(alpha = 0.42f) else null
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
                    StatusBadgePill(text = spec.requiredPermission, color = palette.indigo)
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
        HorizontalDivider(color = palette.divider)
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
                    text = "Require HITL",
                    style = MaterialTheme.typography.labelLarge,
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
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("test_tool_${spec.name}")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, tint = palette.cyan, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Test", color = palette.primaryText)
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
                    text = "JSON Input Schema",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.cyan
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = schemaPretty,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = palette.primaryText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.divider, RoundedCornerShape(12.dp))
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
    var argsText by remember(spec.name) { mutableStateOf(spec.sampleArgsJson) }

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
            Text(
                text = "Test Tool: ${spec.name}",
                style = MaterialTheme.typography.titleLarge.copy(fontFamily = JetBrainsMonoFamily),
                color = palette.primaryText
            )
            Text(
                text = "Executes directly through AccessControlEngine & DeviceAutomationBridge (honors ACLs, Privacy Shield & Execution Tier).",
                style = MaterialTheme.typography.bodySmall,
                color = palette.mutedText
            )
            OutlinedTextField(
                value = argsText,
                onValueChange = { argsText = it },
                label = { Text("JSON Arguments") },
                textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                colors = liquidTextFieldColors(),
                shape = RoundedCornerShape(14.dp),
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { onRun(argsText) },
                enabled = !state.running,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("run_test_tool_button")
            ) {
                if (state.running) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Executing...")
                } else {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Invoke Tool")
                }
            }

            if (state.lastToolName == spec.name && state.output.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusBadgePill(
                        text = if (state.isError) "Error / Blocked" else "Success",
                        color = if (state.isError) palette.coral else palette.emerald
                    )
                    Text(
                        text = "${state.durationMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.divider, RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Text(
                        text = state.output,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = if (state.isError) palette.coral else palette.primaryText
                    )
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun FilledAddPackageButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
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
                    shape = RoundedCornerShape(12.dp)
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Display Label") },
                    placeholder = { Text("My Banking App") },
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(12.dp)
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
