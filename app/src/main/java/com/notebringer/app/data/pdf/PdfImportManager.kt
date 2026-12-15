package com.notebringer.app.data.pdf

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.notebringer.app.data.backup.VaultMutationCoordinator
import com.notebringer.app.data.ink.ThumbnailGenerator
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.BranchDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.PageDao
import com.notebringer.app.data.local.dao.StrokeLayerDao
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PageSize
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.local.entity.StrokeLayerEntity
import com.notebringer.app.data.local.entity.newVaultId
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.repository.TagsCacheSyncHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

data class PdfImportProgress(
    val currentPage: Int,
    val totalPages: Int
)

sealed interface PdfImportResult {
    data class Success(val note: NoteEntity) : PdfImportResult
    data object Cancelled : PdfImportResult
    data class Error(val message: String) : PdfImportResult
}

@Singleton
class PdfImportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: NotebringerDatabase,
    private val noteDao: NoteDao,
    private val pageDao: PageDao,
    private val strokeLayerDao: StrokeLayerDao,
    private val branchDao: BranchDao,
    private val vaultStorageManager: VaultStorageManager,
    private val pdfBackgroundRenderer: PdfBackgroundRenderer,
    private val thumbnailGenerator: ThumbnailGenerator,
    private val tagsCacheSyncHelper: TagsCacheSyncHelper,
    private val vaultMutationCoordinator: VaultMutationCoordinator
) {
    suspend fun importPdf(
        uri: Uri,
        folderId: String?,
        onProgress: (PdfImportProgress) -> Unit
    ): PdfImportResult = withContext(Dispatchers.IO) {
        vaultMutationCoordinator.withVaultWriteLock {
            val noteId = newVaultId()
            val sourcePdfRelPath = vaultStorageManager.defaultSourcePdfRelativePath(noteId)
            val thumbRelPath = vaultStorageManager.defaultThumbnailRelativePath(noteId)

            try {
                vaultStorageManager.ensureNoteDirectory(noteId)
            val destPdfFile = vaultStorageManager.resolveVaultFile(sourcePdfRelPath)
            copyUriAtomically(uri, destPdfFile)

            coroutineContext.ensureActive()

            val pfd = ParcelFileDescriptor.open(destPdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val pages = mutableListOf<PageEntity>()
            val layers = mutableListOf<StrokeLayerEntity>()
            val now = System.currentTimeMillis()

            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val pageCount = renderer.pageCount
                    if (pageCount <= 0) {
                        throw IOException("Selected PDF contains no pages.")
                    }

                    for (i in 0 until pageCount) {
                        coroutineContext.ensureActive()
                        onProgress(PdfImportProgress(currentPage = i + 1, totalPages = pageCount))

                        val (widthPt, heightPt) = renderer.openPage(i).use { page ->
                            page.width.toFloat().coerceAtLeast(72f) to
                                page.height.toFloat().coerceAtLeast(72f)
                        }

                        val pageId = newVaultId()
                        val layerId = newVaultId()
                        pages += PageEntity(
                            id = pageId,
                            noteId = noteId,
                            pageIndex = i,
                            widthPt = widthPt,
                            heightPt = heightPt,
                            backgroundPdfPageIndex = i,
                            updatedAt = now
                        )
                        layers += StrokeLayerEntity(
                            id = layerId,
                            pageId = pageId,
                            noteId = noteId,
                            layerOrder = 0,
                            fileRelativePath = vaultStorageManager.defaultStrokeLayerRelativePath(noteId, layerId),
                            updatedAt = now
                        )
                    }
                }
            }

            coroutineContext.ensureActive()

            val resolvedTitle = resolveDisplayTitle(uri)
            val note = NoteEntity(
                id = noteId,
                folderId = null,
                parentNoteId = null,
                isFolder = false,
                title = resolvedTitle,
                pageMode = PageMode.PAGED,
                defaultPageSize = PageSize.CUSTOM,
                defaultTemplate = PaperTemplate.BLANK,
                paperTheme = PaperTheme.LIGHT,
                sourcePdfRelativePath = sourcePdfRelPath,
                thumbnailRelativePath = thumbRelPath,
                createdAt = now,
                updatedAt = now
            )

            // Generate Page 0 thumbnail with PDF background before committing
            val firstPage = pages.first()
            val pdfThumbBg = pdfBackgroundRenderer.renderDisplayPage(
                relativePath = sourcePdfRelPath,
                pageIndex = 0,
                requestedLongestEdgePx = 720
            )
            try {
                thumbnailGenerator.writeThumbnailWebpAtomically(
                    targetFile = vaultStorageManager.resolveVaultFile(thumbRelPath),
                    page = firstPage,
                    strokes = emptyList(),
                    template = PaperTemplate.BLANK,
                    paperTheme = PaperTheme.LIGHT,
                    systemInDarkTheme = false,
                    amoledDarkPaper = false,
                    pdfBackgroundBitmap = pdfThumbBg
                )
            } finally {
                // Keep cached display tile intact; ThumbnailGenerator writes WebP cleanly
            }

            database.withTransaction {
                val validParentId = folderId?.takeIf { pid ->
                    val p = noteDao.getById(pid)
                    p != null && !p.isTrashed
                }
                noteDao.upsert(note)
                pages.forEach { pageDao.upsert(it) }
                layers.forEach { strokeLayerDao.upsert(it) }
                val branchPos = if (validParentId == null) {
                    branchDao.nextRootPosition()
                } else {
                    branchDao.nextChildPosition(validParentId)
                }
                branchDao.upsert(
                    BranchEntity(
                        branchId = newVaultId(),
                        noteId = noteId,
                        parentNoteId = validParentId,
                        notePosition = branchPos,
                        createdAt = now,
                        updatedAt = now
                    )
                )
                tagsCacheSyncHelper.syncSubtree(noteId)
            }

            PdfImportResult.Success(note)
            } catch (cancel: CancellationException) {
                pdfBackgroundRenderer.releaseNoteDocuments(noteId)
                vaultStorageManager.deleteNoteDirectory(noteId)
                throw cancel
            } catch (_: SecurityException) {
                pdfBackgroundRenderer.releaseNoteDocuments(noteId)
                vaultStorageManager.deleteNoteDirectory(noteId)
                PdfImportResult.Error("Cannot import password-protected PDF.")
            } catch (io: IOException) {
                pdfBackgroundRenderer.releaseNoteDocuments(noteId)
                vaultStorageManager.deleteNoteDirectory(noteId)
                PdfImportResult.Error(io.message ?: "Unable to read the selected PDF file.")
            } catch (ex: Exception) {
                pdfBackgroundRenderer.releaseNoteDocuments(noteId)
                vaultStorageManager.deleteNoteDirectory(noteId)
                PdfImportResult.Error(ex.message ?: "PDF import failed.")
            }
        }
    }

    private suspend fun copyUriAtomically(uri: Uri, targetFile: File) {
        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Cannot open selected PDF stream.")

        inputStream.use { input ->
            FileOutputStream(tmpFile).use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                }
                output.flush()
                output.fd.sync()
            }
        }

        try {
            Files.move(
                tmpFile.toPath(),
                targetFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmpFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun resolveDisplayTitle(uri: Uri): String {
        val rawName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
                }
        }.getOrNull() ?: uri.lastPathSegment

        val cleaned = rawName.orEmpty().trim()
        val withoutExt = if (cleaned.endsWith(".pdf", ignoreCase = true)) {
            cleaned.dropLast(4).trim()
        } else {
            cleaned
        }
        return withoutExt.ifEmpty { "Imported PDF" }
    }
}
