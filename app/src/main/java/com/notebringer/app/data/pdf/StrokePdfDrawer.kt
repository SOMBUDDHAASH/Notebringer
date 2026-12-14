package com.notebringer.app.data.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.withSave
import androidx.ink.brush.TextureBitmapStore
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.StrokeInput
import com.notebringer.app.data.ink.InkBrushFactory
import com.notebringer.app.data.ink.PersistedStroke
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Renders `androidx.ink` strokes onto `android.graphics.pdf.PdfDocument` canvases via bounded
 * high-DPI horizontal transparent strip bitmaps (`CanvasStrokeRenderer`), ensuring ink meshes and
 * translucent highlighters composite reliably across Android PDF viewers without OOM.
 */
@Singleton
class StrokePdfDrawer @Inject constructor() {

    private val strokeRenderer: CanvasStrokeRenderer by lazy {
        CanvasStrokeRenderer.create(TextureBitmapStore { null })
    }

    private data class StrokeWithBounds(
        val stroke: PersistedStroke,
        val boundsPt: RectF
    )

    fun computeStrokeBoundsPt(persisted: PersistedStroke): RectF? {
        val batch = persisted.stroke.inputs
        if (batch.size <= 0) return null
        val scratch = StrokeInput()
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (i in 0 until batch.size) {
            batch.populate(i, scratch)
            if (scratch.x < minX) minX = scratch.x
            if (scratch.y < minY) minY = scratch.y
            if (scratch.x > maxX) maxX = scratch.x
            if (scratch.y > maxY) maxY = scratch.y
        }
        val pad = (persisted.sizePt * 0.75f).coerceAtLeast(2f)
        return RectF(minX - pad, minY - pad, maxX + pad, maxY + pad)
    }

    /**
     * Draws [strokes] falling inside [sourceRegionPt] (in page/slice-local world PDF points)
     * onto [pdfCanvas] mapped into destination `(destOriginXPt, destOriginYPt)` scaled by
     * [sourceToDestScale].
     *
     * Call twice per region: once with highlighters (`isHighlighterPass = true`), then blocks, then
     * opaque strokes (`isHighlighterPass = false`).
     */
    fun drawStrokesOnPdfCanvas(
        pdfCanvas: Canvas,
        strokes: List<PersistedStroke>,
        sourceRegionPt: RectF,
        destOriginXPt: Float,
        destOriginYPt: Float,
        sourceToDestScale: Float,
        isDarkPaper: Boolean,
        isHighlighterPass: Boolean,
        dpi: Int
    ) {
        if (strokes.isEmpty()) return
        if (sourceRegionPt.width() <= 0f || sourceRegionPt.height() <= 0f || sourceToDestScale <= 0f) return

        val relevant = strokes.mapNotNull { item ->
            if (item.toolType.isHighlighter != isHighlighterPass) return@mapNotNull null
            val bounds = computeStrokeBoundsPt(item) ?: return@mapNotNull null
            if (!RectF.intersects(bounds, sourceRegionPt)) return@mapNotNull null
            StrokeWithBounds(item, bounds)
        }
        if (relevant.isEmpty()) return

        val destWidthPt = sourceRegionPt.width() * sourceToDestScale
        val destHeightPt = sourceRegionPt.height() * sourceToDestScale

        val desiredPxPerDestPt = (dpi.coerceAtLeast(72) / 72f).coerceIn(1f, MAX_EXPORT_SCALE)
        val rasterWidthPx = (destWidthPt * desiredPxPerDestPt).roundToInt().coerceIn(1, MAX_STRIP_WIDTH_PX)
        val pxPerDestPt = rasterWidthPx.toFloat() / destWidthPt.coerceAtLeast(1e-3f)
        val totalRasterHeightPx = ceil(destHeightPt * pxPerDestPt).toInt().coerceAtLeast(1)

        var minSrcY = Float.POSITIVE_INFINITY
        var maxSrcY = Float.NEGATIVE_INFINITY
        for (entry in relevant) {
            if (entry.boundsPt.top < minSrcY) minSrcY = entry.boundsPt.top
            if (entry.boundsPt.bottom > maxSrcY) maxSrcY = entry.boundsPt.bottom
        }
        val clampedSrcTop = minSrcY.coerceIn(sourceRegionPt.top, sourceRegionPt.bottom)
        val clampedSrcBottom = maxSrcY.coerceIn(clampedSrcTop, sourceRegionPt.bottom)
        if (clampedSrcBottom <= clampedSrcTop) return

        val worldToRasterScale = sourceToDestScale * pxPerDestPt
        val unionTopPx = floor((clampedSrcTop - sourceRegionPt.top) * worldToRasterScale)
            .toInt()
            .coerceIn(0, totalRasterHeightPx - 1)
        val unionBottomPx = ceil((clampedSrcBottom - sourceRegionPt.top) * worldToRasterScale)
            .toInt()
            .coerceIn(unionTopPx + 1, totalRasterHeightPx)

        val compositePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            alpha = if (isHighlighterPass && isDarkPaper) 215 else 255
        }
        val strokeToStripMatrix = Matrix()

        var stripTopPx = unionTopPx
        while (stripTopPx < unionBottomPx) {
            val stripBottomPx = minOf(stripTopPx + STRIP_HEIGHT_PX, unionBottomPx)
            val stripH = (stripBottomPx - stripTopPx).coerceAtLeast(1)

            val stripSrcTopPt = sourceRegionPt.top + (stripTopPx / worldToRasterScale)
            val stripSrcBottomPt = sourceRegionPt.top + (stripBottomPx / worldToRasterScale)
            val stripSrcRect = RectF(
                sourceRegionPt.left,
                stripSrcTopPt,
                sourceRegionPt.right,
                stripSrcBottomPt
            )

            val stripStrokes = relevant.filter { RectF.intersects(it.boundsPt, stripSrcRect) }
            if (stripStrokes.isNotEmpty()) {
                val stripBitmap = Bitmap.createBitmap(rasterWidthPx, stripH, Bitmap.Config.ARGB_8888)
                try {
                    stripBitmap.eraseColor(Color.TRANSPARENT)
                    val stripCanvas = Canvas(stripBitmap)

                    strokeToStripMatrix.setScale(worldToRasterScale, worldToRasterScale)
                    strokeToStripMatrix.postTranslate(
                        -sourceRegionPt.left * worldToRasterScale,
                        -sourceRegionPt.top * worldToRasterScale - stripTopPx.toFloat()
                    )

                    for (entry in stripStrokes) {
                        val renderStroke = InkBrushFactory.adaptStrokeForPaper(entry.stroke, isDarkPaper)
                        stripCanvas.withSave {
                            stripCanvas.concat(strokeToStripMatrix)
                            strokeRenderer.draw(stripCanvas, renderStroke, strokeToStripMatrix)
                        }
                    }

                    val dstStripTopPt = destOriginYPt + (stripTopPx / pxPerDestPt)
                    val dstStripBottomPt = destOriginYPt + (stripBottomPx / pxPerDestPt)
                    val dstRect = RectF(
                        destOriginXPt,
                        dstStripTopPt,
                        destOriginXPt + destWidthPt,
                        dstStripBottomPt
                    )
                    pdfCanvas.drawBitmap(stripBitmap, null, dstRect, compositePaint)
                } finally {
                    stripBitmap.recycle()
                }
            }

            stripTopPx = stripBottomPx
        }
    }

    companion object {
        private const val STRIP_HEIGHT_PX = 1024
        private const val MAX_STRIP_WIDTH_PX = 4096
        private const val MAX_EXPORT_SCALE = 4.2f
    }
}
