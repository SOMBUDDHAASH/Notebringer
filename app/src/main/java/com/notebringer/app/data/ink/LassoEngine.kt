package com.notebringer.app.data.ink

import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class Point2D(
    val x: Float,
    val y: Float
)

data class Bounds2D(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun intersects(other: Bounds2D): Boolean =
        left <= other.right && right >= other.left && top <= other.bottom && bottom >= other.top

    fun padded(padPt: Float): Bounds2D = Bounds2D(
        left = left - padPt,
        top = top - padPt,
        right = right + padPt,
        bottom = bottom + padPt
    )
}

/**
 * Pure page-local PDF-point geometry & immutable `androidx.ink.strokes.Stroke` transformation
 * helpers for freehand Lasso selection, translation, proportional resizing, recoloring, and
 * duplication.
 */
object LassoEngine {

    /**
     * Ray-casting point-in-polygon check supporting both convex and concave polygons.
     */
    fun isPointInPolygon(px: Float, py: Float, polygon: List<Point2D>): Boolean {
        if (polygon.size < 3) return false
        var inside = false
        var j = polygon.lastIndex
        for (i in polygon.indices) {
            val pi = polygon[i]
            val pj = polygon[j]
            val crossesY = (pi.y > py) != (pj.y > py)
            if (crossesY) {
                val denom = pj.y - pi.y
                if (abs(denom) > 1e-7f) {
                    val xIntersect = (pj.x - pi.x) * (py - pi.y) / denom + pi.x
                    if (px < xIntersect) {
                        inside = !inside
                    }
                }
            }
            j = i
        }
        return inside
    }

    fun computePointsBounds(points: List<Point2D>, padPt: Float = 0f): Bounds2D? {
        if (points.isEmpty()) return null
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (pt in points) {
            if (pt.x < minX) minX = pt.x
            if (pt.y < minY) minY = pt.y
            if (pt.x > maxX) maxX = pt.x
            if (pt.y > maxY) maxY = pt.y
        }
        return Bounds2D(
            left = minX - padPt,
            top = minY - padPt,
            right = maxX + padPt,
            bottom = maxY + padPt
        )
    }

    /**
     * Pure-Kotlin point-cloud test used by both Android stroke selection and JVM unit tests:
     * requires bounding-box intersection and either >= [minInsideRatio] sampled points inside the
     * polygon or the stroke centroid inside the polygon.
     */
    fun shouldSelectPointCloud(
        points: List<Point2D>,
        polygon: List<Point2D>,
        polygonBounds: Bounds2D? = computePointsBounds(polygon),
        minInsideRatio: Float = 0.5f
    ): Boolean {
        if (points.isEmpty() || polygon.size < 3 || polygonBounds == null) return false
        val cloudBounds = computePointsBounds(points) ?: return false
        if (!cloudBounds.intersects(polygonBounds)) return false

        val stride = if (points.size > 64) max(1, points.size / 64) else 1
        var sampledCount = 0
        var insideCount = 0
        var sumX = 0f
        var sumY = 0f

        var i = 0
        while (i < points.size) {
            val pt = points[i]
            sampledCount++
            sumX += pt.x
            sumY += pt.y
            if (isPointInPolygon(pt.x, pt.y, polygon)) {
                insideCount++
            }
            i += stride
        }
        if (sampledCount == 0) return false
        val ratio = insideCount.toFloat() / sampledCount.toFloat()
        if (ratio >= minInsideRatio) return true

        val centroidX = sumX / sampledCount.toFloat()
        val centroidY = sumY / sampledCount.toFloat()
        return isPointInPolygon(centroidX, centroidY, polygon)
    }

    fun extractStrokePoints(persisted: PersistedStroke): List<Point2D> {
        val batch = persisted.stroke.inputs
        if (batch.size <= 0) return emptyList()
        val scratch = StrokeInput()
        return List(batch.size) { i ->
            batch.populate(i, scratch)
            Point2D(scratch.x, scratch.y)
        }
    }

    fun computeStrokeBounds(persisted: PersistedStroke): Bounds2D? {
        val points = extractStrokePoints(persisted)
        val pad = max(2f, persisted.sizePt * 0.6f)
        return computePointsBounds(points, padPt = pad)
    }

    fun computeSelectionBounds(selected: List<PersistedStroke>): Bounds2D? {
        if (selected.isEmpty()) return null
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var any = false
        for (item in selected) {
            val b = computeStrokeBounds(item) ?: continue
            any = true
            minX = min(minX, b.left)
            minY = min(minY, b.top)
            maxX = max(maxX, b.right)
            maxY = max(maxY, b.bottom)
        }
        return if (any) Bounds2D(minX, minY, maxX, maxY) else null
    }

    fun selectMatchingStrokes(
        strokes: List<PersistedStroke>,
        polygonPt: List<Point2D>
    ): List<PersistedStroke> {
        val polygonBounds = computePointsBounds(polygonPt) ?: return emptyList()
        if (polygonPt.size < 3) return emptyList()
        return strokes.filter { persisted ->
            val pts = extractStrokePoints(persisted)
            shouldSelectPointCloud(
                points = pts,
                polygon = polygonPt,
                polygonBounds = polygonBounds
            )
        }
    }

    fun translateStrokes(
        selected: List<PersistedStroke>,
        dxPt: Float,
        dyPt: Float
    ): List<PersistedStroke> = selected.mapNotNull { item ->
        transformStrokeGeometry(
            item = item,
            brushOverride = null,
            mapX = { it + dxPt },
            mapY = { it + dyPt },
            scaleSizeFactor = 1f
        )
    }

    fun resizeStrokes(
        selected: List<PersistedStroke>,
        beforeBounds: Bounds2D,
        afterBounds: Bounds2D
    ): List<PersistedStroke> {
        val oldW = beforeBounds.width.coerceAtLeast(1f)
        val oldH = beforeBounds.height.coerceAtLeast(1f)
        val scaleX = afterBounds.width.coerceAtLeast(MIN_SELECTION_EDGE_PT) / oldW
        val scaleY = afterBounds.height.coerceAtLeast(MIN_SELECTION_EDGE_PT) / oldH
        val avgScale = ((scaleX + scaleY) * 0.5f).coerceIn(0.25f, 4f)

        return selected.mapNotNull { item ->
            val nextSizePt = (item.sizePt * avgScale).coerceIn(
                InkBrushFactory.MIN_BRUSH_SIZE_PT,
                InkBrushFactory.MAX_BRUSH_SIZE_PT
            )
            val resizedBrush = InkBrushFactory.createBrush(
                toolType = item.toolType,
                colorArgb = item.authoredColorArgb,
                sizePt = nextSizePt,
                opacity = 1.0f,
                epsilon = item.epsilon
            )
            transformStrokeGeometry(
                item = item,
                brushOverride = resizedBrush,
                mapX = { x -> afterBounds.left + (x - beforeBounds.left) * scaleX },
                mapY = { y -> afterBounds.top + (y - beforeBounds.top) * scaleY },
                scaleSizeFactor = avgScale
            )
        }
    }

    fun recolorStrokes(
        selected: List<PersistedStroke>,
        newAuthoredColorArgb: Int
    ): List<PersistedStroke> = selected.map { item ->
        // Preserve highlighter translucency if recolored with an opaque swatch.
        val effectiveArgb = if (item.toolType.isHighlighter && ((newAuthoredColorArgb ushr 24) and 0xFF) == 0xFF) {
            val origAlpha = ((item.authoredColorArgb ushr 24) and 0xFF).coerceIn(40, 220)
            (newAuthoredColorArgb and 0x00FFFFFF) or (origAlpha shl 24)
        } else {
            newAuthoredColorArgb
        }
        val recoloredBrush = InkBrushFactory.createBrush(
            toolType = item.toolType,
            colorArgb = effectiveArgb,
            sizePt = item.sizePt,
            opacity = 1.0f,
            epsilon = item.epsilon
        )
        item.copy(
            id = UUID.randomUUID().toString(),
            authoredColorArgb = effectiveArgb,
            stroke = item.stroke.copy(brush = recoloredBrush)
        )
    }

    fun duplicateStrokes(
        selected: List<PersistedStroke>,
        offsetPt: Float = 16f
    ): List<PersistedStroke> = translateStrokes(selected, dxPt = offsetPt, dyPt = offsetPt)

    private inline fun transformStrokeGeometry(
        item: PersistedStroke,
        brushOverride: androidx.ink.brush.Brush?,
        mapX: (Float) -> Float,
        mapY: (Float) -> Float,
        scaleSizeFactor: Float
    ): PersistedStroke? {
        val batch = item.stroke.inputs
        if (batch.size <= 0) return null
        val targetBrush = brushOverride ?: item.stroke.brush
        val nextBatch = MutableStrokeInputBatch()
        val scratch = StrokeInput()
        for (i in 0 until batch.size) {
            batch.populate(i, scratch)
            nextBatch.addOrThrow(
                type = scratch.toolType,
                x = mapX(scratch.x),
                y = mapY(scratch.y),
                elapsedTimeMillis = scratch.elapsedTimeMillis,
                strokeUnitLengthCm = scratch.strokeUnitLengthCm,
                pressure = scratch.pressure,
                tiltRadians = scratch.tiltRadians,
                orientationRadians = scratch.orientationRadians
            )
        }
        val nextSize = (item.sizePt * scaleSizeFactor).coerceIn(
            InkBrushFactory.MIN_BRUSH_SIZE_PT,
            InkBrushFactory.MAX_BRUSH_SIZE_PT
        )
        return item.copy(
            id = UUID.randomUUID().toString(),
            sizePt = nextSize,
            stroke = Stroke(targetBrush, nextBatch)
        )
    }

    const val MIN_SELECTION_EDGE_PT = 16f
}
