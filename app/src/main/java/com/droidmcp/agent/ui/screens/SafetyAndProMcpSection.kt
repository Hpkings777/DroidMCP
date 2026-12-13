package com.droidmcp.agent.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.TokenScope
import com.droidmcp.agent.ui.theme.DeckGroupedList
import com.droidmcp.agent.ui.theme.DeckHairlineDivider
import com.droidmcp.agent.ui.theme.DeckSectionLabel
import com.droidmcp.agent.ui.theme.DeckSegmentedControl
import com.droidmcp.agent.ui.theme.StatusBadgePill
import com.droidmcp.agent.ui.theme.liquidSwitchColors
import com.droidmcp.agent.ui.theme.liquidTextFieldColors
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SafetyAndProMcpSection(
    config: AgentConfig,
    endpointBase: String,
    onTriggerPanicStop: () -> Unit,
    onToggleShakePanicStop: (Boolean) -> Unit,
    onToggleAutoMaskSensitiveData: (Boolean) -> Unit,
    onAddHitlKeyword: (String) -> Unit,
    onRemoveHitlKeyword: (String) -> Unit,
    onResetHitlKeywords: () -> Unit,
    onCreateScopedToken: (String, TokenScope) -> Unit,
    onRevokeScopedToken: (String) -> Unit,
    onToggleLiveBrowserMirror: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current

    var keywordDraft by remember { mutableStateOf("") }
    var showCreateTokenDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DeckSectionLabel(
            title = "Safety, Privacy & Pro MCP",
            subtitle = "Instant kill switch, sensitive-data redaction, scoped tokens & live browser mirror"
        )

        DeckGroupedList {
            // 1. Instant Emergency PANIC STOP ALL (<50ms)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        onTriggerPanicStop()
                        Toast.makeText(
                            context,
                            "PANIC STOP: Halted all active tools, Voice Control & tunnels",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.signalRed,
                        contentColor = if (palette.signalRed.luminance() > 0.5f) Color(0xFF09090B) else Color(0xFFFFFFFF)
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("panic_stop_all_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Emergency,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "PANIC STOP ALL",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
                Text(
                    text = "Immediately cancels in-flight actions, denies active prompts, ends Voice Control, and closes tunnels (<50ms). Also available from the persistent notification.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText
                )
            }

            DeckHairlineDivider(insetStart = 14.dp)

            // 2. Optional Hard-Shake Emergency Kill Switch
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Vibration,
                    contentDescription = null,
                    tint = if (config.shakePanicStopEnabled) palette.signalRed else palette.mutedText,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "Hard-Shake Kill Switch",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.primaryText
                    )
                    Text(
                        text = "Vigorously shake phone twice to halt all automation instantly",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }
                Switch(
                    checked = config.shakePanicStopEnabled,
                    onCheckedChange = onToggleShakePanicStop,
                    colors = liquidSwitchColors(palette.signalRed),
                    modifier = Modifier.testTag("shake_panic_switch")
                )
            }

            DeckHairlineDivider(insetStart = 14.dp)

            // 3. Auto-Mask Sensitive Data (ON by default)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.GppGood,
                    contentDescription = null,
                    tint = if (config.autoMaskSensitiveData) palette.emerald else palette.mutedText,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "Auto-Mask Sensitive Data",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.primaryText
                    )
                    Text(
                        text = "Redacts password fields, 6-digit OTPs, payment cards & masks password boxes on screenshots",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }
                Switch(
                    checked = config.autoMaskSensitiveData,
                    onCheckedChange = onToggleAutoMaskSensitiveData,
                    colors = liquidSwitchColors(palette.emerald),
                    modifier = Modifier.testTag("auto_mask_sensitive_switch")
                )
            }

            DeckHairlineDivider(insetStart = 14.dp)

            // 4. Sensitive-Action HITL Keywords (forces HITL even in Autonomous mode)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = palette.amber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Sensitive-Action Approval Keywords",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.primaryText
                        )
                    }
                    IconButton(
                        onClick = {
                            onResetHitlKeywords()
                            Toast.makeText(context, "Reset HITL keywords to defaults", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(32.dp).testTag("reset_hitl_keywords_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.RestartAlt,
                            contentDescription = "Reset default sensitive keywords",
                            tint = palette.mutedText,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
                Text(
                    text = "Forces 1-tap Approve/Block on the Pill & Floating HUD whenever a tap or action matches these words—even in Autonomous mode.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    config.hitlSensitiveKeywords.forEach { kw ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.amber.copy(alpha = if (palette.isDark) 0.16f else 0.12f))
                                .border(1.dp, palette.amber.copy(alpha = 0.42f), RoundedCornerShape(999.dp))
                                .clickable { onRemoveHitlKeyword(kw) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                .testTag("hitl_kw_$kw")
                        ) {
                            Text(
                                text = kw,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = palette.primaryText
                            )
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Remove keyword $kw",
                                tint = palette.amber,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = keywordDraft,
                        onValueChange = { keywordDraft = it },
                        placeholder = { Text("Add keyword (e.g. confirm)") },
                        singleLine = true,
                        colors = liquidTextFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("hitl_keyword_input")
                    )
                    Button(
                        onClick = {
                            val clean = keywordDraft.trim().lowercase()
                            if (clean.isNotEmpty()) {
                                onAddHitlKeyword(clean)
                                keywordDraft = ""
                            }
                        },
                        enabled = keywordDraft.trim().isNotEmpty(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.invertedSurface,
                            contentColor = palette.invertedText
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        modifier = Modifier.testTag("add_hitl_keyword_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add keyword", modifier = Modifier.size(16.dp))
                    }
                }
            }

            DeckHairlineDivider(insetStart = 14.dp)

            // 5. Scoped Bearer Tokens (Read-Only vs. Full Control)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = null,
                            tint = palette.activeCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "Scoped Bearer Tokens",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.primaryText
                            )
                            Text(
                                text = "Issue separate Read-Only or Full Control tokens per MCP client",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                        }
                    }
                    Button(
                        onClick = { showCreateTokenDialog = true },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.invertedSurface,
                            contentColor = palette.invertedText
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("create_scoped_token_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("New")
                    }
                }

                if (config.scopedTokens.isEmpty()) {
                    Text(
                        text = "No scoped tokens yet — only the primary full-control token is active.",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText
                    )
                } else {
                    config.scopedTokens.forEach { token ->
                        val isReadOnly = token.scope == TokenScope.READ_ONLY
                        val masked = if (token.token.length > 10) {
                            "${token.token.take(6)}••••${token.token.takeLast(4)}"
                        } else {
                            "••••••"
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.codeSurface)
                                .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                                .padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp)
                                .testTag("scoped_token_${token.id}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = token.name,
                                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 12.5.sp),
                                        color = palette.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    StatusBadgePill(
                                        text = token.scope.label,
                                        color = if (isReadOnly) palette.amber else palette.emerald
                                    )
                                }
                                Text(
                                    text = masked,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp
                                    ),
                                    color = palette.mutedText
                                )
                            }
                            IconButton(
                                onClick = {
                                    copyTextToClipboard(context, "Scoped Token (${token.name})", token.token)
                                },
                                modifier = Modifier.testTag("copy_scoped_token_${token.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copy token ${token.name}",
                                    tint = palette.primaryText,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    onRevokeScopedToken(token.id)
                                    Toast.makeText(context, "Revoked token '${token.name}'", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.testTag("revoke_scoped_token_${token.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Revoke token ${token.name}",
                                    tint = palette.signalRed,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }

            DeckHairlineDivider(insetStart = 14.dp)

            // 6. Opt-In Live Browser Mirror (Token-Protected, Auto-Blanks over Blocked Apps)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Cast,
                        contentDescription = null,
                        tint = if (config.liveBrowserMirrorEnabled) palette.activeCyan else palette.mutedText,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Live Browser Mirror",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.primaryText
                        )
                        Text(
                            text = "Opt-in token-protected /mirror view that auto-blanks over Blocked apps",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.mutedText
                        )
                    }
                    Switch(
                        checked = config.liveBrowserMirrorEnabled,
                        onCheckedChange = onToggleLiveBrowserMirror,
                        colors = liquidSwitchColors(palette.activeCyan),
                        modifier = Modifier.testTag("live_browser_mirror_switch")
                    )
                }

                if (config.liveBrowserMirrorEnabled) {
                    val mirrorUrl = "${endpointBase.trimEnd('/')}/mirror?token=${config.mcpBearerToken}"
                    val displayUrl = "${endpointBase.trimEnd('/')}/mirror?token=${config.mcpBearerToken.take(6)}••••"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.codeSurface)
                            .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                            .clickable { copyTextToClipboard(context, "Live Mirror URL", mirrorUrl) }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("copy_mirror_url_row"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = displayUrl,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.5.sp
                            ),
                            color = palette.activeCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy Live Browser Mirror URL",
                            tint = palette.primaryText,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }

    if (showCreateTokenDialog) {
        CreateScopedTokenDialog(
            onDismiss = { showCreateTokenDialog = false },
            onCreate = { name, scope ->
                onCreateScopedToken(name, scope)
                showCreateTokenDialog = false
                Toast.makeText(context, "Created ${scope.label} token '$name'", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@Composable
private fun CreateScopedTokenDialog(
    onDismiss: () -> Unit,
    onCreate: (String, TokenScope) -> Unit
) {
    val palette = LocalLiquidGlass.current
    var name by remember { mutableStateOf("") }
    var selectedScope by remember { mutableStateOf(TokenScope.READ_ONLY) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = palette.primaryText,
        textContentColor = palette.primaryText,
        title = { Text("Create Scoped Token", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Client Label") },
                    placeholder = { Text("e.g. Claude Observer") },
                    singleLine = true,
                    colors = liquidTextFieldColors(),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().testTag("scoped_token_name_input")
                )
                Text(
                    text = "Permission Scope",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.mutedText
                )
                DeckSegmentedControl(
                    items = TokenScope.entries,
                    selectedItem = selectedScope,
                    labelProvider = { it.label },
                    onSelect = { selectedScope = it },
                    testTagProvider = { "scoped_token_scope_${it.name.lowercase()}" }
                )
                Text(
                    text = if (selectedScope == TokenScope.READ_ONLY) {
                        "Read-Only tokens can inspect screen text, notifications, battery & screenshots, but cannot tap, swipe, type, or launch apps."
                    } else {
                        "Full Control tokens can invoke all enabled tools subject to ACL, Privacy Matrix, and HITL policies."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.mutedText
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(name.trim().ifBlank { "Scoped Client" }, selectedScope) },
                modifier = Modifier.testTag("confirm_create_scoped_token")
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
