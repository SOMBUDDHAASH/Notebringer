package com.notebringer.app.data.local.storage

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages the on-disk local-first vault structure under `filesDir/vault/notes/<noteId>/`:
 * - `strokes/<layerId>.ink`
 * - `assets/<blockId>.webp` / `<blockId>.m4a`
 * - `thumb.webp`
 * - `source.pdf`
 */
@Singleton
class VaultStorageManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val vaultRoot: File
        get() = File(context.filesDir, VAULT_DIR_NAME).apply { mkdirs() }

    val notesRoot: File
        get() = File(vaultRoot, NOTES_DIR_NAME).apply { mkdirs() }

    suspend fun ensureNoteDirectory(noteId: String): File = withContext(Dispatchers.IO) {
        val noteDir = noteDirectory(noteId)
        File(noteDir, STROKES_DIR_NAME).mkdirs()
        File(noteDir, ASSETS_DIR_NAME).mkdirs()
        noteDir
    }

    fun noteDirectory(noteId: String): File {
        require(isSafeSegment(noteId)) { "Invalid noteId segment: $noteId" }
        return File(notesRoot, noteId)
    }

    fun defaultStrokeLayerRelativePath(noteId: String, layerId: String): String {
        require(isSafeSegment(noteId) && isSafeSegment(layerId))
        return "$NOTES_DIR_NAME/$noteId/$STROKES_DIR_NAME/$layerId.ink"
    }

    fun defaultThumbnailRelativePath(noteId: String): String {
        require(isSafeSegment(noteId))
        return "$NOTES_DIR_NAME/$noteId/$THUMBNAIL_FILE_NAME"
    }

    fun defaultSourcePdfRelativePath(noteId: String): String {
        require(isSafeSegment(noteId))
        return "$NOTES_DIR_NAME/$noteId/$SOURCE_PDF_FILE_NAME"
    }

    fun defaultAssetRelativePath(noteId: String, assetFileName: String): String {
        require(isSafeSegment(noteId) && isSafeSegment(assetFileName))
        return "$NOTES_DIR_NAME/$noteId/$ASSETS_DIR_NAME/$assetFileName"
    }

    fun deleteRelativeFileQuietly(relativePath: String): Boolean =
        runCatching {
            val file = resolveVaultFile(relativePath)
            if (file.isFile) file.delete() else true
        }.getOrDefault(false)

    fun brushPresetsFile(): File = File(vaultRoot, BRUSH_PRESETS_FILE_NAME)

    fun editorPreferencesFile(): File = File(vaultRoot, EDITOR_PREFS_FILE_NAME)

    fun resolveVaultFile(relativePath: String): File {
        val rootCanonical = vaultRoot.canonicalFile
        val target = File(rootCanonical, relativePath).canonicalFile
        require(target.path.startsWith(rootCanonical.path + File.separator)) {
            "Path escapes vault root: $relativePath"
        }
        return target
    }

    suspend fun deleteNoteDirectory(noteId: String): Boolean = withContext(Dispatchers.IO) {
        val noteDir = noteDirectory(noteId)
        if (!noteDir.exists()) return@withContext true
        noteDir.deleteRecursively()
    }

    private fun isSafeSegment(segment: String): Boolean =
        segment.isNotBlank() &&
            !segment.contains('/') &&
            !segment.contains('\\') &&
            !segment.contains("..")

    companion object {
        const val VAULT_DIR_NAME = "vault"
        const val NOTES_DIR_NAME = "notes"
        const val STROKES_DIR_NAME = "strokes"
        const val ASSETS_DIR_NAME = "assets"
        const val THUMBNAIL_FILE_NAME = "thumb.webp"
        const val SOURCE_PDF_FILE_NAME = "source.pdf"
        const val BRUSH_PRESETS_FILE_NAME = "brush_presets.json"
        const val EDITOR_PREFS_FILE_NAME = "editor_prefs.json"
    }
}
