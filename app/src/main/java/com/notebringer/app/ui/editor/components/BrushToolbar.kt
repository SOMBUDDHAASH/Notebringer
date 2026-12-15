package com.notebringer.app.ui.editor.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.ink.ActiveToolMode
import com.notebringer.app.data.ink.EraserMode
import com.notebringer.app.data.ink.InkToolType

@Composable
fun BrushToolbar(
    activeToolMode: ActiveToolMode,
    activeInkTool: InkToolType,
    activeColorArgb: Int,
    activeSizePt: Float,
    activeEraserMode: EraserMode,
    isCollapsed: Boolean,
    onSelectInkTool: (InkToolType) -> Unit,
    onOpenBrushSettings: () -> Unit,
    onSelectEraser: () -> Unit,
    onToggleEraserMode: () -> Unit,
    onSelectLasso: () -> Unit = {},
    onSelectInteract: () -> Unit,
    onPasteFromAi: () -> Unit,
    onAddTextBox: () -> Unit,
    onInsertImage: () -> Unit = {},
    onSaveFavorite: () -> Unit,
    onToggleCollapsed: () -> Unit,
    onDrag: (Float, Float) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 4.dp
    ) {
        if (isCollapsed) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color(activeColorArgb))
                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                )
                Text(
                    text = when (activeToolMode) {
                        ActiveToolMode.ERASER -> activeEraserMode.displayName
                        ActiveToolMode.LASSO -> "Lasso"
                        ActiveToolMode.INTERACT -> "Interact"
                        ActiveToolMode.BRUSH -> "${activeInkTool.displayName} ${activeSizePt.toInt()}pt"
                    },
                    style = MaterialTheme.typography.labelMedium
                )
                IconButton(
                    onClick = {},
                    modifier = Modifier.size(30.dp).pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount.x, dragAmount.y)
                        }
                    }
                ) {
                    Icon(Icons.Rounded.DragHandle, contentDescription = "Move toolbar")
                }
                IconButton(onClick = onToggleCollapsed, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Expand toolbar")
                }
            }
        } else {
            BoxWithConstraints {
                val compact = maxWidth < 420.dp
                val hPad = if (compact) 6.dp else 10.dp
                val spacing = if (compact) 3.dp else 6.dp
                val btnPadding = if (compact) 6.dp else 8.dp

                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = hPad, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing)
                ) {
                    IconButton(
                        onClick = {},
                        modifier = Modifier.size(32.dp).pointerInput(Unit) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                onDrag(dragAmount.x, dragAmount.y)
                            }
                        }
                    ) {
                        Icon(Icons.Rounded.DragHandle, contentDescription = "Move toolbar")
                    }
                    InkToolType.entries.forEach { tool ->
                        val selected = activeToolMode == ActiveToolMode.BRUSH && activeInkTool == tool
                        ToolIconButton(
                            painter = inkToolPainter(tool),
                            label = tool.displayName,
                            selected = selected,
                            horizontalPadding = btnPadding,
                            onClick = {
                                if (selected) onOpenBrushSettings() else onSelectInkTool(tool)
                            }
                        )
                    }

                    // Active color + size popover button
                    Box(
                        modifier = Modifier
                            .size(if (compact) 32.dp else 36.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .clickable(onClick = onOpenBrushSettings),
                        contentAlignment = Alignment.Center
                    ) {
                        val dotSize = (6f + (activeSizePt / 24f) * 16f).dp
                        Box(
                            modifier = Modifier
                                .size(dotSize)
                                .clip(CircleShape)
                                .background(Color(activeColorArgb))
                                .border(1.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        )
                    }

                    // Eraser button + quick mode toggle badge when selected
                    val eraserSelected = activeToolMode == ActiveToolMode.ERASER
                    ToolIconButton(
                        painter = eraserPainter(activeEraserMode),
                        label = if (eraserSelected) {
                            if (activeEraserMode == EraserMode.WHOLE_STROKE) "Stroke" else "Area"
                        } else {
                            "Eraser"
                        },
                        selected = eraserSelected,
                        horizontalPadding = btnPadding,
                        onClick = {
                            if (eraserSelected) onToggleEraserMode() else onSelectEraser()
                        }
                    )

                    ToolIconButton(
                        painter = lassoPainter(),
                        label = "Lasso",
                        selected = activeToolMode == ActiveToolMode.LASSO,
                        horizontalPadding = btnPadding,
                        onClick = onSelectLasso
                    )

                    ToolIconButton(
                        painter = rememberVectorPainter(Icons.Rounded.TouchApp),
                        label = "Interact",
                        selected = activeToolMode == ActiveToolMode.INTERACT,
                        horizontalPadding = btnPadding,
                        onClick = onSelectInteract
                    )

                    ToolIconButton(
                        painter = aiPastePainter(),
                        label = "Paste AI",
                        selected = false,
                        horizontalPadding = btnPadding,
                        onClick = onPasteFromAi
                    )

                    ToolIconButton(
                        painter = rememberVectorPainter(Icons.Rounded.Title),
                        label = "Text",
                        selected = false,
                        horizontalPadding = btnPadding,
                        onClick = onAddTextBox
                    )

                    ToolIconButton(
                        painter = rememberVectorPainter(Icons.Rounded.Image),
                        label = "Image",
                        selected = false,
                        horizontalPadding = btnPadding,
                        onClick = onInsertImage
                    )

                    Spacer(modifier = Modifier.width(2.dp))

                    IconButton(
                        onClick = onSaveFavorite,
                        modifier = Modifier.size(if (compact) 32.dp else 36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BookmarkAdd,
                            contentDescription = "Add current brush to favorites",
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = onToggleCollapsed,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = "Collapse toolbar",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolIconButton(
    painter: Painter,
    label: String,
    selected: Boolean,
    horizontalPadding: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            Color.Transparent
        }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                painter = painter,
                contentDescription = label,
                tint = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}
