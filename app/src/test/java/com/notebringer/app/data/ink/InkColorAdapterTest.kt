package com.notebringer.app.data.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InkColorAdapterTest {

    private fun luminanceOf(argb: Int): Float {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    @Test
    fun `neutral black ink flips bright on dark paper while preserving alpha`() {
        val black = 0xFF000000.toInt()
        val adapted = InkColorAdapter.adaptForPaper(black, isDarkPaper = true)
        assertEquals(0xFF, (adapted ushr 24) and 0xFF)
        assertTrue("Expected high luminance on dark paper, got ${luminanceOf(adapted)}", luminanceOf(adapted) > 0.75f)
    }

    @Test
    fun `neutral white ink flips dark on light paper while preserving alpha`() {
        val white = 0xCCFFFFFF.toInt()
        val adapted = InkColorAdapter.adaptForPaper(white, isDarkPaper = false)
        assertEquals(0xCC, (adapted ushr 24) and 0xFF)
        assertTrue("Expected low luminance on light paper, got ${luminanceOf(adapted)}", luminanceOf(adapted) < 0.28f)
    }

    @Test
    fun `saturated accent colors retain hue dominance across light and dark paper`() {
        val red = 0xFFDC2626.toInt()
        val adaptedDark = InkColorAdapter.adaptForPaper(red, isDarkPaper = true)
        val adaptedLight = InkColorAdapter.adaptForPaper(red, isDarkPaper = false)

        for (color in listOf(adaptedDark, adaptedLight)) {
            val r = (color ushr 16) and 0xFF
            val g = (color ushr 8) and 0xFF
            val b = color and 0xFF
            assertTrue("Red channel should remain dominant", r > g + 80 && r > b + 80)
        }
    }
}
