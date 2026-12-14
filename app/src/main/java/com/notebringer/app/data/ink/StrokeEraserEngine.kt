package com.notebringer.app.data.ink

import androidx.compose.ui.geometry.Offset
import androidx.ink.geometry.AffineTransform
import androidx.ink.geometry.Intersection.intersects
import androidx.ink.geometry.MutableParallelogram
import androidx.ink.geometry.MutableSegment
import androidx.ink.geometry.MutableVec
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import java.util.UUID
import kotlin.math.hypot

data class PartialEraseOutcome(
    val replacedStroke: PersistedStroke,
    val replacementStrokes: List<PersistedStroke>
)

/**
 * Performs geometric whole-stroke and partial-area erasing in page-local PDF point space.
 */
object StrokeEraserEngine {

    fun findWholeStrokeHits(
        strokes: List<PersistedStroke>,
        startPt: Offset,
        endPt: Offset,
        eraserRadiusPt: Float
    ): List<PersistedStroke> {
        if (strokes.isEmpty()) return emptyList()
        val swept = buildSweptParallelogram(startPt, endPt, eraserRadiusPt)
        return strokes.filter { persisted ->
            persisted.stroke.shape.intersects(swept, AffineTransform.IDENTITY)
        }
    }

    fun splitIntersectingStrokes(
        strokes: List<PersistedStroke>,
        startPt: Offset,
        endPt: Offset,
        eraserRadiusPt: Float
    ): List<PartialEraseOutcome> {
        if (strokes.isEmpty()) return emptyList()
        val swept = buildSweptParallelogram(startPt, endPt, eraserRadiusPt)
        val outcomes = mutableListOf<PartialEraseOutcome>()

        for (persisted in strokes) {
            if (!persisted.stroke.shape.intersects(swept, AffineTransform.IDENTITY)) {
                continue
            }

            val batch = persisted.stroke.inputs
            if (batch.size == 0) continue

            val effectiveHitRadius = eraserRadiusPt + (persisted.sizePt * 0.45f)
            val survivingRuns = mutableListOf<MutableList<StrokeInput>>()
            var currentRun = mutableListOf<StrokeInput>()

            var prevInput: StrokeInput? = null
            for (i in 0 until batch.size) {
                val input = StrokeInput()
                batch.populate(i, input)

                val pointErased = distancePointToSegment(
                    px = input.x,
                    py = input.y,
                    ax = startPt.x,
                    ay = startPt.y,
                    bx = endPt.x,
                    by = endPt.y
                ) <= effectiveHitRadius

                val segmentCrossesEraser = prevInput?.let { prev ->
                    // Subdivide long fast-drawn stroke segments so eraser doesn't skip across gaps
                    val segDist = segmentsClosestDistance(
                        prev.x, prev.y, input.x, input.y,
                        startPt.x, startPt.y, endPt.x, endPt.y
                    )
                    segDist <= effectiveHitRadius
                } ?: false

                if (pointErased || (!pointErased && segmentCrossesEraser && currentRun.isNotEmpty())) {
                    if (currentRun.isNotEmpty()) {
                        survivingRuns += currentRun
                        currentRun = mutableListOf()
                    }
                    // If only the connecting segment crossed without hitting `input` itself, start a new run at `input`
                    if (!pointErased) {
                        currentRun.add(input)
                    }
                } else {
                    currentRun.add(input)
                }
                prevInput = input
            }

            if (currentRun.isNotEmpty()) {
                survivingRuns += currentRun
            }

            // Only emit replacement if at least one point was actually removed
            val totalSurvivingPoints = survivingRuns.sumOf { it.size }
            if (totalSurvivingPoints == batch.size && survivingRuns.size == 1) {
                continue
            }

            val replacements = survivingRuns.mapNotNull { run ->
                if (run.isEmpty()) return@mapNotNull null
                val newBatch = MutableStrokeInputBatch()
                val baseElapsed = run.first().elapsedTimeMillis
                var lastElapsed = -1L
                for (pt in run) {
                    val normalizedTime = (pt.elapsedTimeMillis - baseElapsed).coerceAtLeast(lastElapsed + 1L)
                    lastElapsed = normalizedTime
                    newBatch.addOrThrow(
                        type = pt.toolType,
                        x = pt.x,
                        y = pt.y,
                        elapsedTimeMillis = normalizedTime,
                        strokeUnitLengthCm = pt.strokeUnitLengthCm,
                        pressure = pt.pressure,
                        tiltRadians = pt.tiltRadians,
                        orientationRadians = pt.orientationRadians
                    )
                }
                val newStroke = Stroke(persisted.stroke.brush, newBatch)
                persisted.copy(
                    id = UUID.randomUUID().toString(),
                    stroke = newStroke
                )
            }

            outcomes += PartialEraseOutcome(
                replacedStroke = persisted,
                replacementStrokes = replacements
            )
        }
        return outcomes
    }

    private fun buildSweptParallelogram(
        startPt: Offset,
        endPt: Offset,
        radiusPt: Float
    ): MutableParallelogram {
        val dx = endPt.x - startPt.x
        val dy = endPt.y - startPt.y
        val adjustedEnd = if (dx * dx + dy * dy < 1e-4f) {
            MutableVec(startPt.x + 0.05f, startPt.y + 0.05f)
        } else {
            MutableVec(endPt.x, endPt.y)
        }
        val segment = MutableSegment(MutableVec(startPt.x, startPt.y), adjustedEnd)
        return MutableParallelogram().populateFromSegmentAndPadding(
            segment,
            radiusPt.coerceAtLeast(1f)
        )
    }

    internal fun distancePointToSegment(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float
    ): Float {
        val vx = bx - ax
        val vy = by - ay
        val lenSq = vx * vx + vy * vy
        if (lenSq <= 1e-6f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * vx + (py - ay) * vy) / lenSq).coerceIn(0f, 1f)
        val projX = ax + t * vx
        val projY = ay + t * vy
        return hypot(px - projX, py - projY)
    }

    private fun segmentsClosestDistance(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float
    ): Float {
        if (segmentsIntersect(ax, ay, bx, by, cx, cy, dx, dy)) return 0f
        return minOf(
            distancePointToSegment(ax, ay, cx, cy, dx, dy),
            distancePointToSegment(bx, by, cx, cy, dx, dy),
            distancePointToSegment(cx, cy, ax, ay, bx, by),
            distancePointToSegment(dx, dy, ax, ay, bx, by)
        )
    }

    private fun segmentsIntersect(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float
    ): Boolean {
        fun ccw(px: Float, py: Float, qx: Float, qy: Float, rx: Float, ry: Float): Float =
            (qy - py) * (rx - qx) - (qx - px) * (ry - qy)

        val d1 = ccw(cx, cy, dx, dy, ax, ay)
        val d2 = ccw(cx, cy, dx, dy, bx, by)
        val d3 = ccw(ax, ay, bx, by, cx, cy)
        val d4 = ccw(ax, ay, bx, by, dx, dy)
        return ((d1 > 0f && d2 < 0f) || (d1 < 0f && d2 > 0f)) &&
            ((d3 > 0f && d4 < 0f) || (d3 < 0f && d4 > 0f))
    }
}
