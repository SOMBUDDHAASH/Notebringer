package com.notebringer.app.ui.editor.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.ink.ActiveToolMode
import com.notebringer.app.data.ink.EraserMode
import com.notebringer.app.data.ink.InkBrushFactory
import com.notebringer.app.data.ink.InkToolType
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrushSettingsPopover(
    activeToolMode: ActiveToolMode,
    activeInkTool: InkToolType,
    colorArgb: Int,
    sizePt: Float,
    opacity: Float,
    eraserMode: EraserMode,
    eraserRadiusPt: Float,
    onSizeChange: (Float) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onColorChange: (Int) -> Unit,
    onEraserModeChange: (EraserMode) -> Unit,
    onEraserRadiusChange: (Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showCustomPicker by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.widthIn(min = 280.dp, max = 360.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (activeToolMode == ActiveToolMode.ERASER) {
                Text("Eraser Settings", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EraserMode.entries.forEach { mode ->
                        FilterChip(
                            selected = eraserMode == mode,
                            onClick = { onEraserModeChange(mode) },
                            label = { Text(mode.displayName) }
                        )
                    }
                }
                Text(
                    text = "Eraser Radius: ${eraserRadiusPt.roundToInt()} pt",
                    style = MaterialTheme.typography.labelMedium
                )
                Slider(
                    value = eraserRadiusPt,
                    onValueChange = onEraserRadiusChange,
                    valueRange = 4f..36f
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${activeInkTool.displayName} Settings",
                        style = MaterialTheme.typography.titleMedium
                    )
                    // Live stroke thickness + opacity preview dot
                    val previewDp = (6f + (sizePt / InkBrushFactory.MAX_BRUSH_SIZE_PT) * 20f).dp
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(previewDp)
                                .clip(CircleShape)
                                .background(Color(colorArgb).copy(alpha = opacity))
                        )
                    }
                }

                Column {
                    Text(
                        text = "Thickness: ${String.format("%.1f", sizePt)} pt",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = sizePt,
                        onValueChange = onSizeChange,
                        valueRange = InkBrushFactory.MIN_BRUSH_SIZE_PT..InkBrushFactory.MAX_BRUSH_SIZE_PT
                    )
                }

                Column {
                    Text(
                        text = "Opacity: ${(opacity * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Slider(
                        value = opacity,
                        onValueChange = onOpacityChange,
                        valueRange = 0.1f..1.0f
                    )
                }

                Text("Color Swatches", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    InkBrushFactory.CuratedSwatches.forEach { swatchArgb ->
                        val selected = (swatchArgb and 0x00FFFFFF) == (colorArgb and 0x00FFFFFF)
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(swatchArgb))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape
                                )
                                .clickable { onColorChange(swatchArgb) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { showCustomPicker = !showCustomPicker }) {
                        Text(if (showCustomPicker) "Hide Custom Picker" else "Custom HSV / Hex")
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Done")
                    }
                }

                if (showCustomPicker) {
                    CustomHsvHexPicker(
                        colorArgb = colorArgb,
                        onColorSelected = onColorChange
                    )
                }
            }

            if (activeToolMode == ActiveToolMode.ERASER) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Done") }
                }
            }
        }
    }
}

@Composable
private fun CustomHsvHexPicker(
    colorArgb: Int,
    onColorSelected: (Int) -> Unit
) {
    val hsvInit = remember(colorArgb) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(colorArgb, it) }
    }
    var hue by remember(colorArgb) { mutableFloatStateOf(hsvInit[0]) }
    var sat by remember(colorArgb) { mutableFloatStateOf(hsvInit[1]) }
    var value by remember(colorArgb) { mutableFloatStateOf(hsvInit[2]) }
    var hexInput by remember(colorArgb) {
        mutableStateOf(String.format("#%06X", 0xFFFFFF and colorArgb))
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Hue (${hue.roundToInt()}°)", style = MaterialTheme.typography.labelSmall)
        Slider(
            value = hue,
            onValueChange = {
                hue = it
                onColorSelected(Color.hsv(hue, sat, value).toArgb())
            },
            valueRange = 0f..360f
        )
        Text("Saturation (${(sat * 100).roundToInt()}%)", style = MaterialTheme.typography.labelSmall)
        Slider(
            value = sat,
            onValueChange = {
                sat = it
                onColorSelected(Color.hsv(hue, sat, value).toArgb())
            },
            valueRange = 0f..1f
        )
        Text("Brightness (${(value * 100).roundToInt()}%)", style = MaterialTheme.typography.labelSmall)
        Slider(
            value = value,
            onValueChange = {
                value = it
                onColorSelected(Color.hsv(hue, sat, value).toArgb())
            },
            valueRange = 0f..1f
        )
        Spacer(modifier = Modifier.height(2.dp))
        OutlinedTextField(
            value = hexInput,
            onValueChange = { raw ->
                hexInput = raw
                val cleaned = raw.trim().removePrefix("#")
                if (cleaned.length == 6) {
                    cleaned.toIntOrNull(16)?.let { rgb ->
                        onColorSelected((0xFF shl 24) or rgb)
                    }
                }
            },
            label = { Text("Hex (#RRGGBB)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
