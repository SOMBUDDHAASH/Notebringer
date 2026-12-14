package com.notebringer.app.data.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class ShapeSnapRecognizerTest {

    private fun appendDwell(
        points: MutableList<TimedPoint2D>,
        holdMs: Long,
        jitterPt: Float = 1.0f
    ) {
        val last = points.last()
        val steps = 8
        for (i in 1..steps) {
            val dx = if (i % 2 == 0) jitterPt else -jitterPt
            points += TimedPoint2D(
                x = last.x + dx * 0.4f,
                y = last.y - dx * 0.3f,
                elapsedTimeMillis = last.elapsedTimeMillis + (holdMs * i / steps)
            )
        }
    }

    @Test
    fun `fast scribble without terminal hold does not snap`() {
        val pts = (0..25).map { i ->
            TimedPoint2D(i * 10f, 100f + i * 0.2f, elapsedTimeMillis = i * 12L)
        }
        assertNull(ShapeSnapRecognizer.recognize(pts))
    }

    @Test
    fun `held near-horizontal line snaps to exact horizontal`() {
        val pts = mutableListOf<TimedPoint2D>()
        for (i in 0..24) {
            val t = i / 24f
            pts += TimedPoint2D(
                x = 40f + 200f * t,
                y = 120f + 8f * t, // ~2.3 deg tilt (< 6 deg snap tolerance)
                elapsedTimeMillis = i * 15L
            )
        }
        appendDwell(pts, holdMs = 420L)

        val result = ShapeSnapRecognizer.recognize(pts)
        assertTrue("Expected Line, got $result", result is RecognizedShape.Line)
        val line = result as RecognizedShape.Line
        assertTrue(abs(line.end.y - line.start.y) < 0.5f)
    }

    @Test
    fun `held 45 degree line snaps cleanly`() {
        val pts = mutableListOf<TimedPoint2D>()
        for (i in 0..24) {
            val t = i / 24f
            pts += TimedPoint2D(
                x = 50f + 160f * t,
                y = 50f + 165f * t, // ~45.9 deg (< 6 deg tolerance from 45)
                elapsedTimeMillis = i * 15L
            )
        }
        appendDwell(pts, holdMs = 420L)

        val result = ShapeSnapRecognizer.recognize(pts)
        assertTrue("Expected Line, got $result", result is RecognizedShape.Line)
        val line = result as RecognizedShape.Line
        assertEquals(abs(line.end.x - line.start.x), abs(line.end.y - line.start.y), 1.0f)
    }

    @Test
    fun `held closed circle vs elongated ellipse detect accurately`() {
        val circlePts = mutableListOf<TimedPoint2D>()
        for (i in 0..48) {
            val theta = (2.0 * PI * i / 48).toFloat()
            circlePts += TimedPoint2D(
                x = 200f + 65f * cos(theta),
                y = 200f + 68f * sin(theta),
                elapsedTimeMillis = i * 12L
            )
        }
        appendDwell(circlePts, holdMs = 450L)

        val circleRes = ShapeSnapRecognizer.recognize(circlePts)
        assertTrue("Expected Circle, got $circleRes", circleRes is RecognizedShape.Circle)

        val ellipsePts = mutableListOf<TimedPoint2D>()
        for (i in 0..48) {
            val theta = (2.0 * PI * i / 48).toFloat()
            ellipsePts += TimedPoint2D(
                x = 220f + 110f * cos(theta),
                y = 220f + 42f * sin(theta),
                elapsedTimeMillis = i * 12L
            )
        }
        appendDwell(ellipsePts, holdMs = 450L)

        val ellipseRes = ShapeSnapRecognizer.recognize(ellipsePts)
        assertTrue("Expected Ellipse, got $ellipseRes", ellipseRes is RecognizedShape.Ellipse)
    }

    @Test
    fun `held rectangle and square detect cleanly`() {
        fun buildClosedPolyPoints(corners: List<Point2D>): MutableList<TimedPoint2D> {
            val pts = mutableListOf<TimedPoint2D>()
            var elapsed = 0L
            for (i in corners.indices) {
                val a = corners[i]
                val b = corners[(i + 1) % corners.size]
                for (s in 0 until 12) {
                    val t = s / 12f
                    pts += TimedPoint2D(
                        x = a.x + (b.x - a.x) * t,
                        y = a.y + (b.y - a.y) * t,
                        elapsedTimeMillis = elapsed
                    )
                    elapsed += 12L
                }
            }
            pts += TimedPoint2D(corners.first().x + 1f, corners.first().y + 1f, elapsed)
            return pts
        }

        val squarePts = buildClosedPolyPoints(
            listOf(Point2D(50f, 50f), Point2D(140f, 52f), Point2D(139f, 142f), Point2D(49f, 141f))
        )
        appendDwell(squarePts, holdMs = 450L)
        val sqRes = ShapeSnapRecognizer.recognize(squarePts)
        assertTrue("Expected Square Rectangle, got $sqRes", sqRes is RecognizedShape.Rectangle && sqRes.isSquare)

        val rectPts = buildClosedPolyPoints(
            listOf(Point2D(50f, 50f), Point2D(230f, 50f), Point2D(230f, 130f), Point2D(50f, 130f))
        )
        appendDwell(rectPts, holdMs = 450L)
        val rectRes = ShapeSnapRecognizer.recognize(rectPts)
        assertTrue("Expected Non-square Rectangle, got $rectRes", rectRes is RecognizedShape.Rectangle && !rectRes.isSquare)
    }

    @Test
    fun `held triangle detects three corners cleanly`() {
        val corners = listOf(Point2D(150f, 40f), Point2D(230f, 180f), Point2D(70f, 180f))
        val pts = mutableListOf<TimedPoint2D>()
        var tMs = 0L
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            for (s in 0 until 15) {
                val frac = s / 15f
                pts += TimedPoint2D(a.x + (b.x - a.x) * frac, a.y + (b.y - a.y) * frac, tMs)
                tMs += 12L
            }
        }
        pts += TimedPoint2D(corners.first().x, corners.first().y, tMs)
        appendDwell(pts, holdMs = 450L)

        val res = ShapeSnapRecognizer.recognize(pts)
        assertTrue("Expected Triangle, got $res", res is RecognizedShape.Triangle && res.corners.size == 3)
    }

    @Test
    fun `held hooked shaft recognizes arrow`() {
        val pts = mutableListOf<TimedPoint2D>()
        var tMs = 0L
        // Shaft (40, 120) -> (240, 120)
        for (i in 0..20) {
            pts += TimedPoint2D(40f + i * 10f, 120f, tMs)
            tMs += 14L
        }
        // Hooked arrowhead back to (212, 102)
        for (i in 1..6) {
            val f = i / 6f
            pts += TimedPoint2D(240f - 28f * f, 120f - 18f * f, tMs)
            tMs += 14L
        }
        appendDwell(pts, holdMs = 450L)

        val res = ShapeSnapRecognizer.recognize(pts)
        assertTrue("Expected Arrow, got $res", res is RecognizedShape.Arrow)
        val arrow = res as RecognizedShape.Arrow
        assertEquals(240f, arrow.tip.x, 4f)
        assertEquals(120f, arrow.tip.y, 4f)
    }
}
