package com.notebringer.app.ui.editor.blocks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notebringer.app.data.markdown.DetectedSmartLink
import com.notebringer.app.data.markdown.MarkdownBlock
import com.notebringer.app.data.markdown.MarkdownInline
import com.notebringer.app.data.markdown.TableAlignment
import kotlin.math.max

@Composable
fun MarkdownTableCard(
    table: MarkdownBlock.Table,
    isDarkPaper: Boolean,
    textColor: Color,
    textColorArgb: Int,
    onOpenUrl: (String) -> Unit,
    smartLinksEnabled: Boolean = true,
    onSmartLinkClick: ((DetectedSmartLink) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colCount = table.headers.size
    if (colCount == 0) return

    val borderColor = if (isDarkPaper) Color(0xFF343844) else Color(0xFFCBD5E1)
    val headerBg = if (isDarkPaper) Color(0xFF1F2430) else Color(0xFFEAF0F9)
    val oddRowBg = if (isDarkPaper) Color(0xFF14171F) else Color(0xFFF8FAFC)
    val evenRowBg = Color.Transparent

    val allRows: List<List<List<MarkdownInline>>> = buildList {
        add(table.headers)
        addAll(table.rows)
    }

    var measuredGrid by remember(allRows) { mutableStateOf<Pair<IntArray, IntArray>?>(null) }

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
                        val rowBg = when {
                            isHeader -> headerBg
                            rowIndex % 2 == 1 -> oddRowBg
                            else -> evenRowBg
                        }
                        for (colIndex in 0 until colCount) {
                            val cellInlines = row.getOrElse(colIndex) { emptyList() }
                            val alignment = table.alignments.getOrElse(colIndex) { TableAlignment.LEFT }
                            val contentAlign = when (alignment) {
                                TableAlignment.LEFT -> Alignment.CenterStart
                                TableAlignment.CENTER -> Alignment.Center
                                TableAlignment.RIGHT -> Alignment.CenterEnd
                            }
                            Box(
                                modifier = Modifier
                                    .background(rowBg)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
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
                                    onSmartLinkClick = onSmartLinkClick
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.drawWithContent {
                    drawContent()
                    val grid = measuredGrid ?: return@drawWithContent
                    val (cols, rows) = grid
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
                val probeConstraints = Constraints(minWidth = 0, maxWidth = maxColPx)

                // Pass 1: measure intrinsic width & height of every cell
                val probed = measurables.map { it.measure(probeConstraints) }
                val colWidths = IntArray(colCount) { minColPx }
                val rowHeights = IntArray(rowCount) { 0 }

                for (r in 0 until rowCount) {
                    for (c in 0 until colCount) {
                        val p = probed[r * colCount + c]
                        colWidths[c] = max(colWidths[c], p.width.coerceAtMost(maxColPx))
                        rowHeights[r] = max(rowHeights[r], p.height)
                    }
                }

                // Pass 2: re-measure cells with exact fixed column widths & row heights
                val exactPlaceables = Array(rowCount * colCount) { idx ->
                    val r = idx / colCount
                    val c = idx % colCount
                    measurables[idx].measure(
                        Constraints.fixed(width = colWidths[c], height = rowHeights[r])
                    )
                }

                measuredGrid = colWidths to rowHeights
                val totalWidth = colWidths.sum()
                val totalHeight = rowHeights.sum()

                layout(totalWidth, totalHeight) {
                    var y = 0
                    for (r in 0 until rowCount) {
                        var x = 0
                        for (c in 0 until colCount) {
                            exactPlaceables[r * colCount + c].placeRelative(x, y)
                            x += colWidths[c]
                        }
                        y += rowHeights[r]
                    }
                }
            }
        }
    }
}
