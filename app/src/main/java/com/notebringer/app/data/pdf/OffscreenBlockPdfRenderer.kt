package com.notebringer.app.data.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.text.style.ReplacementSpan
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.markdown.CodeSyntaxHighlighter
import com.notebringer.app.data.markdown.ListItem
import com.notebringer.app.data.markdown.MarkdownBlock
import com.notebringer.app.data.markdown.MarkdownInline
import com.notebringer.app.data.markdown.MarkdownMathParser
import com.notebringer.app.data.markdown.TableAlignment
import com.notebringer.app.data.media.ImageBlockMetadata
import com.notebringer.app.data.media.ImageTransformRenderer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Off-screen layout & vector PDF renderer for [ContentBlockEntity] items (`AI_MARKDOWN`,
 * `TEXT_BOX`, `IMAGE`).
 *
 * Separating [prepareBlock] (async KaTeX snapshotting + `StaticLayout` construction) from
 * [PreparedPdfBlock.draw] ensures:
 * 1. Exact vertical measurements and sub-element [KeepTogetherSpan] intervals are available to
 *    [SmartPaginationPlanner] before writing any page to `PdfDocument`.
 * 2. Text is emitted via `StaticLayout` onto PDF point canvases (crisp selectable vector glyphs)
 *    with crisp embedded high-DPI KaTeX bitmaps for math.
 */
@Singleton
class OffscreenBlockPdfRenderer @Inject constructor(
    private val vaultStorageManager: VaultStorageManager
) {

    data class PreparedPdfBlock(
        val block: ContentBlockEntity,
        val measuredWidthPt: Float,
        val measuredHeightPt: Float,
        val keepTogetherSpansRelativePt: List<KeepTogetherSpan>,
        val draw: (canvas: Canvas, originXPt: Float, originYPt: Float) -> Unit
    )

    private interface DrawElement {
        val topPt: Float
        val bottomPt: Float
        fun draw(canvas: Canvas, originXPt: Float, originYPt: Float)
    }

    private class InlineLatexSpan(
        private val bitmap: Bitmap,
        private val widthPt: Float,
        private val heightPt: Float
    ) : ReplacementSpan() {
        private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        override fun getSize(
            paint: Paint,
            text: CharSequence?,
            start: Int,
            end: Int,
            fm: Paint.FontMetricsInt?
        ): Int {
            if (fm != null) {
                val halfExtra = ((heightPt - (fm.descent - fm.ascent)) * 0.5f).coerceAtLeast(0f).roundToInt()
                val targetAscent = -(heightPt * 0.78f).roundToInt() - halfExtra
                val targetDescent = (heightPt * 0.22f).roundToInt() + halfExtra
                if (targetAscent < fm.ascent) fm.ascent = targetAscent
                if (targetAscent < fm.top) fm.top = targetAscent
                if (targetDescent > fm.descent) fm.descent = targetDescent
                if (targetDescent > fm.bottom) fm.bottom = targetDescent
            }
            return ceil(widthPt).toInt().coerceAtLeast(1)
        }

        override fun draw(
            canvas: Canvas,
            text: CharSequence?,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint
        ) {
            if (bitmap.isRecycled) return
            val lineCenter = (top + bottom) * 0.5f
            val dstTop = lineCenter - heightPt * 0.5f
            val rect = RectF(x, dstTop, x + widthPt, dstTop + heightPt)
            canvas.drawBitmap(bitmap, null, rect, bitmapPaint)
        }
    }

    suspend fun prepareBlock(
        block: ContentBlockEntity,
        availableWidthPt: Float,
        palette: ExportSurfacePalette,
        dpi: Int,
        latexSnapshotter: OffscreenLatexSnapshotter
    ): PreparedPdfBlock {
        val targetWidthPt = availableWidthPt.coerceAtLeast(MIN_BLOCK_WIDTH_PT)
        return when (block.type) {
            ContentBlockType.AI_MARKDOWN -> prepareMarkdownBlock(
                block = block,
                widthPt = targetWidthPt,
                palette = palette,
                dpi = dpi,
                latexSnapshotter = latexSnapshotter
            )
            ContentBlockType.TEXT_BOX -> prepareTextBoxBlock(
                block = block,
                widthPt = targetWidthPt,
                palette = palette
            )
            ContentBlockType.IMAGE -> prepareImageBlock(
                block = block,
                widthPt = targetWidthPt,
                dpi = dpi
            )
            ContentBlockType.AUDIO_MARKER -> PreparedPdfBlock(
                block = block,
                measuredWidthPt = targetWidthPt,
                measuredHeightPt = 0f,
                keepTogetherSpansRelativePt = emptyList(),
                draw = { _, _, _ -> }
            )
        }
    }

    private suspend fun prepareMarkdownBlock(
        block: ContentBlockEntity,
        widthPt: Float,
        palette: ExportSurfacePalette,
        dpi: Int,
        latexSnapshotter: OffscreenLatexSnapshotter
    ): PreparedPdfBlock {
        val ast = MarkdownMathParser.parse(block.rawContent)
        if (ast.isEmpty()) {
            return PreparedPdfBlock(
                block = block,
                measuredWidthPt = widthPt,
                measuredHeightPt = 0f,
                keepTogetherSpansRelativePt = emptyList(),
                draw = { _, _, _ -> }
            )
        }

        val elements = mutableListOf<DrawElement>()
        val spans = mutableListOf<KeepTogetherSpan>()
        val endY = layoutBlockList(
            blocks = ast,
            startY = 0f,
            indentXPt = 0f,
            availableWidthPt = widthPt,
            palette = palette,
            dpi = dpi,
            latexSnapshotter = latexSnapshotter,
            outElements = elements,
            outSpans = spans
        )

        return PreparedPdfBlock(
            block = block,
            measuredWidthPt = widthPt,
            measuredHeightPt = endY.coerceAtLeast(1f),
            keepTogetherSpansRelativePt = spans,
            draw = { canvas, originX, originY ->
                for (el in elements) {
                    el.draw(canvas, originX, originY)
                }
            }
        )
    }

    private suspend fun layoutBlockList(
        blocks: List<MarkdownBlock>,
        startY: Float,
        indentXPt: Float,
        availableWidthPt: Float,
        palette: ExportSurfacePalette,
        dpi: Int,
        latexSnapshotter: OffscreenLatexSnapshotter,
        outElements: MutableList<DrawElement>,
        outSpans: MutableList<KeepTogetherSpan>
    ): Float {
        var cursorY = startY
        for (idx in blocks.indices) {
            val mdBlock = blocks[idx]
            val elemStartY = cursorY
            val spanStartIdx = outSpans.size

            cursorY = layoutSingleMarkdownBlock(
                block = mdBlock,
                startY = cursorY,
                indentXPt = indentXPt,
                availableWidthPt = availableWidthPt,
                palette = palette,
                dpi = dpi,
                latexSnapshotter = latexSnapshotter,
                outElements = outElements,
                outSpans = outSpans
            )

            // Orphan prevention: tie a Heading together with the top portion of its next sibling.
            if (mdBlock is MarkdownBlock.Heading && idx + 1 < blocks.size) {
                val nextIndex = idx + 1
                val peekElements = mutableListOf<DrawElement>()
                val peekSpans = mutableListOf<KeepTogetherSpan>()
                layoutSingleMarkdownBlock(
                    block = blocks[nextIndex],
                    startY = cursorY + BLOCK_GAP_PT,
                    indentXPt = indentXPt,
                    availableWidthPt = availableWidthPt,
                    palette = palette,
                    dpi = dpi,
                    latexSnapshotter = latexSnapshotter,
                    outElements = peekElements,
                    outSpans = peekSpans
                )
                val firstFollowingBottom = peekSpans
                    .minByOrNull { it.bottomPt }?.bottomPt
                    ?: peekElements.firstOrNull()?.bottomPt
                    ?: cursorY
                outSpans += KeepTogetherSpan(
                    topPt = elemStartY,
                    bottomPt = firstFollowingBottom.coerceAtLeast(elemStartY + 1f),
                    priority = KeepTogetherPriority.HIGH
                )
            }

            if (spanStartIdx == outSpans.size && cursorY > elemStartY) {
                outSpans += KeepTogetherSpan(elemStartY, cursorY, KeepTogetherPriority.HIGH)
            }
            if (idx < blocks.lastIndex) {
                cursorY += BLOCK_GAP_PT
            }
        }
        return cursorY
    }

    private suspend fun layoutSingleMarkdownBlock(
        block: MarkdownBlock,
        startY: Float,
        indentXPt: Float,
        availableWidthPt: Float,
        palette: ExportSurfacePalette,
        dpi: Int,
        latexSnapshotter: OffscreenLatexSnapshotter,
        outElements: MutableList<DrawElement>,
        outSpans: MutableList<KeepTogetherSpan>
    ): Float {
        val safeW = availableWidthPt.coerceAtLeast(32f)
        return when (block) {
            is MarkdownBlock.Heading -> {
                val fontSizePt = when (block.level) {
                    1 -> 20f
                    2 -> 17f
                    3 -> 14.5f
                    4 -> 13f
                    5 -> 12f
                    else -> 11f
                }
                val topPad = if (startY > 0f && block.level <= 2) 4f else 0f
                val y0 = startY + topPad
                val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = palette.primaryTextColorArgb
                    textSize = fontSizePt
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                }
                val spanned = buildInlineSpannable(
                    inlines = block.inlines,
                    baseSizePt = fontSizePt,
                    palette = palette,
                    dpi = dpi,
                    latexSnapshotter = latexSnapshotter,
                    isBoldContext = true
                )
                val layout = buildStaticLayout(spanned, paint, safeW.roundToInt(), Layout.Alignment.ALIGN_NORMAL)
                addStaticLayoutElement(layout, indentXPt, y0, KeepTogetherPriority.HIGH, outElements, outSpans)
                y0 + layout.height
            }

            is MarkdownBlock.Paragraph -> {
                val paint = bodyTextPaint(palette.primaryTextColorArgb, BODY_FONT_PT)
                val spanned = buildInlineSpannable(
                    inlines = block.inlines,
                    baseSizePt = BODY_FONT_PT,
                    palette = palette,
                    dpi = dpi,
                    latexSnapshotter = latexSnapshotter
                )
                val layout = buildStaticLayout(spanned, paint, safeW.roundToInt(), Layout.Alignment.ALIGN_NORMAL)
                addStaticLayoutElement(layout, indentXPt, startY, KeepTogetherPriority.HIGH, outElements, outSpans)
                startY + layout.height
            }

            is MarkdownBlock.DisplayMath -> {
                val scale = OffscreenLatexSnapshotter.effectiveScaleForDpi(dpi)
                val bitmap = latexSnapshotter.renderToBitmap(
                    latex = block.latex,
                    isDisplay = true,
                    maxWidthPt = safeW,
                    textColorArgb = palette.primaryTextColorArgb,
                    dpi = dpi
                )
                if (bitmap != null) {
                    val naturalWPt = bitmap.width / scale
                    val naturalHPt = bitmap.height / scale
                    val fitScale = if (naturalWPt > safeW) safeW / naturalWPt else 1f
                    val drawWPt = (naturalWPt * fitScale).coerceAtLeast(1f)
                    val drawHPt = (naturalHPt * fitScale).coerceAtLeast(1f)
                    val y0 = startY + 2f
                    val y1 = y0 + drawHPt
                    val drawXPt = indentXPt + ((safeW - drawWPt) * 0.5f).coerceAtLeast(0f)
                    outElements += object : DrawElement {
                        override val topPt = y0
                        override val bottomPt = y1
                        override fun draw(canvas: Canvas, originXPt: Float, originYPt: Float) {
                            if (bitmap.isRecycled) return
                            val rect = RectF(
                                originXPt + drawXPt,
                                originYPt + y0,
                                originXPt + drawXPt + drawWPt,
                                originYPt + y1
                            )
                            canvas.drawBitmap(bitmap, null, rect, Paint(Paint.FILTER_BITMAP_FLAG))
                        }
                    }
                    outSpans += KeepTogetherSpan(y0, y1, KeepTogetherPriority.HIGH)
                    y1 + 2f
                } else {
                    startY
                }
            }

            is MarkdownBlock.CodeBlock -> layoutCodeBlock(
                block = block,
                startY = startY,
                indentXPt = indentXPt,
                availableWidthPt = safeW,
                palette = palette,
                outElements = outElements,
                outSpans = outSpans
            )

            is MarkdownBlock.Table -> layoutTableBlock(
                table = block,
                startY = startY,
                indentXPt = indentXPt,
                availableWidthPt = safeW,
                palette = palette,
                dpi = dpi,
                latexSnapshotter = latexSnapshotter,
                outElements = outElements,
                outSpans = outSpans
            )

            is MarkdownBlock.BulletList -> layoutBulletOrOrderedList(
                items = block.items,
                orderedStart = null,
                startY = startY,
                indentXPt = indentXPt,
                availableWidthPt = safeW,
                palette = palette,
                dpi = dpi,
                latexSnapshotter = latexSnapshotter,
                outElements = outElements,
                outSpans = outSpans
            )

            is MarkdownBlock.OrderedList -> layoutBulletOrOrderedList(
                items = block.items,
                orderedStart = block.startNumber,
                startY = startY,
                indentXPt = indentXPt,
                availableWidthPt = safeW,
                palette = palette,
                dpi = dpi,
                latexSnapshotter = latexSnapshotter,
                outElements = outElements,
                outSpans = outSpans
            )

            is MarkdownBlock.TaskList -> layoutTaskList(
                block = block,
                startY = startY,
                indentXPt = indentXPt,
                availableWidthPt = safeW,
                palette = palette,
                dpi = dpi,
                latexSnapshotter = latexSnapshotter,
                outElements = outElements,
                outSpans = outSpans
            )

            is MarkdownBlock.Blockquote -> {
                val barW = 3f
                val innerPadX = 10f
                val innerPadY = 6f
                val innerElements = mutableListOf<DrawElement>()
                val innerBottom = layoutBlockList(
                    blocks = block.children,
                    startY = startY + innerPadY,
                    indentXPt = indentXPt + barW + innerPadX,
                    availableWidthPt = (safeW - barW - innerPadX - 6f).coerceAtLeast(32f),
                    palette = palette,
                    dpi = dpi,
                    latexSnapshotter = latexSnapshotter,
                    outElements = innerElements,
                    outSpans = outSpans
                )
                val boxBottom = (innerBottom + innerPadY).coerceAtLeast(startY + 16f)
                outElements += object : DrawElement {
                    override val topPt = startY
                    override val bottomPt = boxBottom
                    override fun draw(canvas: Canvas, originXPt: Float, originYPt: Float) {
                        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            color = palette.quoteBackgroundArgb
                        }
                        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.FILL
                            color = palette.quoteAccentArgb
                        }
                        val rect = RectF(
                            originXPt + indentXPt,
                            originYPt + startY,
                            originXPt + indentXPt + safeW,
                            originYPt + boxBottom
                        )
                        canvas.drawRoundRect(rect, 3f, 3f, bgPaint)
                        val barRect = RectF(
                            rect.left,
                            rect.top,
                            rect.left + barW,
                            rect.bottom
                        )
                        canvas.drawRect(barRect, barPaint)
                        for (el in innerElements) {
                            el.draw(canvas, originXPt, originYPt)
                        }
                    }
                }
                boxBottom
            }

            MarkdownBlock.HorizontalRule -> {
                val lineY = startY + 6f
                val totalBottom = startY + 12f
                outElements += object : DrawElement {
                    override val topPt = startY
                    override val bottomPt = totalBottom
                    override fun draw(canvas: Canvas, originXPt: Float, originYPt: Float) {
                        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = palette.tableBorderArgb
                            strokeWidth = 1f
                        }
                        canvas.drawLine(
                            originXPt + indentXPt,
                            originYPt + lineY,
                            originXPt + indentXPt + safeW,
                            originYPt + lineY,
                            linePaint
                        )
                    }
                }
                outSpans += KeepTogetherSpan(startY, totalBottom, KeepTogetherPriority.HIGH)
                totalBottom
            }
        }
    }

    private fun layoutCodeBlock(
        block: MarkdownBlock.CodeBlock,
        startY: Float,
        indentXPt: Float,
        availableWidthPt: Float,
        palette: ExportSurfacePalette,
        outElements: MutableList<DrawElement>,
        outSpans: MutableList<KeepTogetherSpan>
    ): Float {
        val headerH = 20f
        val padX = 10f
        val padY = 8f
        val wrapIndentPt = 10f
        val innerWidthInt = (availableWidthPt - padX * 2f).roundToInt().coerceAtLeast(48)

        val codePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.primaryTextColorArgb
            textSize = CODE_FONT_PT
            typeface = Typeface.MONOSPACE
        }
        val wrapSymbolPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.mutedTextColorArgb
            textSize = CODE_FONT_PT * 0.85f
            typeface = Typeface.MONOSPACE
        }
        val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.mutedTextColorArgb
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        val rawLines = block.code.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val allTokens = CodeSyntaxHighlighter.tokenize(block.code, block.language)

        data class PreparedCodeLine(
            val topPt: Float,
            val layout: StaticLayout,
            val heightPt: Float
        )

        val preparedLines = mutableListOf<PreparedCodeLine>()
        var lineY = startY + headerH + padY
        var charOffset = 0

        for ((lineIdx, lineText) in rawLines.withIndex()) {
            val lineStart = charOffset
            val lineEnd = charOffset + lineText.length
            charOffset = lineEnd + 1 // + '\n'

            val ssb = SpannableStringBuilder(if (lineText.isEmpty()) " " else lineText)
            if (lineText.isNotEmpty()) {
                for (tok in allTokens) {
                    if (tok.end <= lineStart || tok.start >= lineEnd) continue
                    val localStart = (tok.start - lineStart).coerceIn(0, lineText.length)
                    val localEnd = (tok.end - lineStart).coerceIn(localStart, lineText.length)
                    if (localEnd > localStart) {
                        val color = CodeSyntaxHighlighter.syntaxColorArgb(tok.kind, palette.isDarkSurface)
                        ssb.setSpan(ForegroundColorSpan(color), localStart, localEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        if (tok.kind == com.notebringer.app.data.markdown.SyntaxTokenKind.KEYWORD) {
                            ssb.setSpan(StyleSpan(Typeface.BOLD), localStart, localEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                }
                ssb.setSpan(
                    LeadingMarginSpan.Standard(0, wrapIndentPt.roundToInt()),
                    0,
                    ssb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            val lineLayout = buildStaticLayout(ssb, codePaint, innerWidthInt, Layout.Alignment.ALIGN_NORMAL)
            val lineH = lineLayout.height.toFloat().coerceAtLeast(CODE_FONT_PT * 1.25f)
            preparedLines += PreparedCodeLine(topPt = lineY, layout = lineLayout, heightPt = lineH)

            for (vLine in 0 until lineLayout.lineCount) {
                val absLineTop = lineY + lineLayout.getLineTop(vLine)
                val absLineBottom = lineY + lineLayout.getLineBottom(vLine)
                outSpans += KeepTogetherSpan(absLineTop, absLineBottom, KeepTogetherPriority.LOW)
            }

            lineY += lineH + if (lineIdx < rawLines.lastIndex) 1.5f else 0f
        }

        val boxBottom = lineY + padY
        val totalHeight = boxBottom - startY

        // Prevent orphaned card header and keep compact code blocks intact where feasible
        val firstLineBottom = preparedLines.firstOrNull()?.let { it.topPt + it.layout.getLineBottom(0) } ?: boxBottom
        outSpans += KeepTogetherSpan(startY, firstLineBottom, KeepTogetherPriority.HIGH)
        if (totalHeight <= 120f) {
            outSpans += KeepTogetherSpan(startY, boxBottom, KeepTogetherPriority.MEDIUM)
        }

        val badgeLabel = CodeSyntaxHighlighter.normalizeBadgeLabel(block.language)

        outElements += object : DrawElement {
            override val topPt = startY
            override val bottomPt = boxBottom
            override fun draw(canvas: Canvas, originXPt: Float, originYPt: Float) {
                val cardLeft = originXPt + indentXPt
                val cardTop = originYPt + startY
                val cardRight = cardLeft + availableWidthPt
                val cardBottom = originYPt + boxBottom

                val cardRect = RectF(cardLeft, cardTop, cardRight, cardBottom)
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = palette.codeBackgroundArgb
                }
                canvas.drawRoundRect(cardRect, 5f, 5f, bgPaint)

                canvas.save()
                val clipPath = android.graphics.Path().apply {
                    addRoundRect(cardRect, 5f, 5f, android.graphics.Path.Direction.CW)
                }
                canvas.clipPath(clipPath)
                val headerRect = RectF(cardLeft, cardTop, cardRight, cardTop + headerH)
                val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = palette.codeHeaderBackgroundArgb
                }
                canvas.drawRect(headerRect, headerPaint)
                canvas.restore()

                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 0.75f
                    color = palette.codeBorderArgb
                }
                canvas.drawRoundRect(cardRect, 5f, 5f, borderPaint)
                canvas.drawLine(cardLeft, cardTop + headerH, cardRight, cardTop + headerH, borderPaint)

                val badgeFm = badgePaint.fontMetrics
                val badgeBaseline = cardTop + (headerH - (badgeFm.descent + badgeFm.ascent)) * 0.5f
                canvas.drawText(badgeLabel, cardLeft + padX, badgeBaseline, badgePaint)

                for (pLine in preparedLines) {
                    val drawX = cardLeft + padX
                    val drawY = originYPt + pLine.topPt
                    canvas.save()
                    canvas.translate(drawX, drawY)
                    pLine.layout.draw(canvas)
                    canvas.restore()

                    if (pLine.layout.lineCount > 1) {
                        for (vLine in 1 until pLine.layout.lineCount) {
                            val baselineY = drawY + pLine.layout.getLineBaseline(vLine)
                            canvas.drawText("↳", drawX + 1f, baselineY, wrapSymbolPaint)
                        }
                    }
                }
            }
        }

        return boxBottom
    }

    private suspend fun layoutTableBlock(
        table: MarkdownBlock.Table,
        startY: Float,
        indentXPt: Float,
        availableWidthPt: Float,
        palette: ExportSurfacePalette,
        dpi: Int,
        latexSnapshotter: OffscreenLatexSnapshotter,
        outElements: MutableList<DrawElement>,
        outSpans: MutableList<KeepTogetherSpan>
    ): Float {
        val colCount = max(
            table.headers.size,
            table.rows.maxOfOrNull { it.size } ?: 0
        )
        if (colCount <= 0) return startY

        val cellPadX = 6f
        val cellPadY = 5f
        val bodyPaint = bodyTextPaint(palette.primaryTextColorArgb, 9.5f)
        val headerPaint = bodyTextPaint(palette.primaryTextColorArgb, 9.5f).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        // Measure proportional demand per column
        val rawDemand = FloatArray(colCount) { 40f }
        for (c in 0 until colCount) {
            val hPlain = table.headers.getOrNull(c)?.let { inlineListToMeasureString(it) }.orEmpty()
            val w = headerPaint.measureText(hPlain) + cellPadX * 2f + 4f
            rawDemand[c] = max(rawDemand[c], w)
        }
        for (row in table.rows) {
            for (c in 0 until colCount) {
                val cPlain = row.getOrNull(c)?.let { inlineListToMeasureString(it) }.orEmpty()
                val w = bodyPaint.measureText(cPlain) + cellPadX * 2f + 4f
                rawDemand[c] = max(rawDemand[c], w.coerceAtMost(availableWidthPt * 0.55f))
            }
        }

        val colWidths = normalizeColumnWidths(rawDemand, availableWidthPt)

        data class PreparedCell(
            val layout: StaticLayout,
            val colLeftOffset: Float,
            val colWidth: Float
        )
        data class PreparedRow(
            val topPt: Float,
            val heightPt: Float,
            val isHeader: Boolean,
            val rowIndex: Int,
            val cells: List<PreparedCell>
        )

        val preparedRows = mutableListOf<PreparedRow>()
        var cursorY = startY

        suspend fun buildRow(
            cellInlines: List<List<MarkdownInline>>,
            isHeader: Boolean,
            rowIndex: Int
        ) {
            var colX = 0f
            var maxCellH = 14f
            val cells = mutableListOf<PreparedCell>()

            for (c in 0 until colCount) {
                val cw = colWidths[c]
                val innerW = (cw - cellPadX * 2f).roundToInt().coerceAtLeast(12)
                val alignment = when (table.alignments.getOrNull(c) ?: TableAlignment.LEFT) {
                    TableAlignment.LEFT -> Layout.Alignment.ALIGN_NORMAL
                    TableAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
                    TableAlignment.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                }
                val spanned = buildInlineSpannable(
                    inlines = cellInlines.getOrNull(c).orEmpty(),
                    baseSizePt = 9.5f,
                    palette = palette,
                    dpi = dpi,
                    latexSnapshotter = latexSnapshotter,
                    isBoldContext = isHeader
                )
                val layout = buildStaticLayout(
                    text = spanned,
                    paint = if (isHeader) headerPaint else bodyPaint,
                    widthPx = innerW,
                    alignment = alignment
                )
                maxCellH = max(maxCellH, layout.height.toFloat())
                cells += PreparedCell(layout = layout, colLeftOffset = colX, colWidth = cw)
                colX += cw
            }

            val rowH = maxCellH + cellPadY * 2f
            preparedRows += PreparedRow(
                topPt = cursorY,
                heightPt = rowH,
                isHeader = isHeader,
                rowIndex = rowIndex,
                cells = cells
            )
            outSpans += KeepTogetherSpan(cursorY, cursorY + rowH, KeepTogetherPriority.HIGH)
            cursorY += rowH
        }

        if (table.headers.isNotEmpty()) {
            buildRow(table.headers, isHeader = true, rowIndex = -1)
        }
        table.rows.forEachIndexed { idx, row ->
            buildRow(row, isHeader = false, rowIndex = idx)
        }

        if (preparedRows.size >= 2 && preparedRows[0].isHeader) {
            // Keep header row paired with first data row so headers never sit orphaned at page bottom.
            outSpans += KeepTogetherSpan(
                preparedRows[0].topPt,
                preparedRows[1].topPt + preparedRows[1].heightPt,
                KeepTogetherPriority.HIGH
            )
        }

        val totalWidth = colWidths.sum()
        val tableBottom = cursorY

        outElements += object : DrawElement {
            override val topPt = startY
            override val bottomPt = tableBottom
            override fun draw(canvas: Canvas, originXPt: Float, originYPt: Float) {
                val left = originXPt + indentXPt
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 0.65f
                    color = palette.tableBorderArgb
                }
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                }

                for (row in preparedRows) {
                    val rTop = originYPt + row.topPt
                    val rBottom = rTop + row.heightPt
                    val bgArgb = when {
                        row.isHeader -> palette.tableHeaderBackgroundArgb
                        row.rowIndex % 2 == 1 -> palette.tableOddRowBackgroundArgb
                        else -> null
                    }
                    if (bgArgb != null) {
                        fillPaint.color = bgArgb
                        canvas.drawRect(left, rTop, left + totalWidth, rBottom, fillPaint)
                    }

                    for (cell in row.cells) {
                        canvas.save()
                        canvas.translate(left + cell.colLeftOffset + cellPadX, rTop + cellPadY)
                        cell.layout.draw(canvas)
                        canvas.restore()
                    }
                    canvas.drawLine(left, rBottom, left + totalWidth, rBottom, borderPaint)
                }

                // Vertical column separators + outer border
                var vx = left
                canvas.drawLine(left, originYPt + startY, left + totalWidth, originYPt + startY, borderPaint)
                canvas.drawLine(vx, originYPt + startY, vx, originYPt + tableBottom, borderPaint)
                for (w in colWidths) {
                    vx += w
                    canvas.drawLine(vx, originYPt + startY, vx, originYPt + tableBottom, borderPaint)
                }
            }
        }

        return tableBottom
    }

    private suspend fun layoutBulletOrOrderedList(
        items: List<ListItem>,
        orderedStart: Int?,
        startY: Float,
        indentXPt: Float,
        availableWidthPt: Float,
        palette: ExportSurfacePalette,
        dpi: Int,
        latexSnapshotter: OffscreenLatexSnapshotter,
        outElements: MutableList<DrawElement>,
        outSpans: MutableList<KeepTogetherSpan>
    ): Float {
        var cursorY = startY
        val markerWidth = if (orderedStart != null) 20f else 14f
        val markerPaint = bodyTextPaint(palette.mutedTextColorArgb, BODY_FONT_PT).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        items.forEachIndexed { idx, item ->
            val itemTop = cursorY
            val marker = if (orderedStart != null) "${orderedStart + idx}." else "•"
            val childBottom = layoutBlockList(
                blocks = item.children,
                startY = itemTop,
                indentXPt = indentXPt + markerWidth,
                availableWidthPt = (availableWidthPt - markerWidth).coerceAtLeast(32f),
                palette = palette,
                dpi = dpi,
                latexSnapshotter = latexSnapshotter,
                outElements = outElements,
                outSpans = outSpans
            )
            outElements += object : DrawElement {
                override val topPt = itemTop
                override val bottomPt = childBottom
                override fun draw(canvas: Canvas, originXPt: Float, originYPt: Float) {
                    val baseline = originYPt + itemTop - markerPaint.ascent()
                    canvas.drawText(marker, originXPt + indentXPt + 2f, baseline, markerPaint)
                }
            }
            cursorY = childBottom + if (idx < items.lastIndex) 4f else 0f
        }
        return cursorY
    }

    private suspend fun layoutTaskList(
        block: MarkdownBlock.TaskList,
        startY: Float,
        indentXPt: Float,
        availableWidthPt: Float,
        palette: ExportSurfacePalette,
        dpi: Int,
        latexSnapshotter: OffscreenLatexSnapshotter,
        outElements: MutableList<DrawElement>,
        outSpans: MutableList<KeepTogetherSpan>
    ): Float {
        var cursorY = startY
        val boxSlotW = 16f
        val textPaint = bodyTextPaint(palette.primaryTextColorArgb, BODY_FONT_PT)

        block.items.forEachIndexed { idx, item ->
            val itemTop = cursorY
            val spanned = buildInlineSpannable(
                inlines = item.inlines,
                baseSizePt = BODY_FONT_PT,
                palette = palette,
                dpi = dpi,
                latexSnapshotter = latexSnapshotter
            )
            if (item.checked) {
                spanned.setSpan(StrikethroughSpan(), 0, spanned.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                spanned.setSpan(ForegroundColorSpan(palette.mutedTextColorArgb), 0, spanned.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val layout = buildStaticLayout(
                spanned,
                textPaint,
                (availableWidthPt - boxSlotW).roundToInt().coerceAtLeast(32),
                Layout.Alignment.ALIGN_NORMAL
            )
            val textBottom = itemTop + layout.height
            outElements += object : DrawElement {
                override val topPt = itemTop
                override val bottomPt = textBottom
                override fun draw(canvas: Canvas, originXPt: Float, originYPt: Float) {
                    val boxSize = 9f
                    val boxLeft = originXPt + indentXPt + 1f
                    val boxTop = originYPt + itemTop + 2f
                    val rect = RectF(boxLeft, boxTop, boxLeft + boxSize, boxTop + boxSize)

                    val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = if (item.checked) Paint.Style.FILL else Paint.Style.STROKE
                        strokeWidth = 1f
                        color = if (item.checked) palette.quoteAccentArgb else palette.mutedTextColorArgb
                    }
                    canvas.drawRoundRect(rect, 2f, 2f, boxPaint)

                    if (item.checked) {
                        val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = 1.25f
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                            color = palette.paperPalette.backgroundColorArgb
                        }
                        canvas.drawLine(
                            boxLeft + 2.2f,
                            boxTop + boxSize * 0.54f,
                            boxLeft + boxSize * 0.43f,
                            boxTop + boxSize * 0.76f,
                            checkPaint
                        )
                        canvas.drawLine(
                            boxLeft + boxSize * 0.43f,
                            boxTop + boxSize * 0.76f,
                            boxLeft + boxSize - 2.0f,
                            boxTop + 2.4f,
                            checkPaint
                        )
                    }

                    canvas.save()
                    canvas.translate(originXPt + indentXPt + boxSlotW, originYPt + itemTop)
                    layout.draw(canvas)
                    canvas.restore()
                }
            }
            for (l in 0 until layout.lineCount) {
                outSpans += KeepTogetherSpan(
                    itemTop + layout.getLineTop(l),
                    itemTop + layout.getLineBottom(l),
                    KeepTogetherPriority.HIGH
                )
            }

            var endItemY = textBottom
            if (item.children.isNotEmpty()) {
                endItemY = layoutBlockList(
                    blocks = item.children,
                    startY = textBottom + 3f,
                    indentXPt = indentXPt + boxSlotW,
                    availableWidthPt = (availableWidthPt - boxSlotW).coerceAtLeast(32f),
                    palette = palette,
                    dpi = dpi,
                    latexSnapshotter = latexSnapshotter,
                    outElements = outElements,
                    outSpans = outSpans
                )
            }
            cursorY = endItemY + if (idx < block.items.lastIndex) 4f else 0f
        }
        return cursorY
    }

    private fun prepareTextBoxBlock(
        block: ContentBlockEntity,
        widthPt: Float,
        palette: ExportSurfacePalette
    ): PreparedPdfBlock {
        val pad = 8f
        val innerW = (widthPt - pad * 2f).roundToInt().coerceAtLeast(24)
        val paint = bodyTextPaint(palette.primaryTextColorArgb, BODY_FONT_PT)
        val layout = buildStaticLayout(block.rawContent, paint, innerW, Layout.Alignment.ALIGN_NORMAL)
        val measuredH = max(block.heightPt, layout.height + pad * 2f)

        val spans = (0 until layout.lineCount).map { l ->
            KeepTogetherSpan(
                topPt = pad + layout.getLineTop(l),
                bottomPt = pad + layout.getLineBottom(l),
                priority = KeepTogetherPriority.HIGH
            )
        }

        return PreparedPdfBlock(
            block = block,
            measuredWidthPt = widthPt,
            measuredHeightPt = measuredH,
            keepTogetherSpansRelativePt = spans,
            draw = { canvas, originX, originY ->
                canvas.save()
                canvas.translate(originX + pad, originY + pad)
                layout.draw(canvas)
                canvas.restore()
            }
        )
    }

    private fun prepareImageBlock(
        block: ContentBlockEntity,
        widthPt: Float,
        dpi: Int
    ): PreparedPdfBlock {
        val targetH = block.heightPt.coerceAtLeast(48f)
        val assetPath = block.assetRelativePath
        val metadata = ImageBlockMetadata.decodeOrDefault(block.metadataJson)
        return PreparedPdfBlock(
            block = block,
            measuredWidthPt = widthPt,
            measuredHeightPt = targetH,
            keepTogetherSpansRelativePt = listOf(KeepTogetherSpan(0f, targetH, KeepTogetherPriority.HIGH)),
            draw = { canvas, originX, originY ->
                if (!assetPath.isNullOrBlank()) {
                    val file = vaultStorageManager.resolveVaultFile(assetPath)
                    if (file.isFile) {
                        val scale = OffscreenLatexSnapshotter.effectiveScaleForDpi(dpi)
                        val reqEdge = (max(widthPt, targetH) * scale).roundToInt().coerceIn(64, 2480)
                        val bmp = ImageTransformRenderer.decodeTransformedBitmap(
                            filePath = file.absolutePath,
                            metadata = metadata,
                            maxLongestEdgePx = reqEdge
                        )
                        if (bmp != null) {
                            try {
                                val srcAspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
                                val dstAspect = widthPt / targetH.coerceAtLeast(1f)
                                val drawW: Float
                                val drawH: Float
                                if (srcAspect >= dstAspect) {
                                    drawW = widthPt
                                    drawH = widthPt / srcAspect
                                } else {
                                    drawH = targetH
                                    drawW = targetH * srcAspect
                                }
                                val left = originX + (widthPt - drawW) * 0.5f
                                val top = originY + (targetH - drawH) * 0.5f
                                val dstRect = RectF(left, top, left + drawW, top + drawH)
                                canvas.drawBitmap(bmp, null, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
            }
        )
    }

    private suspend fun buildInlineSpannable(
        inlines: List<MarkdownInline>,
        baseSizePt: Float,
        palette: ExportSurfacePalette,
        dpi: Int,
        latexSnapshotter: OffscreenLatexSnapshotter,
        isBoldContext: Boolean = false
    ): SpannableStringBuilder {
        val builder = SpannableStringBuilder()
        val scale = OffscreenLatexSnapshotter.effectiveScaleForDpi(dpi)

        suspend fun appendInline(node: MarkdownInline) {
            when (node) {
                is MarkdownInline.Text -> builder.append(node.text)

                is MarkdownInline.Bold -> {
                    val start = builder.length
                    for (child in node.children) appendInline(child)
                    if (builder.length > start) {
                        builder.setSpan(StyleSpan(Typeface.BOLD), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }

                is MarkdownInline.Italic -> {
                    val start = builder.length
                    for (child in node.children) appendInline(child)
                    if (builder.length > start) {
                        builder.setSpan(StyleSpan(Typeface.ITALIC), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }

                is MarkdownInline.Strikethrough -> {
                    val start = builder.length
                    for (child in node.children) appendInline(child)
                    if (builder.length > start) {
                        builder.setSpan(StrikethroughSpan(), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }

                is MarkdownInline.InlineCode -> {
                    val start = builder.length
                    builder.append(" ${node.code} ")
                    val end = builder.length
                    builder.setSpan(TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    builder.setSpan(RelativeSizeSpan(0.88f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    builder.setSpan(BackgroundColorSpan(palette.codeHeaderBackgroundArgb), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    builder.setSpan(ForegroundColorSpan(palette.primaryTextColorArgb), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }

                is MarkdownInline.InlineMath -> {
                    val bmp = latexSnapshotter.renderToBitmapWithFontSize(
                        latex = node.latex,
                        isDisplay = false,
                        maxWidthPt = 420f,
                        textColorArgb = palette.primaryTextColorArgb,
                        dpi = dpi,
                        baseFontSizePt = baseSizePt
                    )
                    if (bmp != null) {
                        val wPt = (bmp.width / scale).coerceIn(4f, 360f)
                        val hPt = (bmp.height / scale).coerceIn(8f, 160f)
                        val start = builder.length
                        builder.append("\uFFFC")
                        builder.setSpan(
                            InlineLatexSpan(bmp, wPt, hPt),
                            start,
                            builder.length,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    } else {
                        builder.append(node.latex)
                    }
                }

                is MarkdownInline.Link -> {
                    val start = builder.length
                    for (child in node.label) appendInline(child)
                    if (builder.length > start) {
                        builder.setSpan(UnderlineSpan(), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        builder.setSpan(ForegroundColorSpan(palette.linkColorArgb), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }

                is MarkdownInline.WikiLink -> {
                    val start = builder.length
                    builder.append(node.targetTitle)
                    if (builder.length > start) {
                        builder.setSpan(UnderlineSpan(), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        builder.setSpan(ForegroundColorSpan(palette.linkColorArgb), start, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
        }

        for (inline in inlines) {
            appendInline(inline)
        }
        if (isBoldContext && builder.isNotEmpty()) {
            builder.setSpan(StyleSpan(Typeface.BOLD), 0, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return builder
    }

    private fun addStaticLayoutElement(
        layout: StaticLayout,
        xPt: Float,
        yPt: Float,
        linePriority: KeepTogetherPriority,
        outElements: MutableList<DrawElement>,
        outSpans: MutableList<KeepTogetherSpan>
    ) {
        val bottomPt = yPt + layout.height
        outElements += object : DrawElement {
            override val topPt = yPt
            override val bottomPt = bottomPt
            override fun draw(canvas: Canvas, originXPt: Float, originYPt: Float) {
                canvas.save()
                canvas.translate(originXPt + xPt, originYPt + yPt)
                layout.draw(canvas)
                canvas.restore()
            }
        }
        for (line in 0 until layout.lineCount) {
            outSpans += KeepTogetherSpan(
                topPt = yPt + layout.getLineTop(line),
                bottomPt = yPt + layout.getLineBottom(line),
                priority = linePriority
            )
        }
    }

    private fun buildStaticLayout(
        text: CharSequence,
        paint: TextPaint,
        widthPx: Int,
        alignment: Layout.Alignment
    ): StaticLayout = StaticLayout.Builder
        .obtain(text, 0, text.length, paint, widthPx.coerceAtLeast(1))
        .setAlignment(alignment)
        .setLineSpacing(0f, 1.22f)
        .setIncludePad(false)
        .build()

    private fun bodyTextPaint(colorArgb: Int, sizePt: Float): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = colorArgb
            textSize = sizePt
            typeface = Typeface.SANS_SERIF
        }

    private fun inlineListToMeasureString(inlines: List<MarkdownInline>): String = buildString {
        for (node in inlines) {
            when (node) {
                is MarkdownInline.Text -> append(node.text)
                is MarkdownInline.Bold -> append(inlineListToMeasureString(node.children))
                is MarkdownInline.Italic -> append(inlineListToMeasureString(node.children))
                is MarkdownInline.Strikethrough -> append(inlineListToMeasureString(node.children))
                is MarkdownInline.InlineCode -> append(node.code)
                is MarkdownInline.InlineMath -> append(node.latex)
                is MarkdownInline.Link -> append(inlineListToMeasureString(node.label))
                is MarkdownInline.WikiLink -> append(node.targetTitle)
            }
        }
    }

    private fun normalizeColumnWidths(demand: FloatArray, totalAvailablePt: Float): FloatArray {
        val count = demand.size
        val minCol = min(34f, totalAvailablePt / count.coerceAtLeast(1))
        val result = demand.copyOf()
        val sum = result.sum().coerceAtLeast(1f)
        if (sum > totalAvailablePt) {
            val scale = totalAvailablePt / sum
            for (i in 0 until count) {
                result[i] = max(minCol, result[i] * scale)
            }
            val newSum = result.sum()
            if (newSum > totalAvailablePt && newSum > 0f) {
                val normalize = totalAvailablePt / newSum
                for (i in 0 until count) {
                    result[i] *= normalize
                }
            }
        } else if (sum < totalAvailablePt) {
            val extraPerCol = (totalAvailablePt - sum) / count
            for (i in 0 until count) {
                result[i] += extraPerCol
            }
        }
        return result
    }

    companion object {
        const val FLOW_MARGIN_HORIZONTAL_PT = 24f
        const val FLOW_MARGIN_TOP_PT = 24f
        const val FLOW_BLOCK_GAP_PT = 12f
        private const val BODY_FONT_PT = 11f
        private const val CODE_FONT_PT = 9.5f
        private const val BLOCK_GAP_PT = 7f
        private const val MIN_BLOCK_WIDTH_PT = 80f
    }
}
