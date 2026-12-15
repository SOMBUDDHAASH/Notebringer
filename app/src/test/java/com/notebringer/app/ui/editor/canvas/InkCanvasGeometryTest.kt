package com.notebringer.app.ui.editor.canvas

import androidx.compose.ui.geometry.Offset
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.ui.editor.viewport.ViewportTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class InkCanvasGeometryTest {

    private fun sampleMixedPages(): List<PageEntity> = listOf(
        PageEntity(id = "p0", noteId = "n1", pageIndex = 0, widthPt = 595.28f, heightPt = 841.89f),
        PageEntity(id = "p1", noteId = "n1", pageIndex = 1, widthPt = 419.53f, heightPt = 595.28f),
        PageEntity(id = "p2", noteId = "n1", pageIndex = 2, widthPt = 792.0f, heightPt = 612.0f)
    )

    @Test
    fun `overlayPx to documentPt to pageLocalPt to pageBoxPx to overlayPx round-trips within 0_01px`() {
        val pages = sampleMixedPages()
        val zooms = listOf(0.75f, 1.0f, 2.75f)
        val modes = listOf(PageMode.PAGED, PageMode.INFINITE)
        val pans = listOf(-185.5f, 112.25f)

        for (mode in modes) {
            for (zoom in zooms) {
                for (panX in pans) {
                    val layout = InkCanvasGeometry.computeLayout(
                        pages = pages,
                        pageMode = mode,
                        viewportWidthPx = 1400f,
                        horizontalPaddingPx = 28f,
                        pageGapPx = 36f,
                        userZoom = zoom,
                        panXPx = panX,
                        scrollYPx = 420.75f
                    )
                    val overlayToDocMatrix = ViewportTransform.buildComposeOverlayToDocMatrix(
                        docOriginXPx = layout.docOriginXPx,
                        docOriginYPx = layout.docOriginYPx,
                        scalePxPerPt = layout.effectiveScalePxPerPt
                    )
                    val docToOverlayMatrix = ViewportTransform.buildComposeDocToOverlayMatrix(
                        docOriginXPx = layout.docOriginXPx,
                        docOriginYPx = layout.docOriginYPx,
                        scalePxPerPt = layout.effectiveScalePxPerPt
                    )

                    for (pageIndex in listOf(0, 2)) {
                        val metric = layout.pages[pageIndex]
                        val samplePageLocalPts = listOf(
                            Offset(24f, 36f),
                            Offset(metric.page.widthPt * 0.5f, metric.page.heightPt * 0.5f),
                            Offset(metric.page.widthPt - 18f, metric.page.heightPt - 22f)
                        )
                        for (expectedLocalPt in samplePageLocalPts) {
                            // Anchor point on page in current overlay space
                            val startPageBoxPx = InkCanvasGeometry.pagePtToPageBoxPx(expectedLocalPt, layout)
                            val startOverlayPx = InkCanvasGeometry.pageBoxPxToOverlayPx(startPageBoxPx, metric)

                            // 1) Wet-ink path: overlayPx -> documentPt (via pointerEventToWorldTransform)
                            val matrixDocPt = overlayToDocMatrix.map(startOverlayPx)
                            val helperDocPt = InkCanvasGeometry.overlayPxToDocumentPt(startOverlayPx, layout)
                            assertEquals(helperDocPt.x, matrixDocPt.x, 1e-2f)
                            assertEquals(helperDocPt.y, matrixDocPt.y, 1e-2f)

                            // Target page resolution by document coordinate
                            val resolvedMetric = InkCanvasGeometry.findPageMetricForDocumentPoint(
                                layout = layout,
                                docYpt = matrixDocPt.y
                            )
                            assertNotNull(resolvedMetric)
                            assertEquals(metric.page.id, resolvedMetric!!.page.id)

                            // 2) onStrokesFinished path: documentPt -> pageLocalPt (subtract docLeftPt/docTopPt only)
                            val pageLocalPt = InkCanvasGeometry.documentPtToPagePt(matrixDocPt, resolvedMetric)
                            assertEquals(expectedLocalPt.x, pageLocalPt.x, 1e-2f)
                            assertEquals(expectedLocalPt.y, pageLocalPt.y, 1e-2f)

                            // Also verify unified overlayPxToPagePt helper matches identically
                            val directPagePt = InkCanvasGeometry.overlayPxToPagePt(
                                overlayPx = startOverlayPx,
                                metric = resolvedMetric,
                                layout = layout
                            )
                            assertEquals(pageLocalPt.x, directPagePt.x, 1e-2f)
                            assertEquals(pageLocalPt.y, directPagePt.y, 1e-2f)

                            // 3) Dry-ink inside per-page Box: pageLocalPt -> pageBoxPx -> overlayPx
                            val roundTripBoxPx = InkCanvasGeometry.pagePtToPageBoxPx(pageLocalPt, layout)
                            val roundTripOverlayPx = InkCanvasGeometry.pageBoxPxToOverlayPx(roundTripBoxPx, resolvedMetric)

                            assertEquals(startOverlayPx.x, roundTripOverlayPx.x, 0.01f)
                            assertEquals(startOverlayPx.y, roundTripOverlayPx.y, 0.01f)

                            // Verify docToOverlayMatrix agrees with pageBox origin math
                            val viaDocMatrixOverlayPx = docToOverlayMatrix.map(matrixDocPt)
                            assertEquals(startOverlayPx.x, viaDocMatrixOverlayPx.x, 0.01f)
                            assertEquals(startOverlayPx.y, viaDocMatrixOverlayPx.y, 0.01f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `transformPinchViewport keeps pinch centroid anchored even when zooming from 1x landscape single page`() {
        val singlePage = listOf(
            PageEntity(id = "p0", noteId = "n1", pageIndex = 0, widthPt = 792f, heightPt = 612f)
        )
        val viewportW = 1280f
        val viewportH = 900f
        val hPad = 24f
        val gap = 36f
        val centroid = Offset(920f, 680f)

        val beforeLayout = InkCanvasGeometry.computeLayout(
            pages = singlePage,
            pageMode = PageMode.PAGED,
            viewportWidthPx = viewportW,
            horizontalPaddingPx = hPad,
            pageGapPx = gap,
            userZoom = 1.0f,
            panXPx = 0f,
            scrollYPx = 0f
        )
        val beforeDocPt = InkCanvasGeometry.overlayPxToDocumentPt(centroid, beforeLayout)

        val pinch = InkCanvasGeometry.transformPinchViewport(
            pages = singlePage,
            pageMode = PageMode.PAGED,
            viewportWidthPx = viewportW,
            viewportHeightPx = viewportH,
            horizontalPaddingPx = hPad,
            pageGapPx = gap,
            prevZoom = 1.0f,
            prevPanXPx = 0f,
            prevScrollYPt = 0f,
            zoomDelta = 2.0f,
            panDeltaPx = Offset.Zero,
            centroidPx = centroid
        )

        val fitScale = ((viewportW - 2f * hPad) / singlePage.first().widthPt)
        val afterScale = fitScale * pinch.nextZoom
        val afterLayout = InkCanvasGeometry.computeLayout(
            pages = singlePage,
            pageMode = PageMode.PAGED,
            viewportWidthPx = viewportW,
            horizontalPaddingPx = hPad,
            pageGapPx = gap,
            userZoom = pinch.nextZoom,
            panXPx = pinch.nextPanXPx,
            scrollYPx = pinch.nextScrollYPt * afterScale
        )
        val afterOverlayPx = InkCanvasGeometry.documentPtToOverlayPx(beforeDocPt, afterLayout)

        assertEquals(2.0f, pinch.nextZoom, 1e-3f)
        assertEquals(centroid.x, afterOverlayPx.x, 0.1f)
        assertEquals(centroid.y, afterOverlayPx.y, 0.1f)
    }

    @Test
    fun `cross page transfer assigns target page and converts coordinates to page local points`() {
        val pages = sampleMixedPages()
        val layout = InkCanvasGeometry.computeLayout(
            pages = pages,
            pageMode = PageMode.INFINITE,
            viewportWidthPx = 1200f,
            horizontalPaddingPx = 24f,
            pageGapPx = 0f,
            userZoom = 1f,
            panXPx = 0f,
            scrollYPx = 0f
        )
        val source = layout.pages[0]
        val target = layout.pages[1]
        val moved = CrossPageBlockTransfer.resolve(
            source = source,
            pages = layout.pages,
            xPt = 150f,
            yPt = source.page.heightPt + 30f,
            widthPt = 120f,
            heightPt = 60f
        )

        assertEquals(target.page.id, moved.pageId)
        assertEquals(150f + source.docLeftPt - target.docLeftPt, moved.xPt, 0.01f)
        assertEquals(30f, moved.yPt, 0.01f)
    }
}
