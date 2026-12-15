package com.notebringer.app.ui.editor.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.notebringer.app.data.ink.Bounds2D
import com.notebringer.app.data.ink.InkBrushFactory
import com.notebringer.app.data.ink.Point2D
import kotlin.math.roundToInt

enum class LassoResizeCorner {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT
}

/**
 * Renders the live dashed Lasso polygon path, active selection bounding box + corner resize
 * handles, and the floating Recolor / Duplicate / Delete action bar above the selection.
 */
@Composable
fun LassoOverlay(
    activePolygonScreenPx: List<Offset>,
    selectionPageMetric: PageLayoutMetric?,
    selectionBoundsPt: Bounds2D?,
    scalePxPerPt: Float,
    viewportWidthPx: Float,
    selectedCount: Int,
    onRecolor: (Int) -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onActionBarBoundsChanged: (androidx.compose.ui.geometry.Rect?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val handleFill = MaterialTheme.colorScheme.surface
    val density = LocalDensity.current
    var showRecolorStrip by remember(selectionBoundsPt, selectedCount) { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { onActionBarBoundsChanged(null) }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)

            if (activePolygonScreenPx.size >= 2) {
                val polyPath = Path().apply {
                    moveTo(activePolygonScreenPx.first().x, activePolygonScreenPx.first().y)
                    for (i in 1 until activePolygonScreenPx.size) {
                        lineTo(activePolygonScreenPx[i].x, activePolygonScreenPx[i].y)
                    }
                    close()
                }
                drawPath(
                    path = polyPath,
                    color = primaryColor.copy(alpha = 0.08f)
                )
                drawPath(
                    path = polyPath,
                    color = primaryColor,
                    style = Stroke(width = 2.5f, pathEffect = dashEffect)
                )
            }

            if (selectionPageMetric != null && selectionBoundsPt != null && selectedCount > 0) {
                val leftPx = selectionPageMetric.originXPx + selectionBoundsPt.left * scalePxPerPt
                val topPx = selectionPageMetric.originYPx + selectionBoundsPt.top * scalePxPerPt
                val widthPx = selectionBoundsPt.width * scalePxPerPt
                val heightPx = selectionBoundsPt.height * scalePxPerPt

                drawRect(
                    color = primaryColor,
                    topLeft = Offset(leftPx, topPx),
                    size = Size(widthPx, heightPx),
                    style = Stroke(width = 2.2f, pathEffect = dashEffect)
                )

                val handleRadius = with(density) { 6.dp.toPx() }
                val corners = listOf(
                    Offset(leftPx, topPx),
                    Offset(leftPx + widthPx, topPx),
                    Offset(leftPx, topPx + heightPx),
                    Offset(leftPx + widthPx, topPx + heightPx)
                )
                for (corner in corners) {
                    drawCircle(
                        color = handleFill,
                        radius = handleRadius,
                        center = corner
                    )
                    drawCircle(
                        color = primaryColor,
                        radius = handleRadius,
                        center = corner,
                        style = Stroke(width = 2.5f)
                    )
                }
            }
        }

        if (selectionPageMetric != null && selectionBoundsPt != null && selectedCount > 0) {
            val leftPx = selectionPageMetric.originXPx + selectionBoundsPt.left * scalePxPerPt
            val topPx = selectionPageMetric.originYPx + selectionBoundsPt.top * scalePxPerPt
            val bottomPx = selectionPageMetric.originYPx + selectionBoundsPt.bottom * scalePxPerPt

            val estimatedBarWidthPx = with(density) { 216.dp.toPx() }
            val barOffsetX = leftPx
                .coerceIn(12f, (viewportWidthPx - estimatedBarWidthPx - 12f).coerceAtLeast(12f))
                .roundToInt()
            val barOffsetY = if (topPx > with(density) { 64.dp.toPx() }) {
                (topPx - with(density) { if (showRecolorStrip) 96.dp.toPx() else 50.dp.toPx() })
                    .coerceAtLeast(8f)
                    .roundToInt()
            } else {
                (bottomPx + with(density) { 10.dp.toPx() }).roundToInt()
            }

            Surface(
                modifier = Modifier
                    .offset { IntOffset(barOffsetX, barOffsetY) }
                    .zIndex(10f)
                    .onGloballyPositioned { onActionBarBoundsChanged(it.boundsInRoot()) },
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                tonalElevation = 6.dp,
                shadowElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (showRecolorStrip) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            InkBrushFactory.CuratedSwatches.take(8).forEach { swatch ->
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color(swatch))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                        .clickable {
                                            showRecolorStrip = false
                                            onRecolor(swatch)
                                        }
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "$selectedCount",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                        IconButton(
                            onClick = { showRecolorStrip = !showRecolorStrip },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Outlined.Palette, contentDescription = "Recolor strokes")
                        }
                        IconButton(
                            onClick = {
                                showRecolorStrip = false
                                onDuplicate()
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = "Duplicate strokes")
                        }
                        IconButton(
                            onClick = {
                                showRecolorStrip = false
                                onDelete()
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete strokes")
                        }
                    }
                }
            }
        }
    }
}

object LassoHitTester {
    fun hitCornerHandle(
        tapViewportPx: Offset,
        metric: PageLayoutMetric,
        boundsPt: Bounds2D,
        scalePxPerPt: Float,
        hitRadiusPx: Float
    ): LassoResizeCorner? {
        val left = metric.originXPx + boundsPt.left * scalePxPerPt
        val top = metric.originYPx + boundsPt.top * scalePxPerPt
        val right = metric.originXPx + boundsPt.right * scalePxPerPt
        val bottom = metric.originYPx + boundsPt.bottom * scalePxPerPt

        val candidates = listOf(
            LassoResizeCorner.TOP_LEFT to Offset(left, top),
            LassoResizeCorner.TOP_RIGHT to Offset(right, top),
            LassoResizeCorner.BOTTOM_LEFT to Offset(left, bottom),
            LassoResizeCorner.BOTTOM_RIGHT to Offset(right, bottom)
        )
        return candidates.minByOrNull { (_, c) ->
            kotlin.math.hypot(tapViewportPx.x - c.x, tapViewportPx.y - c.y)
        }?.takeIf { (_, c) ->
            kotlin.math.hypot(tapViewportPx.x - c.x, tapViewportPx.y - c.y) <= hitRadiusPx
        }?.first
    }

    fun isInsideBounds(
        pt: Point2D,
        boundsPt: Bounds2D,
        marginPt: Float = 8f
    ): Boolean = pt.x in (boundsPt.left - marginPt)..(boundsPt.right + marginPt) &&
        pt.y in (boundsPt.top - marginPt)..(boundsPt.bottom + marginPt)
}
