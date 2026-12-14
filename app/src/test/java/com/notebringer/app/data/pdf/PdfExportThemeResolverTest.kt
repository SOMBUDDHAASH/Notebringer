package com.notebringer.app.data.pdf

import com.notebringer.app.data.ink.InkColorAdapter
import com.notebringer.app.data.local.entity.PaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfExportThemeResolverTest {

    @Test
    fun `print friendly mode forces white paper and light mode contrast from dark amoled and sepia`() {
        val themes = listOf(PaperTheme.DARK, PaperTheme.SEPIA, PaperTheme.SYSTEM)
        for (theme in themes) {
            for (amoled in listOf(false, true)) {
                val palette = PdfExportThemeResolver.resolve(
                    pageTheme = theme,
                    systemInDarkTheme = true,
                    amoledDarkPaper = amoled,
                    printFriendly = true
                )
                assertEquals(0xFFFFFFFF.toInt(), palette.paperPalette.backgroundColorArgb)
                assertFalse(palette.paperPalette.isDarkPaper)
                assertFalse(palette.isDarkSurface)

                // White neutral authored ink adapts dark on print-friendly white paper
                val adaptedWhiteInk = InkColorAdapter.adaptForPaper(
                    authoredColorArgb = 0xFFFFFFFF.toInt(),
                    isDarkPaper = palette.isDarkSurface
                )
                val r = (adaptedWhiteInk ushr 16) and 0xFF
                assertTrue("Expected white ink to invert dark, red=$r", r < 80)
            }
        }
    }

    @Test
    fun `non print friendly preserves authored dark amoled sepia and light themes`() {
        val amoledPalette = PdfExportThemeResolver.resolve(
            pageTheme = PaperTheme.DARK,
            systemInDarkTheme = false,
            amoledDarkPaper = true,
            printFriendly = false
        )
        assertEquals(0xFF000000.toInt(), amoledPalette.paperPalette.backgroundColorArgb)
        assertTrue(amoledPalette.isDarkSurface)

        val darkPalette = PdfExportThemeResolver.resolve(
            pageTheme = PaperTheme.DARK,
            systemInDarkTheme = false,
            amoledDarkPaper = false,
            printFriendly = false
        )
        assertEquals(0xFF121212.toInt(), darkPalette.paperPalette.backgroundColorArgb)
        assertTrue(darkPalette.isDarkSurface)

        val sepiaPalette = PdfExportThemeResolver.resolve(
            pageTheme = PaperTheme.SEPIA,
            systemInDarkTheme = true,
            amoledDarkPaper = true,
            printFriendly = false
        )
        assertEquals(0xFFF5EEDB.toInt(), sepiaPalette.paperPalette.backgroundColorArgb)
        assertFalse(sepiaPalette.isDarkSurface)

        val lightPalette = PdfExportThemeResolver.resolve(
            pageTheme = PaperTheme.LIGHT,
            systemInDarkTheme = true,
            amoledDarkPaper = true,
            printFriendly = false
        )
        assertEquals(0xFFFFFFFF.toInt(), lightPalette.paperPalette.backgroundColorArgb)
        assertFalse(lightPalette.isDarkSurface)
    }
}
