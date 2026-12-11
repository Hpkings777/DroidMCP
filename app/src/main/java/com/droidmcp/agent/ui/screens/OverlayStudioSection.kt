package com.droidmcp.agent.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import com.droidmcp.agent.domain.AgentConfig
import com.droidmcp.agent.domain.PillAnchorPosition
import com.droidmcp.agent.ui.theme.DeckGroupedList
import com.droidmcp.agent.ui.theme.DeckHairlineDivider
import com.droidmcp.agent.ui.theme.DeckSectionLabel
import com.droidmcp.agent.ui.theme.DeckSegmentedControl
import com.droidmcp.agent.ui.theme.liquidSwitchColors
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalLiquidGlass

@Composable
fun OverlayStudioSection(
    config: AgentConfig,
    onToggleActionVisualFx: (Boolean) -> Unit,
    onUpdatePillPosition: (PillAnchorPosition, Int) -> Unit,
    onPreviewFx: (String) -> Unit,
    onPreviewPillState: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalLiquidGlass.current

    val orderedAnchors = remember {
        listOf(
            PillAnchorPosition.TOP_LEFT,
            PillAnchorPosition.TOP_CENTER,
            PillAnchorPosition.TOP_RIGHT
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DeckSectionLabel(
            title = "Overlay & Visual FX Studio",
            subtitle = "Non-touchable hardware optical feedback & compact status pill"
        )

        DeckGroupedList {
            // Row 1: Action Visual FX Master Toggle (cleanly detaches overlay when OFF)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Action Visual FX",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.primaryText
                    )
                    Text(
                        text = "Optical tap ripples, swipe comets, AGSL scan aura & post-capture shutter",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }
                Switch(
                    checked = config.actionVisualFxEnabled,
                    onCheckedChange = onToggleActionVisualFx,
                    colors = liquidSwitchColors(palette.activeCyan),
                    modifier = Modifier.testTag("action_visual_fx_switch")
                )
            }

            DeckHairlineDivider(insetStart = 14.dp)

            // Row 2: Pill Anchor & Y-Offset with Mini Live Placement Preview
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Agent Pill Anchor",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.primaryText
                    )
                    Text(
                        text = "${config.pillAnchorPosition.label.uppercase()} • +${config.pillOffsetYDp}dp",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = palette.mutedText
                    )
                }

                // Mini status-bar + pill placement preview schematic
                val previewAlignment = when (config.pillAnchorPosition) {
                    PillAnchorPosition.TOP_LEFT -> Alignment.TopStart
                    PillAnchorPosition.TOP_RIGHT -> Alignment.TopEnd
                    PillAnchorPosition.TOP_CENTER -> Alignment.TopCenter
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.codeSurface)
                        .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    // Simulated status bar line
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .align(Alignment.TopCenter)
                            .padding(top = 0.dp)
                            .background(palette.hairline)
                    )
                    val previewTopPad = (2 + (config.pillOffsetYDp / 48f) * 14f).dp
                    Row(
                        modifier = Modifier
                            .align(previewAlignment)
                            .padding(top = previewTopPad)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF050507))
                            .border(1.dp, palette.activeCyan.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(palette.emerald)
                        )
                        Text(
                            text = "AGENT PILL",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = Color.White
                        )
                    }
                }

                DeckSegmentedControl(
                    items = orderedAnchors,
                    selectedItem = config.pillAnchorPosition,
                    labelProvider = { it.label },
                    onSelect = { pos -> onUpdatePillPosition(pos, config.pillOffsetYDp) },
                    testTagProvider = { "pill_anchor_${it.name.lowercase()}" }
                )

                Slider(
                    value = config.pillOffsetYDp.toFloat(),
                    onValueChange = { raw ->
                        val snapped = ((raw / 4f).toInt() * 4).coerceIn(0, 48)
                        if (snapped != config.pillOffsetYDp) {
                            onUpdatePillPosition(config.pillAnchorPosition, snapped)
                        }
                    },
                    valueRange = 0f..48f,
                    steps = 11,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.invertedSurface,
                        activeTrackColor = palette.invertedSurface,
                        inactiveTrackColor = palette.hairline
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pill_offset_y_slider")
                )
            }

            DeckHairlineDivider(insetStart = 14.dp)

            // Row 3: Compact Preview FX & Pill Test Chips
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "LIVE PREVIEW TRIGGERS",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        letterSpacing = 0.8.sp
                    ),
                    color = palette.mutedText
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "tap" to "Tap",
                        "swipe" to "Swipe",
                        "scan" to "Scan",
                        "shutter" to "Shutter"
                    ).forEach { (key, label) ->
                        StudioPreviewChip(
                            label = label,
                            onClick = {
                                if (!config.actionVisualFxEnabled) {
                                    Toast.makeText(
                                        context,
                                        "Enable Action Visual FX above to preview",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    onPreviewFx(key)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("preview_fx_$key")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "exec" to "Exec",
                        "done" to "Done",
                        "error" to "Error",
                        "hitl" to "HITL"
                    ).forEach { (key, label) ->
                        StudioPreviewChip(
                            label = label,
                            onClick = { onPreviewPillState(key) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("preview_pill_$key")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioPreviewChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalLiquidGlass.current
    val shape = remember { RoundedCornerShape(10.dp) }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(palette.codeSurface)
            .border(1.dp, palette.hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp
            ),
            color = palette.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
