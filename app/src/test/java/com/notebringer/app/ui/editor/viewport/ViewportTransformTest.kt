package com.notebringer.app.ui.editor.viewport

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewportTransformTest {

    @Test
    fun `pageToScreen and screenToPage round-trip accurately across zoom and pan`() {
        val zooms = listOf(0.5f, 1.0f, 1.75f, 3.2f, 5.0f)
        val testPoints = listOf(
            Offset(0f, 0f),
            Offset(123.45f, 456.78f),
            Offset(595.28f, 841.89f)
        )

        for (zoom in zooms) {
            val transform = ViewportTransform(
                pageWidthPt = 595.28f,
                pageHeightPt = 841.89f,
                viewportWidthPx = 1200f,
                horizontalPaddingPx = 24f,
                userZoom = zoom,
                pageOriginXPx = -140f,
                pageOriginYPx = 88.5f
            )
            for (pt in testPoints) {
                val screen = transform.pageToScreen(pt)
                val back = transform.screenToPage(screen)
                assertEquals(pt.x, back.x, 1e-3f)
                assertEquals(pt.y, back.y, 1e-3f)
            }
        }
    }

    @Test
    fun `zoom clamps between 0_5x and 5_0x`() {
        val low = ViewportTransform(595f, 842f, 1000f, userZoom = 0.1f)
        val high = ViewportTransform(595f, 842f, 1000f, userZoom = 12.0f)
        assertEquals(0.5f, low.clampedZoom, 1e-4f)
        assertEquals(5.0f, high.clampedZoom, 1e-4f)
    }

    @Test
    fun `resize recomputes fitScale proportionally without changing userZoom`() {
        val portrait = ViewportTransform(595.28f, 841.89f, viewportWidthPx = 1080f, userZoom = 1.5f)
        val splitTablet = ViewportTransform(595.28f, 841.89f, viewportWidthPx = 720f, userZoom = 1.5f)

        assertEquals(1.5f, portrait.clampedZoom, 1e-4f)
        assertEquals(1.5f, splitTablet.clampedZoom, 1e-4f)
        assertEquals(1080f, portrait.fitScalePxPerPt * 595.28f, 1e-2f)
        assertEquals(720f, splitTablet.fitScalePxPerPt * 595.28f, 1e-2f)
    }

    @Test
    fun `docToOverlay and overlayToDoc matrices invert cleanly across zooms and origins`() {
        val scales = listOf(0.75f, 1.0f, 2.75f)
        val origins = listOf(
            Offset(36f, 24f),
            Offset(-214.5f, -512.25f),
            Offset(180f, -90.5f)
        )
        val testDocs = listOf(
            Offset(0f, 0f),
            Offset(150.25f, 412.75f),
            Offset(595.28f, 1720.5f)
        )

        for (scale in scales) {
            for (origin in origins) {
                val docToOverlay = ViewportTransform.buildComposeDocToOverlayMatrix(
                    docOriginXPx = origin.x,
                    docOriginYPx = origin.y,
                    scalePxPerPt = scale
                )
                val overlayToDoc = ViewportTransform.buildComposeOverlayToDocMatrix(
                    docOriginXPx = origin.x,
                    docOriginYPx = origin.y,
                    scalePxPerPt = scale
                )
                for (docPt in testDocs) {
                    val overlayPx = docToOverlay.map(docPt)
                    val roundTripDoc = overlayToDoc.map(overlayPx)
                    assertEquals(docPt.x, roundTripDoc.x, 1e-3f)
                    assertEquals(docPt.y, roundTripDoc.y, 1e-3f)
                }
            }
        }
    }
}
