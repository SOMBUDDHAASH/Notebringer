package com.notebringer.app.ui.editor.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.ink.ActiveToolMode
import com.notebringer.app.data.ink.BrushPreset
import com.notebringer.app.data.ink.EraserMode
import com.notebringer.app.data.ink.InkBrushFactory
import com.notebringer.app.data.ink.InkToolType
import kotlin.math.roundToInt

/**
 * Compact floating stylus side-button quick palette anchored near pointer coordinates and clamped
 * strictly inside the viewport bounds. Dismisses automatically on outside tap or item selection.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StylusQuickPalette(
    anchorViewportPx: Offset,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    activeToolMode: ActiveToolMode,
    activeInkTool: InkToolType,
    activeColorArgb: Int,
    activeSizePt: Float,
    activeEraserMode: EraserMode = EraserMode.WHOLE_STROKE,
    presets: List<BrushPreset>,
    canUndo: Boolean,
    canRedo: Boolean,
    onSelectInkTool: (InkToolType) -> Unit,
    onSelectEraser: () -> Unit,
    onSelectLasso: () -> Unit,
    onSelectInteract: () -> Unit,
    onSelectColor: (Int) -> Unit,
    onSelectSizePt: (Float) -> Unit,
    onApplyPreset: (BrushPreset) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val paletteWidthPx = with(density) { 292.dp.toPx() }
    val paletteHeightPx = with(density) { 270.dp.toPx() }
    val marginPx = with(density) { 12.dp.toPx() }

    val x = (anchorViewportPx.x - paletteWidthPx * 0.5f)
        .coerceIn(marginPx, (viewportWidthPx - paletteWidthPx - marginPx).coerceAtLeast(marginPx))
        .roundToInt()
    val y = (anchorViewportPx.y - paletteHeightPx - marginPx)
        .let { aboveY ->
            if (aboveY >= marginPx) {
                aboveY
            } else {
                (anchorViewportPx.y + marginPx * 2f)
                    .coerceIn(marginPx, (viewportHeightPx - paletteHeightPx - marginPx).coerceAtLeast(marginPx))
            }
        }
        .roundToInt()

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onDismiss() })
            }
    ) {
        Surface(
            modifier = Modifier
                .offset { IntOffset(x, y) }
                .widthIn(min = 260.dp, max = 300.dp)
                .pointerInput(Unit) {
                    // Consume taps inside the card so outside scrim doesn't dismiss unexpectedly
                    detectTapGestures(onTap = { })
                },
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp,
            shadowElevation = 8.dp
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.widthIn(min = 248.dp)
                ) {
                    Text(
                        text = "Quick Stylus Tools",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Row {
                        IconButton(
                            onClick = { onUndo() },
                            enabled = canUndo,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
                        }
                        IconButton(
                            onClick = { onRedo() },
                            enabled = canRedo,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo")
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    InkToolType.entries.forEach { tool ->
                        QuickToolButton(
                            painter = inkToolPainter(tool),
                            label = if (tool == InkToolType.HIGHLIGHTER) "Highlight" else tool.displayName.substringBefore(' '),
                            selected = activeToolMode == ActiveToolMode.BRUSH && activeInkTool == tool,
                            onClick = { onSelectInkTool(tool); onDismiss() }
                        )
                    }
                    QuickToolButton(
                        painter = eraserPainter(activeEraserMode),
                        label = "Erase",
                        selected = activeToolMode == ActiveToolMode.ERASER,
                        onClick = { onSelectEraser(); onDismiss() }
                    )
                    QuickToolButton(
                        painter = lassoPainter(),
                        label = "Lasso",
                        selected = activeToolMode == ActiveToolMode.LASSO,
                        onClick = { onSelectLasso(); onDismiss() }
                    )
                    QuickToolButton(
                        painter = rememberVectorPainter(Icons.Rounded.TouchApp),
                        label = "Interact",
                        selected = activeToolMode == ActiveToolMode.INTERACT,
                        onClick = { onSelectInteract(); onDismiss() }
                    )
                }

                HorizontalDivider()

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InkBrushFactory.CuratedSwatches.take(6).forEach { swatch ->
                        val selected = swatch == activeColorArgb
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(swatch))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape
                                )
                                .clickable {
                                    onSelectColor(swatch)
                                    onDismiss()
                                }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Fine" to 1.75f, "Medium" to 3.5f, "Bold" to 8.0f).forEach { (label, pt) ->
                        FilterChip(
                            selected = kotlin.math.abs(activeSizePt - pt) < 0.6f,
                            onClick = {
                                onSelectSizePt(pt)
                                onDismiss()
                            },
                            label = { Text(label) }
                        )
                    }
                }

                if (presets.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        presets.take(4).forEach { preset ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    onApplyPreset(preset)
                                    onDismiss()
                                },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(Color(preset.colorArgb))
                                    )
                                },
                                label = { Text(preset.label) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickToolButton(
    painter: Painter,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        leadingIcon = {
            Icon(painter = painter, contentDescription = label, modifier = Modifier.size(16.dp))
        },
        label = { Text(label) }
    )
}
