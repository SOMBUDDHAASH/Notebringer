package com.notebringer.app.ui.editor.viewport

import android.graphics.Matrix as AndroidMatrix
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Matrix as ComposeMatrix

/**
 * Maps between canonical page-local PDF points (`1 inch = 72 pt`, anchored at `(0f, 0f)` top-left)
 * and screen pixels inside the editor viewport.
 *
 * Separating `fitScalePxPerPt` (derived from current viewport width and page widthPt) from
 * `userZoom` keeps screen rotation and tablet split-screen resizes stable without distorting strokes.
 */
data class ViewportTransform(
    val pageWidthPt: Float,
    val pageHeightPt: Float,
    val viewportWidthPx: Float,
    val horizontalPaddingPx: Float = 0f,
    val userZoom: Float = 1.0f,
    val pageOriginXPx: Float = 0f,
    val pageOriginYPx: Float = 0f
) {
    val clampedZoom: Float = userZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

    val fitScalePxPerPt: Float =
        ((viewportWidthPx - 2f * horizontalPaddingPx).coerceAtLeast(1f)) /
            pageWidthPt.coerceAtLeast(1f)

    val scalePxPerPt: Float = fitScalePxPerPt * clampedZoom

    val scaledWidthPx: Float = pageWidthPt * scalePxPerPt
    val scaledHeightPx: Float = pageHeightPt * scalePxPerPt

    fun pageToScreen(pagePt: Offset): Offset = Offset(
        x = pageOriginXPx + pagePt.x * scalePxPerPt,
        y = pageOriginYPx + pagePt.y * scalePxPerPt
    )

    fun screenToPage(screenPx: Offset): Offset = Offset(
        x = (screenPx.x - pageOriginXPx) / scalePxPerPt,
        y = (screenPx.y - pageOriginYPx) / scalePxPerPt
    )

    fun toAndroidStrokeToScreenMatrix(): AndroidMatrix = AndroidMatrix().apply {
        setScale(scalePxPerPt, scalePxPerPt)
        postTranslate(pageOriginXPx, pageOriginYPx)
    }

    companion object {
        const val MIN_ZOOM = 0.5f
        const val MAX_ZOOM = 5.0f

        /**
         * Builds the `pointerEventToWorldTransform` matrix for `InProgressStrokes`, mapping raw
         * viewport pointer coordinates (`px`) into document-space PDF points (`pt`) anchored at
         * `(docOriginXPx, docOriginYPx)`.
         */
        fun buildComposePointerToDocMatrix(
            docOriginXPx: Float,
            docOriginYPx: Float,
            scalePxPerPt: Float
        ): ComposeMatrix {
            val invScale = 1f / scalePxPerPt.coerceAtLeast(1e-4f)
            return ComposeMatrix().apply {
                scale(x = invScale, y = invScale, z = 1f)
                translate(x = -docOriginXPx, y = -docOriginYPx, z = 0f)
            }
        }
    }
}
