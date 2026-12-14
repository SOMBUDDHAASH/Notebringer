package com.notebringer.app.ui.editor.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import com.notebringer.app.R
import com.notebringer.app.data.ink.EraserMode
import com.notebringer.app.data.ink.InkToolType

@Composable
fun inkToolPainter(tool: InkToolType): Painter = when (tool) {
    InkToolType.PEN -> rememberVectorPainter(Icons.Rounded.Edit)
    InkToolType.FOUNTAIN_PEN -> painterResource(R.drawable.ic_tool_fountain_pen)
    InkToolType.HIGHLIGHTER -> painterResource(R.drawable.ic_tool_highlighter)
    InkToolType.MARKER -> rememberVectorPainter(Icons.Rounded.Brush)
}

@Composable
fun eraserPainter(mode: EraserMode): Painter = when (mode) {
    EraserMode.WHOLE_STROKE -> painterResource(R.drawable.ic_tool_eraser_stroke)
    EraserMode.PARTIAL_AREA -> painterResource(R.drawable.ic_tool_eraser_area)
}

@Composable
fun lassoPainter(): Painter = painterResource(R.drawable.ic_tool_lasso)

@Composable
fun aiPastePainter(): Painter = painterResource(R.drawable.ic_tool_ai_paste)

@Composable
fun stylusOnlyPainter(enabled: Boolean): Painter = if (enabled) {
    painterResource(R.drawable.ic_tool_stylus_only)
} else {
    rememberVectorPainter(Icons.Rounded.PanTool)
}
