package com.notebringer.app.ui.editor.canvas

import androidx.compose.ui.geometry.Offset
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PageMode
import kotlin.math.abs

data class PageLayoutMetric(
    val page: PageEntity,
    val index: Int,
    /** Top-left of this page in Document PDF-point space anchored at Page 0's left/top. */
    val docTopPt: Float,
    val docLeftPt: Float,
    /** Top-left of this page in current viewport pixel coordinates. */
    val originXPx: Float,
    val originYPx: Float,
    val widthPx: Float,
    val heightPx: Float
) {
    val bottomPx: Float get() = originYPx + heightPx
    val rightPx: Float get() = originXPx + widthPx
}

data class DocumentLayoutSnapshot(
    val pages: List<PageLayoutMetric>,
    val fitScalePxPerPt: Float,
    val effectiveScalePxPerPt: Float,
    val docOriginXPx: Float,
    val docOriginYPx: Float,
    val totalDocHeightPx: Float,
    val maxPageWidthPx: Float
)

object InkCanvasGeometry {

    fun computeLayout(
        pages: List<PageEntity>,
        pageMode: PageMode,
        viewportWidthPx: Float,
        horizontalPaddingPx: Float,
        pageGapPx: Float,
        userZoom: Float,
        panXPx: Float,
        scrollYPx: Float
    ): DocumentLayoutSnapshot {
        if (pages.isEmpty()) {
            return DocumentLayoutSnapshot(
                pages = emptyList(),
                fitScalePxPerPt = 1f,
                effectiveScalePxPerPt = 1f,
                docOriginXPx = 0f,
                docOriginYPx = 0f,
                totalDocHeightPx = 0f,
                maxPageWidthPx = 0f
            )
        }

        val referenceWidthPt = pages.maxOf { it.widthPt }.coerceAtLeast(1f)
        val availableWidth = (viewportWidthPx - 2f * horizontalPaddingPx).coerceAtLeast(1f)
        val fitScale = availableWidth / referenceWidthPt
        val scale = fitScale * userZoom

        val gapPx = if (pageMode == PageMode.PAGED) pageGapPx else 0f
        val topOuterPadPx = if (pageMode == PageMode.PAGED) pageGapPx * 0.75f else 0f
        val baseCenterOriginX = (viewportWidthPx - referenceWidthPt * scale) * 0.5f + panXPx

        var cursorYPx = topOuterPadPx - scrollYPx
        var cursorDocYPt = 0f
        val metrics = ArrayList<PageLayoutMetric>(pages.size)

        for ((idx, page) in pages.withIndex()) {
            val wPx = page.widthPt * scale
            val hPx = page.heightPt * scale
            val pageLeftOffsetPx = ((referenceWidthPt - page.widthPt) * 0.5f) * scale
            val originX = baseCenterOriginX + pageLeftOffsetPx
            val docLeftPt = (referenceWidthPt - page.widthPt) * 0.5f

            metrics += PageLayoutMetric(
                page = page,
                index = idx,
                docTopPt = cursorDocYPt,
                docLeftPt = docLeftPt,
                originXPx = originX,
                originYPx = cursorYPx,
                widthPx = wPx,
                heightPx = hPx
            )

            cursorYPx += hPx + gapPx
            cursorDocYPt += page.heightPt + (gapPx / scale.coerceAtLeast(1e-4f))
        }

        val totalHeightPx = if (pages.isEmpty()) {
            0f
        } else {
            val last = metrics.last()
            (last.originYPx + scrollYPx) + last.heightPx + topOuterPadPx
        }

        return DocumentLayoutSnapshot(
            pages = metrics,
            fitScalePxPerPt = fitScale,
            effectiveScalePxPerPt = scale,
            docOriginXPx = baseCenterOriginX,
            docOriginYPx = topOuterPadPx - scrollYPx,
            totalDocHeightPx = totalHeightPx,
            maxPageWidthPx = referenceWidthPt * scale
        )
    }

    fun overlayPxToDocumentPt(
        overlayPx: Offset,
        layout: DocumentLayoutSnapshot
    ): Offset {
        val scale = layout.effectiveScalePxPerPt.coerceAtLeast(1e-4f)
        return Offset(
            x = (overlayPx.x - layout.docOriginXPx) / scale,
            y = (overlayPx.y - layout.docOriginYPx) / scale
        )
    }

    fun documentPtToOverlayPx(
        docPt: Offset,
        layout: DocumentLayoutSnapshot
    ): Offset {
        val scale = layout.effectiveScalePxPerPt.coerceAtLeast(1e-4f)
        return Offset(
            x = layout.docOriginXPx + docPt.x * scale,
            y = layout.docOriginYPx + docPt.y * scale
        )
    }

    fun documentPtToPagePt(
        docPt: Offset,
        metric: PageLayoutMetric
    ): Offset = Offset(
        x = docPt.x - metric.docLeftPt,
        y = docPt.y - metric.docTopPt
    )

    fun pagePtToPageBoxPx(
        pagePt: Offset,
        layout: DocumentLayoutSnapshot
    ): Offset {
        val scale = layout.effectiveScalePxPerPt.coerceAtLeast(1e-4f)
        return Offset(
            x = pagePt.x * scale,
            y = pagePt.y * scale
        )
    }

    fun pageBoxPxToOverlayPx(
        pageBoxPx: Offset,
        metric: PageLayoutMetric
    ): Offset = Offset(
        x = metric.originXPx + pageBoxPx.x,
        y = metric.originYPx + pageBoxPx.y
    )

    fun overlayPxToPagePt(
        overlayPx: Offset,
        metric: PageLayoutMetric,
        layout: DocumentLayoutSnapshot
    ): Offset = documentPtToPagePt(
        docPt = overlayPxToDocumentPt(overlayPx, layout),
        metric = metric
    )

    fun findPageMetricForScreenPoint(
        layout: DocumentLayoutSnapshot,
        screenPx: Offset
    ): PageLayoutMetric? {
        if (layout.pages.isEmpty()) return null
        layout.pages.firstOrNull { metric ->
            screenPx.y >= metric.originYPx && screenPx.y <= metric.bottomPx
        }?.let { return it }
        return layout.pages.minByOrNull { metric ->
            val centerY = metric.originYPx + metric.heightPx * 0.5f
            abs(screenPx.y - centerY)
        }
    }

    fun findPageMetricForDocumentPoint(
        layout: DocumentLayoutSnapshot,
        docYpt: Float
    ): PageLayoutMetric? {
        if (layout.pages.isEmpty()) return null
        layout.pages.firstOrNull { metric ->
            docYpt >= metric.docTopPt && docYpt <= metric.docTopPt + metric.page.heightPt
        }?.let { return it }
        return layout.pages.minByOrNull { metric ->
            val centerY = metric.docTopPt + metric.page.heightPt * 0.5f
            abs(docYpt - centerY)
        }
    }

    /**
     * Extracts the first input point and maximum Y coordinate of a `Stroke` in its current space.
     */
    fun measureStrokeAnchorAndMaxY(stroke: Stroke): Pair<Offset, Float> {
        val batch = stroke.inputs
        if (batch.size == 0) return Offset.Zero to 0f
        val scratch = StrokeInput()
        batch.populate(0, scratch)
        val anchor = Offset(scratch.x, scratch.y)
        var maxY = scratch.y
        for (i in 1 until batch.size) {
            batch.populate(i, scratch)
            if (scratch.y > maxY) maxY = scratch.y
        }
        return anchor to maxY
    }

    /**
     * Shifts all `StrokeInput` coordinates by `(-offsetX, -offsetY)` and builds a new immutable
     * `Stroke` in page-local PDF points using `targetBrush`.
     */
    fun shiftStrokeToPageLocal(
        sourceStroke: Stroke,
        targetBrush: androidx.ink.brush.Brush,
        pageDocLeftPt: Float,
        pageDocTopPt: Float
    ): Stroke? {
        val batch = sourceStroke.inputs
        if (batch.size == 0) return null
        val shifted = MutableStrokeInputBatch()
        val scratch = StrokeInput()
        for (i in 0 until batch.size) {
            batch.populate(i, scratch)
            shifted.add(
                type = scratch.toolType,
                x = scratch.x - pageDocLeftPt,
                y = scratch.y - pageDocTopPt,
                elapsedTimeMillis = scratch.elapsedTimeMillis,
                strokeUnitLengthCm = scratch.strokeUnitLengthCm,
                pressure = scratch.pressure,
                tiltRadians = scratch.tiltRadians,
                orientationRadians = scratch.orientationRadians
            )
        }
        return Stroke(targetBrush, shifted)
    }
}
