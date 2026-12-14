package com.notebringer.app.data.pdf

import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.ui.editor.canvas.PaperPalette
import com.notebringer.app.ui.editor.canvas.PaperTemplateRenderer

data class ExportSurfacePalette(
    val paperPalette: PaperPalette,
    val primaryTextColorArgb: Int,
    val mutedTextColorArgb: Int,
    val linkColorArgb: Int,
    val codeBackgroundArgb: Int,
    val codeHeaderBackgroundArgb: Int,
    val codeBorderArgb: Int,
    val tableBorderArgb: Int,
    val tableHeaderBackgroundArgb: Int,
    val tableOddRowBackgroundArgb: Int,
    val quoteBackgroundArgb: Int,
    val quoteAccentArgb: Int,
    val isDarkSurface: Boolean
)

/**
 * Resolves export surface, template, text, code, and table palettes without mutating persisted
 * note data. When `printFriendly = true`, dark/sepia backgrounds switch to crisp `#FFFFFF` paper
 * with light-mode template lines and high-contrast ink/text colors.
 */
object PdfExportThemeResolver {

    fun resolve(
        pageTheme: PaperTheme,
        systemInDarkTheme: Boolean,
        amoledDarkPaper: Boolean,
        printFriendly: Boolean
    ): ExportSurfacePalette {
        if (printFriendly) {
            return ExportSurfacePalette(
                paperPalette = PaperPalette(
                    backgroundColorArgb = 0xFFFFFFFF.toInt(),
                    primaryLineArgb = 0xFFD6D6D6.toInt(),
                    secondaryLineArgb = 0xFFE8E8E8.toInt(),
                    marginLineArgb = 0xFFD0A3A3.toInt(),
                    isDarkPaper = false
                ),
                primaryTextColorArgb = 0xFF111827.toInt(),
                mutedTextColorArgb = 0xFF4B5563.toInt(),
                linkColorArgb = 0xFF1D4ED8.toInt(),
                codeBackgroundArgb = 0xFFF8FAFC.toInt(),
                codeHeaderBackgroundArgb = 0xFFEDF2F7.toInt(),
                codeBorderArgb = 0xFFCBD5E1.toInt(),
                tableBorderArgb = 0xFFCBD5E1.toInt(),
                tableHeaderBackgroundArgb = 0xFFF1F5F9.toInt(),
                tableOddRowBackgroundArgb = 0xFFFAFAFA.toInt(),
                quoteBackgroundArgb = 0xFFF8FAFC.toInt(),
                quoteAccentArgb = 0xFF4F6BFF.toInt(),
                isDarkSurface = false
            )
        }

        val resolvedPaper = PaperTemplateRenderer.resolvePalette(
            theme = pageTheme,
            systemInDarkTheme = systemInDarkTheme,
            amoledDarkPaper = amoledDarkPaper
        )

        return if (resolvedPaper.isDarkPaper) {
            ExportSurfacePalette(
                paperPalette = resolvedPaper,
                primaryTextColorArgb = 0xFFF1F5F9.toInt(),
                mutedTextColorArgb = 0xFF9CA3AF.toInt(),
                linkColorArgb = 0xFF93C5FD.toInt(),
                codeBackgroundArgb = 0xFF181A20.toInt(),
                codeHeaderBackgroundArgb = 0xFF21242D.toInt(),
                codeBorderArgb = 0xFF2E323D.toInt(),
                tableBorderArgb = 0xFF343844.toInt(),
                tableHeaderBackgroundArgb = 0xFF1F2430.toInt(),
                tableOddRowBackgroundArgb = 0xFF14171F.toInt(),
                quoteBackgroundArgb = 0xFF1A1D24.toInt(),
                quoteAccentArgb = 0xFFBAC4FF.toInt(),
                isDarkSurface = true
            )
        } else {
            ExportSurfacePalette(
                paperPalette = resolvedPaper,
                primaryTextColorArgb = 0xFF111827.toInt(),
                mutedTextColorArgb = 0xFF4B5563.toInt(),
                linkColorArgb = 0xFF2563EB.toInt(),
                codeBackgroundArgb = 0xFFF3F5F9.toInt(),
                codeHeaderBackgroundArgb = 0xFFE8ECF4.toInt(),
                codeBorderArgb = 0xFFD0D7E2.toInt(),
                tableBorderArgb = 0xFFCBD5E1.toInt(),
                tableHeaderBackgroundArgb = 0xFFEAF0F9.toInt(),
                tableOddRowBackgroundArgb = 0xFFF8FAFC.toInt(),
                quoteBackgroundArgb = 0xFFF1F5F9.toInt(),
                quoteAccentArgb = 0xFF4F6BFF.toInt(),
                isDarkSurface = false
            )
        }
    }
}
