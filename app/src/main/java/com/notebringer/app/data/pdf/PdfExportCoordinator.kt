package com.notebringer.app.data.pdf

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.notebringer.app.data.repository.EditorRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared coordinator for running `PdfExportEngine` toward either an Android Storage Access
 * Framework `Uri` or a `FileProvider`-backed share `Intent`, reused by both `EditorViewModel`
 * and `LibraryViewModel`.
 */
@Singleton
class PdfExportCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val editorRepository: EditorRepository,
    private val pdfExportEngine: PdfExportEngine
) {

    suspend fun exportToSafUri(
        noteId: String,
        options: ExportPdfOptions,
        currentPageIndex: Int,
        destinationUri: Uri,
        systemInDarkTheme: Boolean,
        amoledDarkPaper: Boolean,
        invertPdfInDarkPaper: Boolean,
        onProgress: (ExportProgress) -> Unit
    ): ExportResult {
        val snapshot = editorRepository.getNoteExportSnapshot(
            noteId = noteId,
            systemInDarkTheme = systemInDarkTheme,
            amoledDarkPaper = amoledDarkPaper,
            invertPdfInDarkPaper = invertPdfInDarkPaper
        ) ?: return ExportResult.Error("Note could not be loaded for export.")

        return withContext(Dispatchers.IO) {
            val out = context.contentResolver.openOutputStream(destinationUri)
                ?: return@withContext ExportResult.Error("Could not open output destination.")
            out.use { stream ->
                pdfExportEngine.export(
                    noteSnapshot = snapshot,
                    options = options,
                    currentPageIndex = currentPageIndex,
                    outputStream = stream,
                    onProgress = onProgress
                )
            }
        }
    }

    suspend fun exportToShareIntent(
        noteId: String,
        options: ExportPdfOptions,
        currentPageIndex: Int,
        systemInDarkTheme: Boolean,
        amoledDarkPaper: Boolean,
        invertPdfInDarkPaper: Boolean,
        onProgress: (ExportProgress) -> Unit
    ): Pair<ExportResult, Intent?> {
        val snapshot = editorRepository.getNoteExportSnapshot(
            noteId = noteId,
            systemInDarkTheme = systemInDarkTheme,
            amoledDarkPaper = amoledDarkPaper,
            invertPdfInDarkPaper = invertPdfInDarkPaper
        ) ?: return ExportResult.Error("Note could not be loaded for export.") to null

        val targetFile = withContext(Dispatchers.IO) {
            PdfShareHelper.prepareShareOutputFile(context, options.fileName)
        }

        return try {
            val result = withContext(Dispatchers.IO) {
                FileOutputStream(targetFile).use { fos ->
                    pdfExportEngine.export(
                        noteSnapshot = snapshot,
                        options = options,
                        currentPageIndex = currentPageIndex,
                        outputStream = fos,
                        onProgress = onProgress
                    )
                }
            }
            if (result is ExportResult.Success) {
                val shareIntent = PdfShareHelper.buildSharePdfIntent(
                    context = context,
                    pdfFile = targetFile,
                    shareTitle = snapshot.note.title
                )
                result to shareIntent
            } else {
                runCatching { targetFile.delete() }
                result to null
            }
        } catch (ce: CancellationException) {
            runCatching { targetFile.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { targetFile.delete() }
            ExportResult.Error(t.localizedMessage ?: "Failed to prepare shared PDF.") to null
        }
    }
}
