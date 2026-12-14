package com.notebringer.app.ui.editor.canvas

import android.graphics.Canvas
import android.graphics.Paint
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import kotlin.math.cos
import kotlin.math.sin

data class PaperPalette(
    val backgroundColorArgb: Int,
    val primaryLineArgb: Int,
    val secondaryLineArgb: Int,
    val marginLineArgb: Int,
    val isDarkPaper: Boolean
)

/**
 * Shared PDF-point paper background and template renderer used by both the live Compose canvas
 * and the off-screen `ThumbnailGenerator` (ensuring identical alignment and proportions).
 */
object PaperTemplateRenderer {

    private const val NARROW_RULED_STEP_PT = 17f       // ~6 mm
    private const val WIDE_RULED_STEP_PT = 22.68f      // ~8 mm
    private const val GRID_STEP_PT = 14.17f            // ~5 mm
    private const val ISO_STEP_PT = 18f
    private const val CORNELL_LINE_STEP_PT = 20f

    fun resolvePalette(
        theme: PaperTheme,
        systemInDarkTheme: Boolean,
        amoledDarkPaper: Boolean
    ): PaperPalette {
        val resolved = when (theme) {
            PaperTheme.SYSTEM -> if (systemInDarkTheme) PaperTheme.DARK else PaperTheme.LIGHT
            else -> theme
        }
        return when (resolved) {
            PaperTheme.LIGHT, PaperTheme.SYSTEM -> PaperPalette(
                backgroundColorArgb = 0xFFFFFFFF.toInt(),
                primaryLineArgb = 0xFFD0D7E2.toInt(),
                secondaryLineArgb = 0xFFE5EAF2.toInt(),
                marginLineArgb = 0xFFE88D8D.toInt(),
                isDarkPaper = false
            )
            PaperTheme.SEPIA -> PaperPalette(
                backgroundColorArgb = 0xFFF5EEDB.toInt(),
                primaryLineArgb = 0xFFD7CBB0.toInt(),
                secondaryLineArgb = 0xFFE6DEC8.toInt(),
                marginLineArgb = 0xFFD4887A.toInt(),
                isDarkPaper = false
            )
            PaperTheme.DARK -> PaperPalette(
                backgroundColorArgb = if (amoledDarkPaper) 0xFF000000.toInt() else 0xFF121212.toInt(),
                primaryLineArgb = 0xFF2B2E36.toInt(),
                secondaryLineArgb = 0xFF1F2228.toInt(),
                marginLineArgb = 0xFF7A3E48.toInt(),
                isDarkPaper = true
            )
        }
    }

    fun drawTemplateOnNativeCanvas(
        canvas: Canvas,
        widthPt: Float,
        heightPt: Float,
        scalePxPerPt: Float,
        template: PaperTemplate,
        palette: PaperPalette
    ) {
        val widthPx = widthPt * scalePxPerPt
        val heightPx = heightPt * scalePxPerPt

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.backgroundColorArgb
            style = Paint.Style.FILL
        }
        canvas.drawRect(0f, 0f, widthPx, heightPx, bgPaint)

        if (template == PaperTemplate.BLANK) return

        val lineStrokeWidth = (0.75f * scalePxPerPt).coerceAtLeast(1f)
        val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.primaryLineArgb
            strokeWidth = lineStrokeWidth
            style = Paint.Style.STROKE
        }
        val secondaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.secondaryLineArgb
            strokeWidth = (0.55f * scalePxPerPt).coerceAtLeast(0.8f)
            style = Paint.Style.STROKE
        }
        val marginPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.marginLineArgb
            strokeWidth = (1.0f * scalePxPerPt).coerceAtLeast(1.2f)
            style = Paint.Style.STROKE
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.primaryLineArgb
            style = Paint.Style.FILL
        }

        canvas.save()
        canvas.clipRect(0f, 0f, widthPx, heightPx)

        when (template) {
            PaperTemplate.BLANK -> Unit
            PaperTemplate.RULED_NARROW -> {
                drawHorizontalRuledLines(
                    canvas = canvas,
                    startYPt = 36f,
                    endYPt = heightPt - 24f,
                    stepPt = NARROW_RULED_STEP_PT,
                    startXPt = 0f,
                    endXPt = widthPt,
                    scale = scalePxPerPt,
                    paint = primaryPaint
                )
            }
            PaperTemplate.RULED_WIDE -> {
                drawHorizontalRuledLines(
                    canvas = canvas,
                    startYPt = 40f,
                    endYPt = heightPt - 24f,
                    stepPt = WIDE_RULED_STEP_PT,
                    startXPt = 0f,
                    endXPt = widthPt,
                    scale = scalePxPerPt,
                    paint = primaryPaint
                )
                val marginX = 64f * scalePxPerPt
                if (marginX < widthPx) {
                    canvas.drawLine(marginX, 0f, marginX, heightPx, marginPaint)
                }
            }
            PaperTemplate.GRID_SQUARE -> {
                var xPt = GRID_STEP_PT
                while (xPt < widthPt) {
                    val xPx = xPt * scalePxPerPt
                    canvas.drawLine(xPx, 0f, xPx, heightPx, secondaryPaint)
                    xPt += GRID_STEP_PT
                }
                var yPt = GRID_STEP_PT
                while (yPt < heightPt) {
                    val yPx = yPt * scalePxPerPt
                    canvas.drawLine(0f, yPx, widthPx, yPx, secondaryPaint)
                    yPt += GRID_STEP_PT
                }
            }
            PaperTemplate.GRID_ISOMETRIC -> {
                val angleRad = Math.toRadians(30.0)
                val dxStepPt = ISO_STEP_PT * cos(angleRad).toFloat()
                val dyOffsetPt = widthPt * kotlin.math.tan(angleRad).toFloat()

                // Vertical guides
                var xPt = dxStepPt
                while (xPt < widthPt) {
                    val xPx = xPt * scalePxPerPt
                    canvas.drawLine(xPx, 0f, xPx, heightPx, secondaryPaint)
                    xPt += dxStepPt
                }

                // +30 deg and -30 deg diagonal families
                var yStartPt = -dyOffsetPt
                while (yStartPt < heightPt + dyOffsetPt) {
                    val y0 = yStartPt * scalePxPerPt
                    val y1Down = (yStartPt + dyOffsetPt) * scalePxPerPt
                    val y1Up = (yStartPt - dyOffsetPt) * scalePxPerPt
                    canvas.drawLine(0f, y0, widthPx, y1Down, secondaryPaint)
                    canvas.drawLine(0f, y0, widthPx, y1Up, secondaryPaint)
                    yStartPt += ISO_STEP_PT * sin(Math.toRadians(60.0)).toFloat() * 1.1547f
                }
            }
            PaperTemplate.DOTTED -> {
                val radiusPx = (0.9f * scalePxPerPt).coerceAtLeast(1.1f)
                var yPt = GRID_STEP_PT
                while (yPt < heightPt - 6f) {
                    var xPt = GRID_STEP_PT
                    val yPx = yPt * scalePxPerPt
                    while (xPt < widthPt - 6f) {
                        canvas.drawCircle(xPt * scalePxPerPt, yPx, radiusPx, dotPaint)
                        xPt += GRID_STEP_PT
                    }
                    yPt += GRID_STEP_PT
                }
            }
            PaperTemplate.CORNELL -> {
                val headerYPt = 56f.coerceAtMost(heightPt * 0.2f)
                val summaryYPt = (heightPt - 84f).coerceAtLeast(headerYPt + 60f)
                val cueXPt = widthPt * 0.30f

                // Ruled lines inside cue + notes area
                drawHorizontalRuledLines(
                    canvas = canvas,
                    startYPt = headerYPt + CORNELL_LINE_STEP_PT,
                    endYPt = summaryYPt - 4f,
                    stepPt = CORNELL_LINE_STEP_PT,
                    startXPt = 16f,
                    endXPt = widthPt - 16f,
                    scale = scalePxPerPt,
                    paint = secondaryPaint
                )

                // Ruled lines inside summary area
                drawHorizontalRuledLines(
                    canvas = canvas,
                    startYPt = summaryYPt + CORNELL_LINE_STEP_PT,
                    endYPt = heightPt - 14f,
                    stepPt = CORNELL_LINE_STEP_PT,
                    startXPt = 16f,
                    endXPt = widthPt - 16f,
                    scale = scalePxPerPt,
                    paint = secondaryPaint
                )

                // Structural dividers
                canvas.drawLine(
                    0f,
                    headerYPt * scalePxPerPt,
                    widthPx,
                    headerYPt * scalePxPerPt,
                    marginPaint
                )
                canvas.drawLine(
                    0f,
                    summaryYPt * scalePxPerPt,
                    widthPx,
                    summaryYPt * scalePxPerPt,
                    marginPaint
                )
                canvas.drawLine(
                    cueXPt * scalePxPerPt,
                    headerYPt * scalePxPerPt,
                    cueXPt * scalePxPerPt,
                    summaryYPt * scalePxPerPt,
                    marginPaint
                )
            }
        }

        canvas.restore()
    }

    private fun drawHorizontalRuledLines(
        canvas: Canvas,
        startYPt: Float,
        endYPt: Float,
        stepPt: Float,
        startXPt: Float,
        endXPt: Float,
        scale: Float,
        paint: Paint
    ) {
        var yPt = startYPt
        val x0 = startXPt * scale
        val x1 = endXPt * scale
        while (yPt <= endYPt) {
            val yPx = yPt * scale
            canvas.drawLine(x0, yPx, x1, yPx, paint)
            yPt += stepPt
        }
    }
}
