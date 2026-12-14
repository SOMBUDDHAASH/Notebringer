package com.notebringer.app.data.ink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LassoEngineTest {

    @Test
    fun `isPointInPolygon accurately classifies convex square`() {
        val square = listOf(
            Point2D(0f, 0f),
            Point2D(100f, 0f),
            Point2D(100f, 100f),
            Point2D(0f, 100f)
        )

        assertTrue(LassoEngine.isPointInPolygon(50f, 50f, square))
        assertTrue(LassoEngine.isPointInPolygon(1f, 99f, square))
        assertFalse(LassoEngine.isPointInPolygon(-5f, 50f, square))
        assertFalse(LassoEngine.isPointInPolygon(120f, 20f, square))
        assertFalse(LassoEngine.isPointInPolygon(50f, 105f, square))
    }

    @Test
    fun `isPointInPolygon accurately handles concave L-shaped polygon`() {
        val lShape = listOf(
            Point2D(0f, 0f),
            Point2D(100f, 0f),
            Point2D(100f, 40f),
            Point2D(40f, 40f),
            Point2D(40f, 100f),
            Point2D(0f, 100f)
        )

        assertTrue(LassoEngine.isPointInPolygon(20f, 20f, lShape))
        assertTrue(LassoEngine.isPointInPolygon(80f, 20f, lShape))
        assertTrue(LassoEngine.isPointInPolygon(20f, 80f, lShape))
        // Notch region (70, 70) lies inside outer bounding box but OUTSIDE the concave L polygon
        assertFalse(LassoEngine.isPointInPolygon(70f, 70f, lShape))
    }

    @Test
    fun `shouldSelectPointCloud enforces half points or centroid threshold and rejects non intersecting`() {
        val lasso = listOf(
            Point2D(100f, 100f),
            Point2D(200f, 100f),
            Point2D(200f, 200f),
            Point2D(100f, 200f)
        )

        val mostlyInside = listOf(
            Point2D(120f, 150f),
            Point2D(150f, 150f),
            Point2D(180f, 150f),
            Point2D(210f, 150f)
        )
        assertTrue(LassoEngine.shouldSelectPointCloud(mostlyInside, lasso))

        val mostlyOutside = listOf(
            Point2D(50f, 150f),
            Point2D(70f, 150f),
            Point2D(85f, 150f),
            Point2D(115f, 150f)
        )
        assertFalse(LassoEngine.shouldSelectPointCloud(mostlyOutside, lasso))

        val distant = listOf(
            Point2D(300f, 300f),
            Point2D(350f, 350f)
        )
        assertFalse(LassoEngine.shouldSelectPointCloud(distant, lasso))
    }
}
