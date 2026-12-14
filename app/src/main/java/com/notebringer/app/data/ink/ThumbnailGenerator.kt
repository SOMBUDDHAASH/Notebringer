package com.notebringer.app.data.ink

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import androidx.core.graphics.withSave
import androidx.ink.brush.TextureBitmapStore
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.ui.editor.canvas.PaperTemplateRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Renders off-screen page thumbnails (used by Page Sorter and Library `thumb.webp`) using
 * `PaperTemplateRenderer` + `CanvasStrokeRenderer` with two-pass highlighter/opaque layering.
 */
@Singleton
class ThumbnailGenerator @Inject constructor() {

    private val strokeRenderer: CanvasStrokeRenderer by lazy {
        CanvasStrokeRenderer.create(TextureBitmapStore { null })
    }

    fun renderPageBitmap(
        page: PageEntity,
        strokes: List<PersistedStroke>,
        template: PaperTemplate,
        paperTheme: PaperTheme,
        systemInDarkTheme: Boolean,
        amoledDarkPaper: Boolean,
        targetWidthPx: Int = DEFAULT_THUMB_WIDTH_PX,
        pdfBackgroundBitmap: Bitmap? = null
    ): Bitmap {
        val safeWidth = targetWidthPx.coerceIn(120, 960)
        val scale = safeWidth / page.widthPt.coerceAtLeast(1f)
        val targetHeight = (page.heightPt * scale).roundToInt().coerceIn(120, 1600)

        val bitmap = Bitmap.createBitmap(safeWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val palette = PaperTemplateRenderer.resolvePalette(
            theme = paperTheme,
            systemInDarkTheme = systemInDarkTheme,
            amoledDarkPaper = amoledDarkPaper
        )

        if (pdfBackgroundBitmap != null && !pdfBackgroundBitmap.isRecycled) {
            canvas.drawColor(android.graphics.Color.WHITE)
            val destRect = RectF(0f, 0f, safeWidth.toFloat(), targetHeight.toFloat())
            canvas.drawBitmap(pdfBackgroundBitmap, null, destRect, Paint(Paint.FILTER_BITMAP_FLAG))
        } else {
            PaperTemplateRenderer.drawTemplateOnNativeCanvas(
                canvas = canvas,
                widthPt = page.widthPt,
                heightPt = page.heightPt,
                scalePxPerPt = scale,
                template = template,
                palette = palette
            )
        }

        val strokeToScreen = Matrix().apply {
            setScale(scale, scale)
        }

        val highlighters = strokes.filter { it.toolType.isHighlighter }
        val opaqueStrokes = strokes.filterNot { it.toolType.isHighlighter }

        if (highlighters.isNotEmpty()) {
            val layerPaint = if (!palette.isDarkPaper) {
                Paint().apply { alpha = 255 }
            } else {
                Paint().apply { alpha = 215 }
            }
            val saveCount = canvas.saveLayer(0f, 0f, safeWidth.toFloat(), targetHeight.toFloat(), layerPaint)
            try {
                for (item in highlighters) {
                    val renderStroke = InkBrushFactory.adaptStrokeForPaper(item, palette.isDarkPaper)
                    canvas.withSave {
                        canvas.concat(strokeToScreen)
                        strokeRenderer.draw(canvas, renderStroke, strokeToScreen)
                    }
                }
            } finally {
                canvas.restoreToCount(saveCount)
            }
        }

        for (item in opaqueStrokes) {
            val renderStroke = InkBrushFactory.adaptStrokeForPaper(item, palette.isDarkPaper)
            canvas.withSave {
                canvas.concat(strokeToScreen)
                strokeRenderer.draw(canvas, renderStroke, strokeToScreen)
            }
        }

        return bitmap
    }

    suspend fun writeThumbnailWebpAtomically(
        targetFile: File,
        page: PageEntity,
        strokes: List<PersistedStroke>,
        template: PaperTemplate,
        paperTheme: PaperTheme,
        systemInDarkTheme: Boolean,
        amoledDarkPaper: Boolean,
        pdfBackgroundBitmap: Bitmap? = null
    ) = withContext(Dispatchers.IO) {
        val bitmap = renderPageBitmap(
            page = page,
            strokes = strokes,
            template = template,
            paperTheme = paperTheme,
            systemInDarkTheme = systemInDarkTheme,
            amoledDarkPaper = amoledDarkPaper,
            targetWidthPx = DEFAULT_THUMB_WIDTH_PX,
            pdfBackgroundBitmap = pdfBackgroundBitmap
        )
        try {
            targetFile.parentFile?.mkdirs()
            val tmp = File(targetFile.parentFile, "${targetFile.name}.tmp")
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            FileOutputStream(tmp).use { fos ->
                bitmap.compress(format, 82, fos)
                fos.flush()
                fos.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        const val DEFAULT_THUMB_WIDTH_PX = 480
    }
}
