package com.notebringer.app.ui.editor.blocks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.markdown.DetectedSmartLink
import com.notebringer.app.data.markdown.MarkdownBlock
import com.notebringer.app.data.markdown.MarkdownInline
import com.notebringer.app.data.markdown.TableAlignment
import kotlin.math.max

private class TableGridLayoutHolder {
    var colWidths: IntArray = IntArray(0)
    var rowHeights: IntArray = IntArray(0)
}

@Composable
fun MarkdownTableCard(
    table: MarkdownBlock.Table,
    isDarkPaper: Boolean,
    textColor: Color,
    textColorArgb: Int,
    onOpenUrl: (String) -> Unit,
    smartLinksEnabled: Boolean = true,
    onSmartLinkClick: ((DetectedSmartLink) -> Unit)? = null,
    onOpenWikiLink: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colCount = table.headers.size
    if (colCount == 0) return

    val borderColor = if (isDarkPaper) Color(0xFF343844) else Color(0xFFCBD5E1)
    val headerBg = if (isDarkPaper) Color(0xFF1F2430) else Color(0xFFEAF0F9)
    val oddRowBg = if (isDarkPaper) Color(0xFF14171F) else Color(0xFFF8FAFC)
    val evenRowBg = Color.Transparent

    val allRows: List<List<List<MarkdownInline>>> = remember(table) {
        buildList {
            add(table.headers)
            addAll(table.rows)
        }
    }

    // Mutated once per measure pass and read during drawBehind without triggering recomposition.
    val gridHolder = remember(allRows, colCount) { TableGridLayoutHolder() }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = Color.Transparent,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            Layout(
                content = {
                    allRows.forEachIndexed { rowIndex, row ->
                        val isHeader = rowIndex == 0
                        for (colIndex in 0 until colCount) {
                            val cellInlines = row.getOrElse(colIndex) { emptyList() }
                            val alignment = table.alignments.getOrElse(colIndex) { TableAlignment.LEFT }
                            val contentAlign = when (alignment) {
                                TableAlignment.LEFT -> Alignment.CenterStart
                                TableAlignment.CENTER -> Alignment.Center
                                TableAlignment.RIGHT -> Alignment.CenterEnd
                            }
                            Box(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                contentAlignment = contentAlign
                            ) {
                                InlineMarkdownText(
                                    inlines = cellInlines,
                                    textColor = textColor,
                                    textColorArgb = textColorArgb,
                                    fontSizeSp = 13f,
                                    fontWeight = if (isHeader) FontWeight.Bold else FontWeight.Normal,
                                    onOpenUrl = onOpenUrl,
                                    smartLinksEnabled = smartLinksEnabled,
                                    onSmartLinkClick = onSmartLinkClick,
                                    onOpenWikiLink = onOpenWikiLink
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.drawBehind {
                    val cols = gridHolder.colWidths
                    val rows = gridHolder.rowHeights
                    if (cols.isEmpty() || rows.isEmpty()) return@drawBehind

                    // Row backgrounds behind cell content
                    var rowY = 0f
                    for (r in rows.indices) {
                        val bg = when {
                            r == 0 -> headerBg
                            r % 2 == 1 -> oddRowBg
                            else -> evenRowBg
                        }
                        if (bg != Color.Transparent) {
                            drawRect(
                                color = bg,
                                topLeft = Offset(0f, rowY),
                                size = Size(size.width, rows[r].toFloat())
                            )
                        }
                        rowY += rows[r]
                    }

                    val strokePx = 1.dp.toPx()

                    var x = 0f
                    for (c in 0 until cols.size - 1) {
                        x += cols[c]
                        drawLine(
                            color = borderColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = strokePx
                        )
                    }

                    var y = 0f
                    for (r in 0 until rows.size - 1) {
                        y += rows[r]
                        drawLine(
                            color = borderColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = if (r == 0) strokePx * 1.4f else strokePx
                        )
                    }
                }
            ) { measurables, _ ->
                val rowCount = allRows.size
                val minColPx = 76.dp.roundToPx()
                val maxColPx = 280.dp.roundToPx()
                val singlePassConstraints = Constraints(minWidth = minColPx, maxWidth = maxColPx)

                // Measure each cell exactly once (Compose forbids re-measuring a Measurable twice).
                val placeables = measurables.map { it.measure(singlePassConstraints) }
                val colWidths = IntArray(colCount) { minColPx }
                val rowHeights = IntArray(rowCount) { 0 }

                for (r in 0 until rowCount) {
                    for (c in 0 until colCount) {
                        val idx = r * colCount + c
                        if (idx < placeables.size) {
                            val p = placeables[idx]
                            colWidths[c] = max(colWidths[c], p.width.coerceAtMost(maxColPx))
                            rowHeights[r] = max(rowHeights[r], p.height)
                        }
                    }
                }

                gridHolder.colWidths = colWidths
                gridHolder.rowHeights = rowHeights

                val totalWidth = colWidths.sum().coerceAtLeast(minColPx)
                val totalHeight = rowHeights.sum().coerceAtLeast(1)

                layout(totalWidth, totalHeight) {
                    var y = 0
                    for (r in 0 until rowCount) {
                        var x = 0
                        for (c in 0 until colCount) {
                            val idx = r * colCount + c
                            if (idx < placeables.size) {
                                val p = placeables[idx]
                                val cellW = colWidths[c]
                                val cellH = rowHeights[r]
                                val dx = when (table.alignments.getOrElse(c) { TableAlignment.LEFT }) {
                                    TableAlignment.LEFT -> 0
                                    TableAlignment.CENTER -> ((cellW - p.width) / 2).coerceAtLeast(0)
                                    TableAlignment.RIGHT -> (cellW - p.width).coerceAtLeast(0)
                                }
                                val dy = ((cellH - p.height) / 2).coerceAtLeast(0)
                                p.placeRelative(x + dx, y + dy)
                            }
                            x += colWidths[c]
                        }
                        y += rowHeights[r]
                    }
                }
            }
        }
    }
}
