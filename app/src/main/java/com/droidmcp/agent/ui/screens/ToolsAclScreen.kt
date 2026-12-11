package com.droidmcp.agent.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.data.db.BlockedPackageEntity
import com.droidmcp.agent.data.db.ToolPolicyEntity
import com.droidmcp.agent.domain.McpToolSpec
import com.droidmcp.agent.mcp.McpToolCatalog
import com.droidmcp.agent.ui.ToolTestState
import com.droidmcp.agent.ui.theme.DeckFilterChip
import com.droidmcp.agent.ui.theme.DeckGroupedList
import com.droidmcp.agent.ui.theme.DeckHairlineDivider
import com.droidmcp.agent.ui.theme.DeckSectionLabel
import com.droidmcp.agent.ui.theme.liquidSwitchColors
import com.droidmcp.agent.ui.theme.liquidTextFieldColors
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

private enum class ToolsFilterGroup(val label: String) {
    ALL("All"),
    PERCEPTION("Perception"),
    TOUCH_GESTURES("Touch & Gestures"),
    NAVIGATION("Navigation"),
    SYSTEM_MEDIA("System & Media"),
    NOTIFICATIONS("Notifications"),
    PRIVACY_SHIELD("Privacy Shield")
}

private fun classifyToolGroup(spec: McpToolSpec): ToolsFilterGroup = when (spec.name) {
    "get_current_activity",
    "extract_screen_text",
    "get_accessibility_tree",
    "find_nodes",
    "wait_for_element",
    "wait_for_idle",
    "take_screenshot" -> ToolsFilterGroup.PERCEPTION

    "click_node",
    "clear_and_type",
    "tap",
    "double_tap",
    "long_press",
    "swipe",
    "scroll_to",
    "input_text",
    "batch_actions" -> ToolsFilterGroup.TOUCH_GESTURES

    "press_key",
    "launch_app",
    "open_url",
    "open_system_settings",
    "open_panel",
    "list_installed_apps" -> ToolsFilterGroup.NAVIGATION

    "read_notifications",
    "dismiss_notification",
    "reply_notification" -> ToolsFilterGroup.NOTIFICATIONS

    else -> ToolsFilterGroup.SYSTEM_MEDIA
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ToolsAclScreen(
    policies: List<ToolPolicyEntity>,
    blockedPackages: List<BlockedPackageEntity>,
    toolTestState: ToolTestState,
    onSetToolEnabled: (String, Boolean) -> Unit,
    onSetToolRequiresHitl: (String, Boolean) -> Unit,
    onResetToolDefaults: () -> Unit = {},
    onRequireHitlOnMutating: () -> Unit = {},
    onRunToolTest: (String, String) -> Unit,
    onAddBlockedPackage: (String, String) -> Unit,
    onSetBlockedPackageEnabled: (String, Boolean) -> Unit,
    onRemoveBlockedPackage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current
    val prettyJson = remember { Json { prettyPrint = true } }

    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(ToolsFilterGroup.ALL) }
    var testingSpec by remember { mutableStateOf<McpToolSpec?>(null) }
    var showAddPackageDialog by remember { mutableStateOf(false) }
    var bulkMenuExpanded by remember { mutableStateOf(false) }

    val policyByName = remember(policies) { policies.associateBy { it.toolName } }
    val enabledCount = remember(policies) {
        if (policies.isEmpty()) McpToolCatalog.allTools.size else policies.count { it.enabled }
    }
    val hitlCount = remember(policies) {
        if (policies.isEmpty()) McpToolCatalog.allTools.count { it.defaultRequiresHitl } else policies.count { it.requiresHitl }
    }

    val filteredToolsByGroup = remember(searchQuery, selectedFilter) {
        val q = searchQuery.trim().lowercase()
        val matched = McpToolCatalog.allTools.filter { spec ->
            val group = classifyToolGroup(spec)
            val matchesGroup = when (selectedFilter) {
                ToolsFilterGroup.ALL -> true
                ToolsFilterGroup.PRIVACY_SHIELD -> false
                else -> group == selectedFilter
            }
            val matchesQuery = q.isBlank() ||
                spec.name.lowercase().contains(q) ||
                spec.description.lowercase().contains(q) ||
                spec.requiredPermission.lowercase().contains(q)
            matchesGroup && matchesQuery
        }
        val order = listOf(
            ToolsFilterGroup.PERCEPTION,
            ToolsFilterGroup.TOUCH_GESTURES,
            ToolsFilterGroup.NAVIGATION,
            ToolsFilterGroup.SYSTEM_MEDIA,
            ToolsFilterGroup.NOTIFICATIONS
        )
        order.mapNotNull { group ->
            val list = matched.filter { classifyToolGroup(it) == group }
            if (list.isEmpty()) null else group to list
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Compact Header + Bulk Actions Menu
            item(key = "tools_header", contentType = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Tools & ACL",
                            style = MaterialTheme.typography.headlineSmall,
                            color = palette.primaryText
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "$enabledCount/${McpToolCatalog.allTools.size} ACTIVE • $hitlCount HITL LOCKED",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                letterSpacing = 0.7.sp
                            ),
                            color = palette.mutedText
                        )
                    }

                    Box {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.groupedSurface)
                                .border(1.dp, palette.hairline, RoundedCornerShape(12.dp))
                                .clickable { bulkMenuExpanded = true }
                                .testTag("tools_bulk_menu_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Bulk tool actions",
                                tint = palette.primaryText,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = bulkMenuExpanded,
                            onDismissRequest = { bulkMenuExpanded = false },
                            modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                        ) {
                            DropdownMenuItem(
                                text = { Text("Require HITL on Mutating Tools", color = palette.primaryText) },
                                leadingIcon = {
                                    Icon(Icons.Default.Shield, contentDescription = null, tint = palette.amber)
                                },
                                onClick = {
                                    bulkMenuExpanded = false
                                    onRequireHitlOnMutating()
                                    Toast.makeText(context, "HITL enabled on all mutating tools", Toast.LENGTH_SHORT).show()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Reset Defaults", color = palette.primaryText) },
                                leadingIcon = {
                                    Icon(Icons.Default.RestartAlt, contentDescription = null, tint = palette.primaryText)
                                },
                                onClick = {
                                    bulkMenuExpanded = false
                                    onResetToolDefaults()
                                    Toast.makeText(context, "Tool policies reset to defaults", Toast.LENGTH_SHORT).show()
                                }
                            )
                        }
                    }
                }
            }

            // Sticky Search Bar + Horizontal Category Filter Chips
            stickyHeader(key = "tools_sticky_controls") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.96f))
                        .padding(top = 4.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search ${McpToolCatalog.allTools.size} tools or packages...") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search", modifier = Modifier.size(18.dp)) },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "Clear search", modifier = Modifier.size(16.dp))
                                }
                            }
                        } else {
                            null
                        },
                        singleLine = true,
                        colors = liquidTextFieldColors(),
                        shape = RoundedCornerShape(13.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tools_search_input")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ToolsFilterGroup.entries.forEach { group ->
                            val isPrivacy = group == ToolsFilterGroup.PRIVACY_SHIELD
                            DeckFilterChip(
                                label = group.label,
                                selected = selectedFilter == group,
                                onClick = { selectedFilter = group },
                                activeContainer = if (isPrivacy) palette.amber else palette.invertedSurface,
                                activeContent = if (isPrivacy) Color(0xFF09090B) else palette.invertedText,
                                modifier = Modifier.testTag("filter_${group.name.lowercase()}")
                            )
                        }
                    }
                }
            }

            if (selectedFilter == ToolsFilterGroup.PRIVACY_SHIELD) {
                item(key = "shield_header", contentType = "shield_header") {
                    DeckSectionLabel(
                        title = "Sensitive App Privacy Shield",
                        subtitle = "Blocks screenshots, UI trees & typing whenever a protected app is foregrounded",
                        trailing = {
                            Button(
                                onClick = { showAddPackageDialog = true },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.invertedSurface,
                                    contentColor = palette.invertedText
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("add_blocked_package_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add")
                            }
                        }
                    )
                }

                item(key = "shield_list", contentType = "shield_list") {
                    DeckGroupedList {
                        filteredPackages.forEachIndexed { idx, pkg ->
                            if (idx > 0) DeckHairlineDivider(insetStart = 48.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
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
                                    Text(
                                        text = pkg.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = pkg.packageName,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.5.sp
                                        ),
                                        color = palette.mutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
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
                }
            } else if (filteredToolsByGroup.isEmpty()) {
                item(key = "tools_empty", contentType = "empty") {
                    DeckGroupedList {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "No matching tools",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.primaryText
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Try clearing your search filter.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                        }
                    }
                }
            } else {
                filteredToolsByGroup.forEach { (group, specs) ->
                    item(key = "group_${group.name}", contentType = "tool_group") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            DeckSectionLabel(
                                title = group.label,
                                trailing = {
                                    Text(
                                        text = "${specs.size}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.sp
                                        ),
                                        color = palette.mutedText
                                    )
                                }
                            )

                            DeckGroupedList {
                                specs.forEachIndexed { idx, spec ->
                                    if (idx > 0) DeckHairlineDivider(insetStart = 14.dp)
                                    val policy = policyByName[spec.name]
                                    val isEnabled = policy?.enabled ?: spec.defaultEnabled
                                    val requiresHitl = policy?.requiresHitl ?: spec.defaultRequiresHitl
                                    CompactToolAclRow(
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
                }
            }
        }
    }

    testingSpec?.let { spec ->
        ToolPlaygroundSheet(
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
private fun CompactToolAclRow(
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp)
            .testTag("tool_card_${spec.name}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = spec.name,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        ),
                        color = if (enabled) palette.primaryText else palette.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = spec.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText,
                    maxLines = if (expanded) 8 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Compact HITL Lock Chip
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (requiresHitl) palette.amber.copy(alpha = if (palette.isDark) 0.18f else 0.14f)
                        else Color.Transparent
                    )
                    .border(
                        width = 1.dp,
                        color = if (requiresHitl) palette.amber.copy(alpha = 0.55f) else palette.hairline,
                        shape = RoundedCornerShape(9.dp)
                    )
                    .clickable { onToggleHitl(!requiresHitl) }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("tool_hitl_${spec.name}"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (requiresHitl) Icons.Default.Lock else Icons.Default.LockOpen,
                    contentDescription = if (requiresHitl) "HITL approval required" else "HITL approval off",
                    tint = if (requiresHitl) palette.amber else palette.mutedText,
                    modifier = Modifier.size(15.dp)
                )
            }

            // Quick Playground Play Icon
            IconButton(
                onClick = onOpenTestSheet,
                modifier = Modifier.testTag("test_tool_${spec.name}")
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Test ${spec.name} in Playground",
                    tint = palette.activeCyan,
                    modifier = Modifier.size(20.dp)
                )
            }

            // Enable Toggle Switch
            Switch(
                checked = enabled,
                onCheckedChange = onToggleEnabled,
                colors = liquidSwitchColors(palette.emerald),
                modifier = Modifier.testTag("tool_enable_${spec.name}")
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
                    .padding(top = 10.dp, end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "JSON INPUT SCHEMA",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp
                        ),
                        color = palette.mutedText
                    )
                    Text(
                        text = "PERM: ${spec.requiredPermission.uppercase()}",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 9.5.sp
                        ),
                        color = palette.mutedText
                    )
                }
                Text(
                    text = schemaPretty,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp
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
