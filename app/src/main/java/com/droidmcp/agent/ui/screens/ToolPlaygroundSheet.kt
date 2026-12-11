package com.droidmcp.agent.ui.screens

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidmcp.agent.domain.McpToolSpec
import com.droidmcp.agent.ui.ToolTestState
import com.droidmcp.agent.ui.theme.StatusBadgePill
import com.droidmcp.agent.ui.theme.liquidTextFieldColors
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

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
fun ToolPlaygroundSheet(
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
