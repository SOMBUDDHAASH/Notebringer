package com.notebringer.app.data.pdf

import com.notebringer.app.data.local.entity.PageSize

enum class ExportPaperSize(
    val displayName: String,
    val widthPt: Float?,
    val heightPt: Float?
) {
    ORIGINAL("Original", null, null),
    A4("A4", PageSize.A4.widthPt, PageSize.A4.heightPt),
    LETTER("US Letter", PageSize.LETTER.widthPt, PageSize.LETTER.heightPt),
    CONTINUOUS("Continuous", null, null)
}

enum class PageRangeMode {
    ALL,
    CURRENT,
    CUSTOM
}

enum class ExportQuality(
    val displayName: String,
    val dpi: Int
) {
    STANDARD_150_DPI("Standard (150 DPI)", 150),
    HIGH_300_DPI("High (300 DPI)", 300)
}

enum class ExportDestination {
    SAVE_SAF,
    SHARE
}

data class ExportPdfOptions(
    val fileName: String,
    val paperSize: ExportPaperSize = ExportPaperSize.ORIGINAL,
    val pageRangeInput: String = "",
    val pageRangeMode: PageRangeMode = PageRangeMode.ALL,
    val includeBackgroundTemplate: Boolean = true,
    val printFriendly: Boolean = false,
    val quality: ExportQuality = ExportQuality.STANDARD_150_DPI,
    val destination: ExportDestination = ExportDestination.SAVE_SAF
)

data class ExportProgress(
    val completedPages: Int,
    val totalPages: Int,
    val message: String
)

sealed interface ExportResult {
    data class Success(val pageCount: Int) : ExportResult
    data object Cancelled : ExportResult
    data class Error(val message: String) : ExportResult
}

object PdfFilenameSanitizer {
    private val illegalCharsRegex = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]")

    fun sanitizeBaseName(rawName: String, fallback: String = "Notebringer_Note"): String {
        var cleaned = rawName.trim()
        while (cleaned.endsWith(".pdf", ignoreCase = true)) {
            cleaned = cleaned.dropLast(4).trimEnd()
        }
        cleaned = cleaned
            .replace(illegalCharsRegex, "_")
            .trim()
            .trim('.')
            .trim()
        return cleaned.ifEmpty { fallback }
    }

    fun toPdfFileName(rawName: String, fallback: String = "Notebringer_Note"): String =
        "${sanitizeBaseName(rawName, fallback)}.pdf"
}
