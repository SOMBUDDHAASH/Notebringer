package com.notebringer.app.data.ink

import androidx.ink.brush.InputToolType
import androidx.ink.strokes.StrokeInput
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class TimedPoint2D(
    val x: Float,
    val y: Float,
    val elapsedTimeMillis: Long
) {
    fun toPoint2D(): Point2D = Point2D(x, y)
}

sealed interface RecognizedShape {
    fun toSampledPoints(stepPt: Float = 2.5f): List<Point2D>

    data class Line(
        val start: Point2D,
        val end: Point2D
    ) : RecognizedShape {
        override fun toSampledPoints(stepPt: Float): List<Point2D> =
            sampleSegment(start, end, stepPt)
    }

    data class Arrow(
        val tail: Point2D,
        val tip: Point2D,
        val wingLeft: Point2D,
        val wingRight: Point2D
    ) : RecognizedShape {
        override fun toSampledPoints(stepPt: Float): List<Point2D> = buildList {
            addAll(sampleSegment(tail, tip, stepPt))
            addAll(sampleSegment(tip, wingLeft, stepPt).drop(1))
            addAll(sampleSegment(wingLeft, tip, stepPt).drop(1))
            addAll(sampleSegment(tip, wingRight, stepPt).drop(1))
        }
    }

    data class Circle(
        val center: Point2D,
        val radius: Float
    ) : RecognizedShape {
        override fun toSampledPoints(stepPt: Float): List<Point2D> {
            val circumference = (2.0 * PI * radius).toFloat().coerceAtLeast(12f)
            val segments = (circumference / stepPt).roundToInt().coerceIn(36, 180)
            return List(segments + 1) { i ->
                val theta = (2.0 * PI * i / segments).toFloat()
                Point2D(
                    x = center.x + radius * cos(theta),
                    y = center.y + radius * sin(theta)
                )
            }
        }
    }

    data class Ellipse(
        val center: Point2D,
        val radiusX: Float,
        val radiusY: Float,
        val rotationRad: Float
    ) : RecognizedShape {
        override fun toSampledPoints(stepPt: Float): List<Point2D> {
            val approxCircumference = (2.0 * PI * sqrt((radiusX * radiusX + radiusY * radiusY) * 0.5)).toFloat()
            val segments = (approxCircumference / stepPt).roundToInt().coerceIn(36, 180)
            val cosR = cos(rotationRad)
            val sinR = sin(rotationRad)
            return List(segments + 1) { i ->
                val theta = (2.0 * PI * i / segments).toFloat()
                val lx = radiusX * cos(theta)
                val ly = radiusY * sin(theta)
                Point2D(
                    x = center.x + lx * cosR - ly * sinR,
                    y = center.y + lx * sinR + ly * cosR
                )
            }
        }
    }

    data class Rectangle(
        val corners: List<Point2D>,
        val isSquare: Boolean
    ) : RecognizedShape {
        override fun toSampledPoints(stepPt: Float): List<Point2D> =
            sampleClosedPolygon(corners, stepPt)
    }

    data class Triangle(
        val corners: List<Point2D>
    ) : RecognizedShape {
        override fun toSampledPoints(stepPt: Float): List<Point2D> =
            sampleClosedPolygon(corners, stepPt)
    }
}

/**
 * Hold-to-snap geometric recognizer for hand-drawn ink strokes in page-local PDF point space.
 *
 * Non-invasively inspects finalized strokes from `InProgressStrokes`: only snaps when the user
 * pauses briefly (`>= 350 ms` within `4.5 pt`) at the end of a stroke spanning at least `24 pt`.
 */
object ShapeSnapRecognizer {

    const val MIN_DWELL_MS = 350L
    const val MAX_DWELL_RADIUS_PT = 4.5f
    const val MIN_STROKE_SPAN_PT = 24f
    private const val MIN_POINTS = 8
    private const val SNAP_ANGLE_TOLERANCE_DEG = 6f

    /**
     * Checks whether [persisted] has a valid terminal dwell and snaps to a geometric primitive if
     * recognized, returning a replacement `PersistedStroke` carrying the original brush and a fresh UUID.
     */
    fun snapStrokeIfHeld(persisted: PersistedStroke): PersistedStroke? {
        val batch = persisted.stroke.inputs
        if (batch.size < MIN_POINTS) return null

        val scratch = StrokeInput()
        var toolType = InputToolType.STYLUS
        var unitLengthCm = 0.03527778f
        val timedPoints = ArrayList<TimedPoint2D>(batch.size)
        for (i in 0 until batch.size) {
            batch.populate(i, scratch)
            if (i == 0) {
                toolType = scratch.toolType
                if (scratch.strokeUnitLengthCm > 0f) {
                    unitLengthCm = scratch.strokeUnitLengthCm
                }
            }
            timedPoints += TimedPoint2D(scratch.x, scratch.y, scratch.elapsedTimeMillis)
        }

        val shape = recognize(timedPoints, persisted.sizePt) ?: return null
        val sampledCoords = shape.toSampledPoints().map { it.x to it.y }
        val rebuilt = InkBrushFactory.rebuildStrokeWithCoordinates(
            points = sampledCoords,
            brush = persisted.stroke.brush,
            toolType = toolType,
            stepMs = 8L,
            defaultPressure = 0.55f,
            strokeUnitLengthCm = unitLengthCm
        ) ?: return null

        return persisted.copy(
            id = UUID.randomUUID().toString(),
            stroke = rebuilt
        )
    }

    /**
     * Returns index in [points] where terminal dwell starts if held >= [MIN_DWELL_MS] within
     * [MAX_DWELL_RADIUS_PT], or null otherwise.
     */
    internal fun findTerminalDwellStartIndex(points: List<TimedPoint2D>): Int? {
        if (points.size < MIN_POINTS) return null
        val endPt = points.last()
        var dwellStart = points.lastIndex

        for (i in points.lastIndex - 1 downTo 0) {
            val d = hypot(points[i].x - endPt.x, points[i].y - endPt.y)
            if (d <= MAX_DWELL_RADIUS_PT) {
                dwellStart = i
            } else {
                break
            }
        }

        val dwellDurationMs = endPt.elapsedTimeMillis - points[dwellStart].elapsedTimeMillis
        return if (dwellDurationMs >= MIN_DWELL_MS && dwellStart >= 3) dwellStart else null
    }

    fun recognize(
        points: List<TimedPoint2D>,
        brushSizePt: Float = 2f
    ): RecognizedShape? {
        val dwellStartIdx = findTerminalDwellStartIndex(points) ?: return null
        val active = points.subList(0, (dwellStartIdx + 1).coerceAtLeast(3)).map { it.toPoint2D() }
        if (active.size < 4) return null

        val bounds = LassoEngine.computePointsBounds(active) ?: return null
        val diag = hypot(bounds.width, bounds.height)
        val perimeter = computePathLength(active)
        if (diag < MIN_STROKE_SPAN_PT || perimeter < MIN_STROKE_SPAN_PT) return null

        val endGap = dist(active.first(), active.last())
        val closedThreshold = max(perimeter * 0.20f, diag * 0.26f)

        return if (endGap <= closedThreshold) {
            recognizeClosedShape(active, diag, perimeter)
        } else {
            recognizeOpenShape(active, brushSizePt)
        }
    }

    private fun recognizeOpenShape(
        active: List<Point2D>,
        brushSizePt: Float
    ): RecognizedShape? {
        // A shallow terminal hook can still look nearly straight over the full stroke.
        // Check for an arrow before allowing the line fit to absorb that geometry.
        recognizeArrow(active, brushSizePt)?.let { return it }

        // Test 2: Pure straight line
        val lineFit = evaluateLineFit(active.first(), active.last(), active)
        if (lineFit.maxPerpRatio <= 0.08f && lineFit.rmsRatio <= 0.045f) {
            val (snappedStart, snappedEnd) = snapLineAngles(active.first(), active.last())
            return RecognizedShape.Line(snappedStart, snappedEnd)
        }

        return null
    }

    private fun recognizeArrow(
        active: List<Point2D>,
        brushSizePt: Float
    ): RecognizedShape? {
        val totalLen = computePathLength(active)
        if (totalLen < MIN_STROKE_SPAN_PT) return null

        var bestTipIdx = -1
        var bestScore = Float.POSITIVE_INFINITY

        val cumLen = FloatArray(active.size)
        for (i in 1 until active.size) {
            cumLen[i] = cumLen[i - 1] + dist(active[i - 1], active[i])
        }

        val minIdx = (active.size * 0.50f).toInt().coerceAtLeast(3)
        val maxIdx = (active.size - 2).coerceAtLeast(minIdx)

        for (k in minIdx..maxIdx) {
            val shaftFrac = cumLen[k] / totalLen
            if (shaftFrac < 0.55f || shaftFrac > 0.93f) continue

            val tail = active.first()
            val tip = active[k]
            val shaftLen = dist(tail, tip)
            if (shaftLen < 20f) continue

            val shaftFit = evaluateLineFit(tail, tip, active.subList(0, k + 1))
            if (shaftFit.rmsRatio > 0.06f || shaftFit.maxPerpRatio > 0.11f) continue

            // Check terminal hook direction relative to shaft vector
            val hookEnd = active.last()
            val hookLen = dist(tip, hookEnd)
            val tailLen = cumLen.last() - cumLen[k]
            if (tailLen < max(6f, shaftLen * 0.08f) || hookLen > shaftLen * 0.55f) continue

            val ux = (tip.x - tail.x) / shaftLen
            val uy = (tip.y - tail.y) / shaftLen
            val hx = (hookEnd.x - tip.x) / hookLen.coerceAtLeast(1f)
            val hy = (hookEnd.y - tip.y) / hookLen.coerceAtLeast(1f)
            val dot = ux * hx + uy * hy
            if (dot > -0.25f) continue // Hook must angle back toward shaft tail

            // Prefer minimal shaft deviation while breaking near-zero ties in favor of the full shaft apex
            val score = shaftFit.rmsRatio * 2f - shaftFrac * 0.015f
            if (score < bestScore) {
                bestScore = score
                bestTipIdx = k
            }
        }

        if (bestTipIdx == -1) return null

        val rawTail = active.first()
        val rawTip = active[bestTipIdx]
        val (snappedTail, snappedTip) = snapLineAngles(rawTail, rawTip)
        val finalShaftLen = dist(snappedTail, snappedTip).coerceAtLeast(1f)
        val dirX = (snappedTip.x - snappedTail.x) / finalShaftLen
        val dirY = (snappedTip.y - snappedTail.y) / finalShaftLen

        val wingLen = min(finalShaftLen * 0.24f, max(10f, 8f + brushSizePt * 1.8f))
        val wingAngleRad = Math.toRadians(150.0) // Backward +/- 30 deg from shaft forward
        val cosA = cos(wingAngleRad).toFloat()
        val sinA = sin(wingAngleRad).toFloat()

        val wingLeft = Point2D(
            x = snappedTip.x + wingLen * (dirX * cosA - dirY * sinA),
            y = snappedTip.y + wingLen * (dirX * sinA + dirY * cosA)
        )
        val wingRight = Point2D(
            x = snappedTip.x + wingLen * (dirX * cosA + dirY * sinA),
            y = snappedTip.y + wingLen * (-dirX * sinA + dirY * cosA)
        )
        return RecognizedShape.Arrow(snappedTail, snappedTip, wingLeft, wingRight)
    }

    private fun recognizeClosedShape(
        active: List<Point2D>,
        diag: Float,
        perimeter: Float
    ): RecognizedShape? {
        val ellipseCandidate = fitEllipseOrCircle(active)
        val polyCorners = extractClosedCorners(active, diag, perimeter)

        val triCandidate = if (polyCorners.size == 3) {
            val err = evaluateClosedPolygonError(active, polyCorners, diag)
            if (err <= 0.09f) RecognizedShape.Triangle(polyCorners) to err else null
        } else {
            null
        }

        val rectCandidate = if (polyCorners.size == 4) {
            val snappedRect = fitRectangle(polyCorners)
            if (snappedRect != null) {
                val err = evaluateClosedPolygonError(active, snappedRect.corners, diag)
                if (err <= 0.095f) snappedRect to err else null
            } else {
                null
            }
        } else {
            null
        }

        // Choose between best polygon and best ellipse/circle by normalized fit error
        val polyBest = listOfNotNull(triCandidate, rectCandidate).minByOrNull { it.second }
        if (polyBest != null) {
            val ellipseErr = ellipseCandidate?.second ?: Float.POSITIVE_INFINITY
            if (polyBest.second <= ellipseErr * 1.05f || ellipseErr > 0.12f) {
                return polyBest.first
            }
        }
        return ellipseCandidate?.first
    }

    private fun fitEllipseOrCircle(points: List<Point2D>): Pair<RecognizedShape, Float>? {
        if (points.size < 6) return null
        val meanX = points.map { it.x }.average().toFloat()
        val meanY = points.map { it.y }.average().toFloat()

        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (p in points) {
            val dx = (p.x - meanX).toDouble()
            val dy = (p.y - meanY).toDouble()
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        val theta = (0.5 * atan2(2.0 * sxy, sxx - syy)).toFloat()
        val cosT = cos(theta)
        val sinT = sin(theta)

        var minU = Float.POSITIVE_INFINITY
        var maxU = Float.NEGATIVE_INFINITY
        var minV = Float.POSITIVE_INFINITY
        var maxV = Float.NEGATIVE_INFINITY

        for (p in points) {
            val dx = p.x - meanX
            val dy = p.y - meanY
            val u = dx * cosT + dy * sinT
            val v = -dx * sinT + dy * cosT
            if (u < minU) minU = u
            if (u > maxU) maxU = u
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }

        val cxLocal = (minU + maxU) * 0.5f
        val cyLocal = (minV + maxV) * 0.5f
        val center = Point2D(
            x = meanX + cxLocal * cosT - cyLocal * sinT,
            y = meanY + cxLocal * sinT + cyLocal * cosT
        )
        val rx = ((maxU - minU) * 0.5f).coerceAtLeast(4f)
        val ry = ((maxV - minV) * 0.5f).coerceAtLeast(4f)

        var sqErrSum = 0.0
        for (p in points) {
            val dx = p.x - center.x
            val dy = p.y - center.y
            val u = dx * cosT + dy * sinT
            val v = -dx * sinT + dy * cosT
            val normR = hypot(u / rx, v / ry)
            val diff = normR - 1.0
            sqErrSum += diff * diff
        }
        val rms = sqrt(sqErrSum / points.size).toFloat()
        if (rms > 0.17f) return null

        val ratio = max(rx, ry) / min(rx, ry).coerceAtLeast(1f)
        return if (ratio <= 1.18f) {
            val radius = (rx + ry) * 0.5f
            RecognizedShape.Circle(center, radius) to rms
        } else {
            // Snap nearly-horizontal / vertical ellipse orientation cleanly within 6 deg
            val deg = Math.toDegrees(theta.toDouble()).toFloat()
            val snappedDeg = snapAngleDegIfClose(deg, 90f)
            RecognizedShape.Ellipse(center, rx, ry, Math.toRadians(snappedDeg.toDouble()).toFloat()) to rms
        }
    }

    private fun extractClosedCorners(
        points: List<Point2D>,
        diag: Float,
        perimeter: Float
    ): List<Point2D> {
        val cx = points.map { it.x }.average().toFloat()
        val cy = points.map { it.y }.average().toFloat()
        val center = Point2D(cx, cy)

        // Start polygon simplification at the vertex farthest from centroid (reliably picks a real corner)
        val startIdx = points.indices.maxByOrNull { dist(points[it], center) } ?: 0
        val reordered = buildList(points.size + 1) {
            for (offset in points.indices) {
                add(points[(startIdx + offset) % points.size])
            }
            add(points[startIdx])
        }

        val epsilon = max(diag * 0.07f, perimeter * 0.025f)
        val simplified = rdpSimplify(reordered, epsilon).dropLast(1).toMutableList()

        // Merge closing / consecutive vertices closer than corner threshold
        var merged = true
        while (merged && simplified.size > 3) {
            merged = false
            for (i in simplified.indices) {
                val next = (i + 1) % simplified.size
                if (dist(simplified[i], simplified[next]) < diag * 0.12f) {
                    val avg = Point2D(
                        (simplified[i].x + simplified[next].x) * 0.5f,
                        (simplified[i].y + simplified[next].y) * 0.5f
                    )
                    simplified[i] = avg
                    simplified.removeAt(next)
                    merged = true
                    break
                }
            }
        }

        // Remove shallow nearly-collinear vertices (> 160 deg interior angle)
        var pruned = true
        while (pruned && simplified.size > 3) {
            pruned = false
            for (i in simplified.indices) {
                val prev = simplified[(i - 1 + simplified.size) % simplified.size]
                val curr = simplified[i]
                val next = simplified[(i + 1) % simplified.size]
                val angle = cornerAngleDeg(prev, curr, next)
                if (angle > 158f) {
                    simplified.removeAt(i)
                    pruned = true
                    break
                }
            }
        }
        return simplified
    }

    private fun fitRectangle(corners: List<Point2D>): RecognizedShape.Rectangle? {
        if (corners.size != 4) return null
        for (i in 0 until 4) {
            val prev = corners[(i + 3) % 4]
            val curr = corners[i]
            val next = corners[(i + 1) % 4]
            val angle = cornerAngleDeg(prev, curr, next)
            if (abs(angle - 90f) > 22f) return null
        }

        val cx = corners.map { it.x }.average().toFloat()
        val cy = corners.map { it.y }.average().toFloat()

        // Determine dominant edge angle from edge 0->1
        val edge0AngleDeg = Math.toDegrees(
            atan2((corners[1].y - corners[0].y).toDouble(), (corners[1].x - corners[0].x).toDouble())
        ).toFloat()
        val snappedDeg = snapAngleDegIfClose(edge0AngleDeg, 90f)
        val rad = Math.toRadians(snappedDeg.toDouble()).toFloat()
        val ux = cos(rad)
        val uy = sin(rad)
        val vx = -uy
        val vy = ux

        val w01 = dist(corners[0], corners[1])
        val w23 = dist(corners[2], corners[3])
        val h12 = dist(corners[1], corners[2])
        val h30 = dist(corners[3], corners[0])
        var w = (w01 + w23) * 0.5f
        var h = (h12 + h30) * 0.5f
        val ratio = max(w, h) / min(w, h).coerceAtLeast(1f)
        val isSquare = ratio <= 1.14f
        if (isSquare) {
            val side = (w + h) * 0.5f
            w = side
            h = side
        }

        // Preserve clockwise/CCW winding sign along perpendicular axis v
        val d03x = corners[3].x - corners[0].x
        val d03y = corners[3].y - corners[0].y
        val signV = if (d03x * vx + d03y * vy >= 0f) 1f else -1f

        val halfW = w * 0.5f
        val halfH = h * 0.5f * signV
        val snappedCorners = listOf(
            Point2D(cx - ux * halfW - vx * halfH, cy - uy * halfW - vy * halfH),
            Point2D(cx + ux * halfW - vx * halfH, cy + uy * halfW - vy * halfH),
            Point2D(cx + ux * halfW + vx * halfH, cy + uy * halfW + vy * halfH),
            Point2D(cx - ux * halfW + vx * halfH, cy - uy * halfW + vy * halfH)
        )
        return RecognizedShape.Rectangle(snappedCorners, isSquare)
    }

    private fun evaluateClosedPolygonError(
        points: List<Point2D>,
        corners: List<Point2D>,
        diag: Float
    ): Float {
        if (corners.size < 3 || points.isEmpty()) return Float.POSITIVE_INFINITY
        var sqErr = 0.0
        for (p in points) {
            var minDist = Float.POSITIVE_INFINITY
            for (i in corners.indices) {
                val a = corners[i]
                val b = corners[(i + 1) % corners.size]
                val d = distancePointToSegment(p, a, b)
                if (d < minDist) minDist = d
            }
            sqErr += (minDist * minDist).toDouble()
        }
        return (sqrt(sqErr / points.size) / diag.coerceAtLeast(1f)).toFloat()
    }

    private data class LineFitMetrics(
        val rmsRatio: Float,
        val maxPerpRatio: Float
    )

    private fun evaluateLineFit(
        start: Point2D,
        end: Point2D,
        points: List<Point2D>
    ): LineFitMetrics {
        val len = dist(start, end).coerceAtLeast(1f)
        var maxDist = 0f
        var sqSum = 0.0
        for (p in points) {
            val d = distancePointToSegment(p, start, end)
            if (d > maxDist) maxDist = d
            sqSum += (d * d).toDouble()
        }
        val rms = sqrt(sqSum / points.size.coerceAtLeast(1)).toFloat()
        return LineFitMetrics(
            rmsRatio = rms / len,
            maxPerpRatio = maxDist / len
        )
    }

    private fun snapLineAngles(start: Point2D, end: Point2D): Pair<Point2D, Point2D> {
        val len = dist(start, end).coerceAtLeast(1f)
        val rawDeg = Math.toDegrees(atan2((end.y - start.y).toDouble(), (end.x - start.x).toDouble())).toFloat()
        val snappedDeg = snapAngleDegIfClose(rawDeg, 45f)
        val rad = Math.toRadians(snappedDeg.toDouble()).toFloat()
        return start to Point2D(
            x = start.x + len * cos(rad),
            y = start.y + len * sin(rad)
        )
    }

    private fun snapAngleDegIfClose(deg: Float, stepDeg: Float): Float {
        val nearest = (deg / stepDeg).roundToInt() * stepDeg
        return if (abs(deg - nearest) <= SNAP_ANGLE_TOLERANCE_DEG) nearest else deg
    }

    private fun rdpSimplify(points: List<Point2D>, epsilon: Float): List<Point2D> {
        if (points.size < 3) return points
        var maxDist = 0f
        var index = 0
        val first = points.first()
        val last = points.last()

        for (i in 1 until points.lastIndex) {
            val d = distancePointToSegment(points[i], first, last)
            if (d > maxDist) {
                maxDist = d
                index = i
            }
        }
        return if (maxDist > epsilon) {
            val left = rdpSimplify(points.subList(0, index + 1), epsilon)
            val right = rdpSimplify(points.subList(index, points.size), epsilon)
            left.dropLast(1) + right
        } else {
            listOf(first, last)
        }
    }

    private fun cornerAngleDeg(prev: Point2D, curr: Point2D, next: Point2D): Float {
        val ux = prev.x - curr.x
        val uy = prev.y - curr.y
        val vx = next.x - curr.x
        val vy = next.y - curr.y
        val lu = hypot(ux, uy).coerceAtLeast(1e-5f)
        val lv = hypot(vx, vy).coerceAtLeast(1e-5f)
        val cosTheta = ((ux * vx + uy * vy) / (lu * lv)).coerceIn(-1f, 1f)
        return Math.toDegrees(kotlin.math.acos(cosTheta.toDouble())).toFloat()
    }

    private fun distancePointToSegment(p: Point2D, a: Point2D, b: Point2D): Float {
        val vx = b.x - a.x
        val vy = b.y - a.y
        val lenSq = vx * vx + vy * vy
        if (lenSq <= 1e-6f) return dist(p, a)
        val t = (((p.x - a.x) * vx + (p.y - a.y) * vy) / lenSq).coerceIn(0f, 1f)
        return hypot(p.x - (a.x + t * vx), p.y - (a.y + t * vy))
    }

    private fun computePathLength(points: List<Point2D>): Float {
        var total = 0f
        for (i in 1 until points.size) {
            total += dist(points[i - 1], points[i])
        }
        return total
    }

    private fun dist(a: Point2D, b: Point2D): Float = hypot(b.x - a.x, b.y - a.y)
}

private fun sampleSegment(start: Point2D, end: Point2D, stepPt: Float): List<Point2D> {
    val len = hypot(end.x - start.x, end.y - start.y)
    val steps = (len / stepPt).roundToInt().coerceAtLeast(2)
    return List(steps + 1) { i ->
        val t = i.toFloat() / steps.toFloat()
        Point2D(
            x = start.x + (end.x - start.x) * t,
            y = start.y + (end.y - start.y) * t
        )
    }
}

private fun sampleClosedPolygon(corners: List<Point2D>, stepPt: Float): List<Point2D> {
    if (corners.isEmpty()) return emptyList()
    return buildList {
        for (i in corners.indices) {
            val a = corners[i]
            val b = corners[(i + 1) % corners.size]
            val edgePts = sampleSegment(a, b, stepPt)
            if (i == 0) addAll(edgePts) else addAll(edgePts.drop(1))
        }
    }
}
