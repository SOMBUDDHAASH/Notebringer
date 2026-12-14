package com.notebringer.app.data.pdf

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

object PdfShareHelper {

    private const val EXPORT_CACHE_SUBDIR = "exports"
    private const val MAX_CACHE_AGE_MS = 24L * 60L * 60L * 1000L

    fun prepareShareOutputFile(
        context: Context,
        rawOrSanitizedName: String
    ): File {
        val exportsDir = File(context.cacheDir, EXPORT_CACHE_SUBDIR).apply {
            if (!exists()) mkdirs()
        }
        purgeExpiredExports(exportsDir)

        val safePdfName = PdfFilenameSanitizer.toPdfFileName(rawOrSanitizedName)
        return File(exportsDir, safePdfName)
    }

    fun buildSharePdfIntent(
        context: Context,
        pdfFile: File,
        shareTitle: String
    ): Intent {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, pdfFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, shareTitle)
            clipData = ClipData.newRawUri(pdfFile.name, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, "Share PDF")
    }

    private fun purgeExpiredExports(exportsDir: File) {
        val now = System.currentTimeMillis()
        exportsDir.listFiles()?.forEach { child ->
            if (child.isFile && (now - child.lastModified()) > MAX_CACHE_AGE_MS) {
                runCatching { child.delete() }
            }
        }
    }
}
