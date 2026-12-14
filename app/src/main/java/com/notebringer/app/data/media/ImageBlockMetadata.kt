package com.notebringer.app.data.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

@Serializable
data class ImageBlockMetadata(
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val quarterTurns: Int = 0
) {
    fun normalized(): ImageBlockMetadata {
        val left = cropLeft.coerceIn(0f, 1f - MIN_CROP_SPAN)
        val top = cropTop.coerceIn(0f, 1f - MIN_CROP_SPAN)
        val right = cropRight.coerceIn(left + MIN_CROP_SPAN, 1f)
        val bottom = cropBottom.coerceIn(top + MIN_CROP_SPAN, 1f)
        val turns = ((quarterTurns % 4) + 4) % 4
        return ImageBlockMetadata(
            cropLeft = left,
            cropTop = top,
            cropRight = right,
            cropBottom = bottom,
            quarterTurns = turns
        )
    }

    fun rotateQuarterTurnClockwise(): ImageBlockMetadata {
        val norm = normalized()
        return ImageBlockMetadata(
            cropLeft = (1f - norm.cropBottom).coerceIn(0f, 1f),
            cropTop = norm.cropLeft,
            cropRight = (1f - norm.cropTop).coerceIn(0f, 1f),
            cropBottom = norm.cropRight,
            quarterTurns = (norm.quarterTurns + 1) % 4
        ).normalized()
    }

    fun aspectRatioOrNull(rawWidth: Int, rawHeight: Int): Float? {
        if (rawWidth <= 0 || rawHeight <= 0) return null
        val norm = normalized()
        val rotW = if (norm.quarterTurns % 2 == 0) rawWidth else rawHeight
        val rotH = if (norm.quarterTurns % 2 == 0) rawHeight else rawWidth
        val cropW = (norm.cropRight - norm.cropLeft) * rotW
        val cropH = (norm.cropBottom - norm.cropTop) * rotH
        if (cropW <= 0f || cropH <= 0f) return null
        return cropW / cropH
    }

    fun encodeJson(): String = json.encodeToString(normalized())

    companion object {
        const val MIN_CROP_SPAN = 0.10f

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun decodeOrDefault(raw: String?): ImageBlockMetadata {
            if (raw.isNullOrBlank()) return ImageBlockMetadata()
            return runCatching {
                json.decodeFromString<ImageBlockMetadata>(raw).normalized()
            }.getOrDefault(ImageBlockMetadata())
        }
    }
}

/**
 * Shared non-destructive rotation and crop bitmap loader reused by both on-screen image blocks
 * (`RichContentBlockOverlay`) and high-DPI PDF export (`OffscreenBlockPdfRenderer`).
 */
object ImageTransformRenderer {

    fun decodeTransformedBitmap(
        filePath: String,
        metadata: ImageBlockMetadata,
        maxLongestEdgePx: Int
    ): Bitmap? {
        val norm = metadata.normalized()
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        val targetEdge = maxLongestEdgePx.coerceIn(64, 2480)
        var inSampleSize = 1
        while (maxOf(rawW, rawH) / (inSampleSize * 2) >= targetEdge) {
            inSampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(filePath, decodeOpts) ?: return null
        return applyMetadataToBitmap(decoded, norm, recycleSourceIfChanged = true)
    }

    /**
     * Applies non-destructive quarter-turn rotation and normalized crop bounds to [source].
     */
    fun applyMetadataToBitmap(
        source: Bitmap,
        metadata: ImageBlockMetadata,
        recycleSourceIfChanged: Boolean
    ): Bitmap {
        val norm = metadata.normalized()
        val rotated: Bitmap = if (norm.quarterTurns == 0) {
            source
        } else {
            val matrix = Matrix().apply { postRotate(norm.quarterTurns * 90f) }
            val rot = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (recycleSourceIfChanged && rot !== source && !source.isRecycled) {
                source.recycle()
            }
            rot
        }

        val hasCrop = norm.cropLeft > 0.001f ||
            norm.cropTop > 0.001f ||
            norm.cropRight < 0.999f ||
            norm.cropBottom < 0.999f

        if (!hasCrop) return rotated

        val srcLeft = (norm.cropLeft * rotated.width).roundToInt().coerceIn(0, (rotated.width - 1).coerceAtLeast(0))
        val srcTop = (norm.cropTop * rotated.height).roundToInt().coerceIn(0, (rotated.height - 1).coerceAtLeast(0))
        val srcRight = (norm.cropRight * rotated.width).roundToInt().coerceIn(srcLeft + 1, rotated.width)
        val srcBottom = (norm.cropBottom * rotated.height).roundToInt().coerceIn(srcTop + 1, rotated.height)

        val cropped = Bitmap.createBitmap(
            rotated,
            srcLeft,
            srcTop,
            (srcRight - srcLeft).coerceAtLeast(1),
            (srcBottom - srcTop).coerceAtLeast(1)
        )
        val shouldRecycleRotated = (rotated !== source || recycleSourceIfChanged)
        if (shouldRecycleRotated && cropped !== rotated && !rotated.isRecycled) {
            rotated.recycle()
        }
        return cropped
    }
}
