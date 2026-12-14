package com.notebringer.app.data.ink

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure display-time ink color adapter.
 *
 * Stored strokes retain their authored ARGB color verbatim. At render time:
 * - Neutral dark ink (black/charcoal) automatically flips light on dark paper.
 * - Neutral light ink (white/silver) automatically flips dark on light/sepia paper.
 * - Saturated accent colors retain hue & recognizability, with gentle contrast clamping.
 */
object InkColorAdapter {

    private const val NEUTRAL_SATURATION_THRESHOLD = 0.22f

    fun adaptForPaper(
        authoredColorArgb: Int,
        isDarkPaper: Boolean,
        isHighlighter: Boolean = false
    ): Int {
        val alpha = (authoredColorArgb ushr 24) and 0xFF
        val r = ((authoredColorArgb ushr 16) and 0xFF) / 255f
        val g = ((authoredColorArgb ushr 8) and 0xFF) / 255f
        val b = (authoredColorArgb and 0xFF) / 255f

        val maxChannel = max(r, max(g, b))
        val minChannel = min(r, min(g, b))
        val delta = maxChannel - minChannel
        val saturation = if (maxChannel == 0f) 0f else delta / maxChannel
        val luminance = 0.2126f * r + 0.7152f * g + 0.0722f * b

        if (saturation < NEUTRAL_SATURATION_THRESHOLD) {
            if (isDarkPaper && luminance < 0.45f) {
                val mapped = (1f - luminance).coerceIn(0.80f, 0.96f)
                return packArgb(alpha, mapped, mapped, mapped)
            }
            if (!isDarkPaper && luminance > 0.65f) {
                val mapped = (1f - luminance).coerceIn(0.06f, 0.24f)
                return packArgb(alpha, mapped, mapped, mapped)
            }
            return authoredColorArgb
        }

        // Saturated accent color: preserve hue and keep readable contrast
        val hsv = rgbToHsv(r, g, b)
        val adjustedV = when {
            isDarkPaper && luminance < 0.20f -> max(hsv[2], 0.68f)
            !isDarkPaper && !isHighlighter && luminance > 0.85f -> min(hsv[2], 0.78f)
            else -> return authoredColorArgb
        }
        val (nr, ng, nb) = hsvToRgb(hsv[0], hsv[1], adjustedV)
        return packArgb(alpha, nr, ng, nb)
    }

    private fun packArgb(alpha: Int, r: Float, g: Float, b: Float): Int {
        val ri = (r * 255f).roundToInt().coerceIn(0, 255)
        val gi = (g * 255f).roundToInt().coerceIn(0, 255)
        val bi = (b * 255f).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (ri shl 16) or (gi shl 8) or bi
    }

    private fun rgbToHsv(r: Float, g: Float, b: Float): FloatArray {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val d = maxC - minC

        val h = when {
            d == 0f -> 0f
            maxC == r -> 60f * (((g - b) / d) % 6f)
            maxC == g -> 60f * (((b - r) / d) + 2f)
            else -> 60f * (((r - g) / d) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val s = if (maxC == 0f) 0f else d / maxC
        return floatArrayOf(h, s, maxC)
    }

    private fun hsvToRgb(h: Float, s: Float, v: Float): Triple<Float, Float, Float> {
        val c = v * s
        val sector = (h / 60f) % 6f
        val x = c * (1f - kotlin.math.abs((sector % 2f) - 1f))
        val m = v - c

        val (r1, g1, b1) = when {
            sector < 1f -> Triple(c, x, 0f)
            sector < 2f -> Triple(x, c, 0f)
            sector < 3f -> Triple(0f, c, x)
            sector < 4f -> Triple(0f, x, c)
            sector < 5f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Triple(r1 + m, g1 + m, b1 + m)
    }
}
