package com.notebringer.app.data.pdf

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.util.Log
import androidx.core.graphics.withSave
import com.notebringer.app.data.ink.PersistedStroke
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.ui.editor.canvas.PaperTemplateRenderer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PageExportSnapshot(
    val page: PageEntity,
    val strokes: List<PersistedStroke>,
    val blocks: List<ContentBlockEntity>
)

data class NoteExportSnapshot(
    val note: NoteEntity,
    val pages: List<PageExportSnapshot>,
    val systemInDarkTheme: Boolean,
    val amoledDarkPaper: Boolean,
    val invertPdfInDarkPaper: Boolean
)

/**
 * High-fidelity multi-layer PDF exporter compositing:
 * 1. Imported PDF background (`RENDER_MODE_FOR_PRINT`) OR paper fill + template lines
 * 2. Highlighter ink strokes (behind text/blocks and opaque ink)
 * 3. Vector Markdown / high-DPI KaTeX math / syntax-highlighted code / tables / images
 * 4. Opaque ink strokes (pen, fountain pen, marker) rendered on top
 *
 * Handles exact page sizing, A4/Letter fitting, smart pagination for `PageMode.INFINITE` notes,
 * continuous stitched export (within PDF 1.7's `14_400 pt` ceiling), and print-friendly theming.
 */
@Singleton
class PdfExportEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pdfBackgroundRenderer: PdfBackgroundRenderer,
    private val blockPdfRenderer: OffscreenBlockPdfRenderer,
    private val strokePdfDrawer: StrokePdfDrawer
) {

    private data class PositionedFlowBlock(
        val topPt: Float,
        val leftPt: Float,
        val prepared: OffscreenBlockPdfRenderer.PreparedPdfBlock
    )

    private data class PositionedFloatingBlock(
        val leftPt: Float,
        val topPt: Float,
        val zIndex: Int,
        val prepared: OffscreenBlockPdfRenderer.PreparedPdfBlock
    )

    private data class PreparedSourcePage(
        val snapshot: PageExportSnapshot,
        val template: PaperTemplate,
        val palette: ExportSurfacePalette,
        val flowBlocks: List<PositionedFlowBlock>,
        val floatingBlocks: List<PositionedFloatingBlock>,
        val maxContentBottomPt: Float
    )

    suspend fun export(
        noteSnapshot: NoteExportSnapshot,
        options: ExportPdfOptions,
        currentPageIndex: Int,
        outputStream: OutputStream,
        onProgress: (ExportProgress) -> Unit = {}
    ): ExportResult = withContext(Dispatchers.IO) {
        val allPages = noteSnapshot.pages.sortedBy { it.page.pageIndex }
        if (allPages.isEmpty()) {
            return@withContext ExportResult.Error("This note has no pages to export.")
        }

        val selectedIndices = when (options.pageRangeMode) {
            PageRangeMode.ALL -> allPages.indices.toList()
            PageRangeMode.CURRENT -> listOf(currentPageIndex.coerceIn(0, allPages.lastIndex))
            PageRangeMode.CUSTOM -> {
                when (val parsed = PageRangeParser.parse(options.pageRangeInput, allPages.size)) {
                    is PageRangeParseResult.Valid -> parsed.zeroBasedIndices
                    is PageRangeParseResult.Error -> return@withContext ExportResult.Error(parsed.reason)
                }
            }
        }
        val selectedPages = selectedIndices.map { allPages[it] }

        val latexSnapshotter = OffscreenLatexSnapshotter(context)
        val pdfDocument = PdfDocument()

        try {
            onProgress(ExportProgress(0, selectedPages.size, "Preparing layout & math..."))
            val preparedPages = prepareSelectedPages(
                noteSnapshot = noteSnapshot,
                selectedPages = selectedPages,
                options = options,
                latexSnapshotter = latexSnapshotter
            )

            coroutineContext.ensureActive()

            val exportedPageCount = when {
                options.paperSize == ExportPaperSize.CONTINUOUS -> {
                    exportContinuousPages(
                        note = noteSnapshot.note,
                        invertPdf = !options.printFriendly && noteSnapshot.invertPdfInDarkPaper,
                        preparedPages = preparedPages,
                        options = options,
                        pdfDocument = pdfDocument,
                        onProgress = onProgress
                    )
                }

                noteSnapshot.note.pageMode == PageMode.INFINITE &&
                    (options.paperSize == ExportPaperSize.A4 || options.paperSize == ExportPaperSize.LETTER) -> {
                    exportInfinitePaginated(
                        note = noteSnapshot.note,
                        invertPdf = !options.printFriendly && noteSnapshot.invertPdfInDarkPaper,
                        preparedPages = preparedPages,
                        options = options,
                        pdfDocument = pdfDocument,
                        onProgress = onProgress
                    )
                }

                else -> {
                    exportIndividualPages(
                        note = noteSnapshot.note,
                        invertPdf = !options.printFriendly && noteSnapshot.invertPdfInDarkPaper,
                        preparedPages = preparedPages,
                        options = options,
                        pdfDocument = pdfDocument,
                        onProgress = onProgress
                    )
                }
            }

            coroutineContext.ensureActive()
            onProgress(ExportProgress(exportedPageCount, exportedPageCount, "Finalizing PDF..."))
            pdfDocument.writeTo(outputStream)
            outputStream.flush()
            ExportResult.Success(exportedPageCount)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            Log.e(TAG, "PDF export failed", t)
            ExportResult.Error(t.localizedMessage ?: "PDF export failed unexpectedly.")
        } finally {
            latexSnapshotter.close()
            pdfDocument.close()
        }
    }

    private suspend fun prepareSelectedPages(
        noteSnapshot: NoteExportSnapshot,
        selectedPages: List<PageExportSnapshot>,
        options: ExportPdfOptions,
        latexSnapshotter: OffscreenLatexSnapshotter
    ): List<PreparedSourcePage> {
        val result = mutableListOf<PreparedSourcePage>()
        for (sp in selectedPages) {
            coroutineContext.ensureActive()
            val page = sp.page
            val theme = page.paperThemeOverride ?: noteSnapshot.note.paperTheme
            val template = page.templateOverride ?: noteSnapshot.note.defaultTemplate
            val palette = PdfExportThemeResolver.resolve(
                pageTheme = theme,
                systemInDarkTheme = noteSnapshot.systemInDarkTheme,
                amoledDarkPaper = noteSnapshot.amoledDarkPaper,
                printFriendly = options.printFriendly
            )

            val flowWidthPt = (page.widthPt - OffscreenBlockPdfRenderer.FLOW_MARGIN_HORIZONTAL_PT * 2f)
                .coerceAtLeast(120f)
            val rawFlow = sp.blocks
                .filter { it.placement == BlockPlacement.FLOW }
                .sortedBy { it.zIndex }
            val rawFloating = sp.blocks
                .filter { it.placement == BlockPlacement.FLOATING }
                .sortedBy { it.zIndex }

            val preparedFlow = mutableListOf<PositionedFlowBlock>()
            var flowY = OffscreenBlockPdfRenderer.FLOW_MARGIN_TOP_PT
            for (block in rawFlow) {
                coroutineContext.ensureActive()
                val prep = blockPdfRenderer.prepareBlock(
                    block = block,
                    availableWidthPt = flowWidthPt,
                    palette = palette,
                    dpi = options.quality.dpi,
                    latexSnapshotter = latexSnapshotter
                )
                preparedFlow += PositionedFlowBlock(
                    topPt = flowY,
                    leftPt = OffscreenBlockPdfRenderer.FLOW_MARGIN_HORIZONTAL_PT,
                    prepared = prep
                )
                flowY += prep.measuredHeightPt + OffscreenBlockPdfRenderer.FLOW_BLOCK_GAP_PT
            }

            val preparedFloating = mutableListOf<PositionedFloatingBlock>()
            for (block in rawFloating) {
                coroutineContext.ensureActive()
                val prep = blockPdfRenderer.prepareBlock(
                    block = block,
                    availableWidthPt = block.widthPt,
                    palette = palette,
                    dpi = options.quality.dpi,
                    latexSnapshotter = latexSnapshotter
                )
                preparedFloating += PositionedFloatingBlock(
                    leftPt = block.xPt,
                    topPt = block.yPt,
                    zIndex = block.zIndex,
                    prepared = prep
                )
            }

            var contentMaxBottom = 0f
            if (page.backgroundPdfPageIndex != null) {
                contentMaxBottom = page.heightPt
            }
            for (fb in preparedFlow) {
                contentMaxBottom = max(contentMaxBottom, fb.topPt + fb.prepared.measuredHeightPt)
            }
            for (fl in preparedFloating) {
                contentMaxBottom = max(contentMaxBottom, fl.topPt + fl.prepared.measuredHeightPt)
            }
            for (st in sp.strokes) {
                val sb = strokePdfDrawer.computeStrokeBoundsPt(st) ?: continue
                contentMaxBottom = max(contentMaxBottom, sb.bottom)
            }

            result += PreparedSourcePage(
                snapshot = sp,
                template = template,
                palette = palette,
                flowBlocks = preparedFlow,
                floatingBlocks = preparedFloating,
                maxContentBottomPt = contentMaxBottom
            )
        }
        return result
    }

    private suspend fun exportIndividualPages(
        note: NoteEntity,
        invertPdf: Boolean,
        preparedPages: List<PreparedSourcePage>,
        options: ExportPdfOptions,
        pdfDocument: PdfDocument,
        onProgress: (ExportProgress) -> Unit
    ): Int {
        val total = preparedPages.size
        preparedPages.forEachIndexed { idx, sp ->
            coroutineContext.ensureActive()
            onProgress(ExportProgress(idx, total, "Exporting page ${idx + 1} of $total..."))

            val page = sp.snapshot.page
            val targetW = options.paperSize.widthPt ?: page.widthPt
            val targetH = options.paperSize.heightPt ?: page.heightPt

            val scale = if (options.paperSize == ExportPaperSize.ORIGINAL) {
                1f
            } else {
                min(
                    targetW / page.widthPt.coerceAtLeast(1f),
                    targetH / page.heightPt.coerceAtLeast(1f)
                )
            }
            val offsetX = (targetW - page.widthPt * scale) * 0.5f
            val offsetY = (targetH - page.heightPt * scale) * 0.5f

            val pageInfo = PdfDocument.PageInfo.Builder(
                targetW.roundToInt().coerceAtLeast(1),
                targetH.roundToInt().coerceAtLeast(1),
                idx + 1
            ).create()

            val pdfPage = pdfDocument.startPage(pageInfo)
            try {
                val canvas = pdfPage.canvas
                canvas.drawColor(sp.palette.paperPalette.backgroundColorArgb)

                val pageRegion = RectF(0f, 0f, page.widthPt, page.heightPt)
                drawSourcePageSlice(
                    canvas = canvas,
                    note = note,
                    sp = sp,
                    sourceRegionPt = pageRegion,
                    destOriginXPt = offsetX,
                    destOriginYPt = offsetY,
                    sourceToDestScale = scale,
                    options = options,
                    invertPdf = invertPdf
                )
            } finally {
                pdfDocument.finishPage(pdfPage)
            }
        }
        onProgress(ExportProgress(total, total, "Completed $total page(s)"))
        return total
    }

    private suspend fun exportInfinitePaginated(
        note: NoteEntity,
        invertPdf: Boolean,
        preparedPages: List<PreparedSourcePage>,
        options: ExportPdfOptions,
        pdfDocument: PdfDocument,
        onProgress: (ExportProgress) -> Unit
    ): Int {
        val targetW = options.paperSize.widthPt ?: PageEntity(noteId = note.id, pageIndex = 0).widthPt
        val targetH = options.paperSize.heightPt ?: PageEntity(noteId = note.id, pageIndex = 0).heightPt
        val marginV = INFINITE_PAGE_MARGIN_PT
        val printableTargetH = (targetH - marginV * 2f).coerceAtLeast(72f)

        val refWidthPt = preparedPages.first().snapshot.page.widthPt.coerceAtLeast(72f)
        val scale = targetW / refWidthPt
        val printableSourceH = printableTargetH / scale

        data class StitchedEntry(
            val source: PreparedSourcePage,
            val globalTopPt: Float,
            val globalBottomPt: Float
        )

        val stitched = mutableListOf<StitchedEntry>()
        val keepSpans = mutableListOf<KeepTogetherSpan>()
        var cursorY = 0f
        var globalMaxUsedBottom = 0f

        for (sp in preparedPages) {
            val top = cursorY
            val bottom = top + sp.snapshot.page.heightPt
            stitched += StitchedEntry(sp, top, bottom)
            if (sp.maxContentBottomPt > 0f) {
                globalMaxUsedBottom = max(globalMaxUsedBottom, top + sp.maxContentBottomPt)
            }

            // Collect block KeepTogetherSpans in global stitched Y coordinates
            for (fb in sp.flowBlocks) {
                val fbGlobalTop = top + fb.topPt
                fb.prepared.keepTogetherSpansRelativePt.forEach { rel ->
                    keepSpans += KeepTogetherSpan(
                        topPt = fbGlobalTop + rel.topPt,
                        bottomPt = fbGlobalTop + rel.bottomPt,
                        priority = rel.priority
                    )
                }
            }
            for (fl in sp.floatingBlocks) {
                val flGlobalTop = top + fl.topPt
                val flGlobalBottom = flGlobalTop + fl.prepared.measuredHeightPt
                keepSpans += KeepTogetherSpan(flGlobalTop, flGlobalBottom, KeepTogetherPriority.MEDIUM)
                fl.prepared.keepTogetherSpansRelativePt.forEach { rel ->
                    keepSpans += KeepTogetherSpan(
                        topPt = flGlobalTop + rel.topPt,
                        bottomPt = flGlobalTop + rel.bottomPt,
                        priority = rel.priority
                    )
                }
            }
            for (st in sp.snapshot.strokes) {
                val sb = strokePdfDrawer.computeStrokeBoundsPt(st) ?: continue
                keepSpans += KeepTogetherSpan(
                    topPt = top + sb.top,
                    bottomPt = top + sb.bottom,
                    priority = KeepTogetherPriority.MEDIUM
                )
            }

            cursorY = bottom
        }

        // Trim empty tail space beyond the final authored stroke/block/PDF slide so a mostly empty
        // infinite canvas does not append unnecessary trailing blank pages.
        val effectiveHeightPt = if (globalMaxUsedBottom <= 0f) {
            min(cursorY, printableSourceH)
        } else {
            val paddedContentEnd = globalMaxUsedBottom + 28f
            max(paddedContentEnd, min(cursorY, printableSourceH)).coerceAtMost(cursorY)
        }

        val slices = SmartPaginationPlanner.plan(
            totalHeightPt = effectiveHeightPt,
            printableHeightPt = printableSourceH,
            spans = keepSpans
        ).ifEmpty { listOf(PageSlice(0f, printableSourceH.coerceAtMost(cursorY))) }

        val total = slices.size
        slices.forEachIndexed { sliceIdx, slice ->
            coroutineContext.ensureActive()
            onProgress(ExportProgress(sliceIdx, total, "Exporting page ${sliceIdx + 1} of $total..."))

            val sliceH = (slice.endYPt - slice.startYPt).coerceAtLeast(1f)
            val pageInfo = PdfDocument.PageInfo.Builder(
                targetW.roundToInt().coerceAtLeast(1),
                targetH.roundToInt().coerceAtLeast(1),
                sliceIdx + 1
            ).create()

            val pdfPage = pdfDocument.startPage(pageInfo)
            try {
                val canvas = pdfPage.canvas
                val bgPalette = stitched.first().source.palette
                canvas.drawColor(bgPalette.paperPalette.backgroundColorArgb)

                canvas.withSave {
                    val clipBottom = (marginV + sliceH * scale).coerceAtMost(targetH - marginV)
                    canvas.clipRect(0f, marginV, targetW, clipBottom)

                    for (entry in stitched) {
                        if (entry.globalBottomPt <= slice.startYPt || entry.globalTopPt >= slice.endYPt) {
                            continue
                        }
                        val localStart = max(0f, slice.startYPt - entry.globalTopPt)
                        val localEnd = min(entry.source.snapshot.page.heightPt, slice.endYPt - entry.globalTopPt)
                        if (localEnd <= localStart) continue

                        val destY = marginV + (entry.globalTopPt + localStart - slice.startYPt) * scale
                        val pageRegion = RectF(
                            0f,
                            localStart,
                            entry.source.snapshot.page.widthPt,
                            localEnd
                        )
                        drawSourcePageSlice(
                            canvas = canvas,
                            note = note,
                            sp = entry.source,
                            sourceRegionPt = pageRegion,
                            destOriginXPt = 0f,
                            destOriginYPt = destY,
                            sourceToDestScale = scale,
                            options = options,
                            invertPdf = invertPdf
                        )
                    }
                }
            } finally {
                pdfDocument.finishPage(pdfPage)
            }
        }
        onProgress(ExportProgress(total, total, "Completed $total page(s)"))
        return total
    }

    private suspend fun exportContinuousPages(
        note: NoteEntity,
        invertPdf: Boolean,
        preparedPages: List<PreparedSourcePage>,
        options: ExportPdfOptions,
        pdfDocument: PdfDocument,
        onProgress: (ExportProgress) -> Unit
    ): Int {
        val canvasWidthPt = preparedPages.maxOf { it.snapshot.page.widthPt }.coerceAtLeast(72f)
        data class StitchedEntry(
            val source: PreparedSourcePage,
            val globalTopPt: Float,
            val globalBottomPt: Float
        )

        val stitched = mutableListOf<StitchedEntry>()
        val boundarySpans = mutableListOf<KeepTogetherSpan>()
        var cursorY = 0f
        for (sp in preparedPages) {
            val top = cursorY
            val bottom = top + sp.snapshot.page.heightPt
            stitched += StitchedEntry(sp, top, bottom)
            for (fb in sp.flowBlocks) {
                val fbTop = top + fb.topPt
                fb.prepared.keepTogetherSpansRelativePt.forEach {
                    boundarySpans += KeepTogetherSpan(fbTop + it.topPt, fbTop + it.bottomPt, it.priority)
                }
            }
            for (fl in sp.floatingBlocks) {
                boundarySpans += KeepTogetherSpan(
                    top + fl.topPt,
                    top + fl.topPt + fl.prepared.measuredHeightPt,
                    KeepTogetherPriority.MEDIUM
                )
            }
            cursorY = bottom
        }

        // PDF 1.7 enforces a hard 14,400 pt max dimension per page; split very long continuous notes safely.
        val slices = SmartPaginationPlanner.plan(
            totalHeightPt = cursorY,
            printableHeightPt = MAX_PDF_17_DIMENSION_PT,
            spans = boundarySpans,
            searchWindowRatio = 0.08f
        ).ifEmpty { listOf(PageSlice(0f, cursorY.coerceIn(1f, MAX_PDF_17_DIMENSION_PT))) }

        val total = slices.size
        slices.forEachIndexed { idx, slice ->
            coroutineContext.ensureActive()
            onProgress(ExportProgress(idx, total, "Exporting continuous sheet ${idx + 1} of $total..."))

            val sliceH = (slice.endYPt - slice.startYPt).coerceIn(1f, MAX_PDF_17_DIMENSION_PT)
            val pageInfo = PdfDocument.PageInfo.Builder(
                canvasWidthPt.roundToInt().coerceAtLeast(1),
                ceil(sliceH).toInt().coerceIn(1, MAX_PDF_17_DIMENSION_PT.toInt()),
                idx + 1
            ).create()

            val pdfPage = pdfDocument.startPage(pageInfo)
            try {
                val canvas = pdfPage.canvas
                canvas.drawColor(stitched.first().source.palette.paperPalette.backgroundColorArgb)

                for (entry in stitched) {
                    if (entry.globalBottomPt <= slice.startYPt || entry.globalTopPt >= slice.endYPt) {
                        continue
                    }
                    val localStart = max(0f, slice.startYPt - entry.globalTopPt)
                    val localEnd = min(entry.source.snapshot.page.heightPt, slice.endYPt - entry.globalTopPt)
                    if (localEnd <= localStart) continue

                    val destY = entry.globalTopPt + localStart - slice.startYPt
                    val offsetX = (canvasWidthPt - entry.source.snapshot.page.widthPt) * 0.5f
                    val pageRegion = RectF(
                        0f,
                        localStart,
                        entry.source.snapshot.page.widthPt,
                        localEnd
                    )
                    drawSourcePageSlice(
                        canvas = canvas,
                        note = note,
                        sp = entry.source,
                        sourceRegionPt = pageRegion,
                        destOriginXPt = offsetX,
                        destOriginYPt = destY,
                        sourceToDestScale = 1f,
                        options = options,
                        invertPdf = invertPdf
                    )
                }
            } finally {
                pdfDocument.finishPage(pdfPage)
            }
        }
        onProgress(ExportProgress(total, total, "Completed $total continuous sheet(s)"))
        return total
    }

    private suspend fun drawSourcePageSlice(
        canvas: Canvas,
        note: NoteEntity,
        sp: PreparedSourcePage,
        sourceRegionPt: RectF,
        destOriginXPt: Float,
        destOriginYPt: Float,
        sourceToDestScale: Float,
        options: ExportPdfOptions,
        invertPdf: Boolean
    ) {
        val page = sp.snapshot.page
        val sliceWidthPt = sourceRegionPt.width()
        val sliceHeightPt = sourceRegionPt.height()
        if (sliceWidthPt <= 0f || sliceHeightPt <= 0f) return

        val destRect = RectF(
            destOriginXPt,
            destOriginYPt,
            destOriginXPt + sliceWidthPt * sourceToDestScale,
            destOriginYPt + sliceHeightPt * sourceToDestScale
        )

        canvas.withSave {
            canvas.clipRect(destRect)

            // PASS 1: Imported PDF background OR Paper Template
            val pdfPageIdx = page.backgroundPdfPageIndex
            val pdfRelPath = note.sourcePdfRelativePath
            if (pdfPageIdx != null && !pdfRelPath.isNullOrBlank()) {
                val pxPerPt = OffscreenLatexSnapshotter.effectiveScaleForDpi(options.quality.dpi)
                val fullTargetW = (page.widthPt * sourceToDestScale * pxPerPt).roundToInt().coerceIn(64, 3200)
                val fullTargetH = (page.heightPt * sourceToDestScale * pxPerPt).roundToInt().coerceIn(64, 3200)
                val pdfBitmap = pdfBackgroundRenderer.renderExactForExport(
                    relativePath = pdfRelPath,
                    pageIndex = pdfPageIdx,
                    targetWidthPx = fullTargetW,
                    targetHeightPx = fullTargetH
                )
                if (pdfBitmap != null && !pdfBitmap.isRecycled) {
                    try {
                        val fullPageDest = RectF(
                            destOriginXPt,
                            destOriginYPt - sourceRegionPt.top * sourceToDestScale,
                            destOriginXPt + page.widthPt * sourceToDestScale,
                            destOriginYPt + (page.heightPt - sourceRegionPt.top) * sourceToDestScale
                        )
                        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                            if (invertPdf && sp.palette.isDarkSurface) {
                                colorFilter = PdfBackgroundRenderer.luminanceInversionColorFilter
                            }
                        }
                        canvas.drawBitmap(pdfBitmap, null, fullPageDest, paint)
                    } finally {
                        pdfBitmap.recycle()
                    }
                }
            } else {
                canvas.withSave {
                    canvas.translate(destOriginXPt, destOriginYPt - sourceRegionPt.top * sourceToDestScale)
                    canvas.scale(sourceToDestScale, sourceToDestScale)
                    val effectiveTemplate = if (options.includeBackgroundTemplate) {
                        sp.template
                    } else {
                        PaperTemplate.BLANK
                    }
                    PaperTemplateRenderer.drawTemplateOnNativeCanvas(
                        canvas = canvas,
                        widthPt = page.widthPt,
                        heightPt = page.heightPt,
                        scalePxPerPt = 1f,
                        template = effectiveTemplate,
                        palette = sp.palette.paperPalette
                    )
                }
            }

            // PASS 2: Highlighter ink strokes (behind blocks & opaque ink)
            strokePdfDrawer.drawStrokesOnPdfCanvas(
                pdfCanvas = canvas,
                strokes = sp.snapshot.strokes,
                sourceRegionPt = sourceRegionPt,
                destOriginXPt = destOriginXPt,
                destOriginYPt = destOriginYPt,
                sourceToDestScale = sourceToDestScale,
                isDarkPaper = sp.palette.isDarkSurface,
                isHighlighterPass = true,
                dpi = options.quality.dpi
            )

            // PASS 3: Content blocks (FLOW first, then FLOATING by zIndex)
            canvas.withSave {
                canvas.translate(destOriginXPt, destOriginYPt - sourceRegionPt.top * sourceToDestScale)
                canvas.scale(sourceToDestScale, sourceToDestScale)
                for (fb in sp.flowBlocks) {
                    val bBottom = fb.topPt + fb.prepared.measuredHeightPt
                    if (bBottom < sourceRegionPt.top || fb.topPt > sourceRegionPt.bottom) continue
                    fb.prepared.draw(canvas, fb.leftPt, fb.topPt)
                }
                for (fl in sp.floatingBlocks) {
                    val bBottom = fl.topPt + fl.prepared.measuredHeightPt
                    if (bBottom < sourceRegionPt.top || fl.topPt > sourceRegionPt.bottom) continue
                    fl.prepared.draw(canvas, fl.leftPt, fl.topPt)
                }
            }

            // PASS 4: Opaque ink strokes (on top of blocks & highlighters)
            strokePdfDrawer.drawStrokesOnPdfCanvas(
                pdfCanvas = canvas,
                strokes = sp.snapshot.strokes,
                sourceRegionPt = sourceRegionPt,
                destOriginXPt = destOriginXPt,
                destOriginYPt = destOriginYPt,
                sourceToDestScale = sourceToDestScale,
                isDarkPaper = sp.palette.isDarkSurface,
                isHighlighterPass = false,
                dpi = options.quality.dpi
            )
        }
    }

    companion object {
        private const val TAG = "PdfExportEngine"
        private const val INFINITE_PAGE_MARGIN_PT = 28f
        private const val MAX_PDF_17_DIMENSION_PT = 14_400f
    }
}
