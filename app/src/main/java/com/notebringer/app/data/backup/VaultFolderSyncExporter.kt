package com.notebringer.app.data.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.notebringer.app.data.audio.AudioNoteRecorder
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.storage.VaultStorageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

data class VaultFolderSyncSummary(
    val copiedCount: Int,
    val unchangedCount: Int,
    val removedCount: Int,
    val folderLabel: String
)

/**
 * Incremental offline folder exporter writing checkpointed `db/notebringer.db` and `vault/` to a
 * user-selected SAF directory (`OpenDocumentTree`) via `android.provider.DocumentsContract`, suitable
 * for third-party local sync tools such as Syncthing.
 */
@Singleton
class VaultFolderSyncExporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: NotebringerDatabase,
    private val vaultStorageManager: VaultStorageManager,
    private val vaultBackupManager: VaultBackupManager,
    private val vaultMutationCoordinator: VaultMutationCoordinator,
    private val audioNoteRecorder: AudioNoteRecorder
) {

    fun resolveTreeDisplayLabel(treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        val tail = docId?.substringAfter(':', docId)?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        return tail ?: "Selected Sync Folder"
    }

    suspend fun exportToFolder(
        treeUri: Uri,
        onProgress: (VaultBackupProgress) -> Unit = {}
    ): Result<VaultFolderSyncSummary> = withContext(Dispatchers.IO) {
        if (audioNoteRecorder.session.value != null) {
            return@withContext Result.failure(
                IllegalStateException("Stop the active audio recording before exporting a snapshot.")
            )
        }
        vaultMutationCoordinator.withExclusiveBackupLock {
            runCatching {
            val resolver = context.contentResolver
            val treeRootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val treeRootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeRootDocId)
            val dirCache = HashMap<String, Uri>().apply { put("", treeRootUri) }

            vaultBackupManager.checkpointDatabaseTruncate()
            val dbFile = context.getDatabasePath(NotebringerDatabase.DATABASE_NAME)
            val vaultRoot = vaultStorageManager.vaultRoot
            val rootCanonicalPath = vaultRoot.canonicalFile.path

            val localFileMap = LinkedHashMap<String, File>()
            val localEntries = mutableListOf<SyncFileEntry>()

            if (dbFile.isFile) {
                val rel = "db/${NotebringerDatabase.DATABASE_NAME}"
                localFileMap[rel] = dbFile
                localEntries += SyncFileEntry(rel, dbFile.length(), dbFile.lastModified())
            }
            vaultRoot.walkTopDown().forEach { file ->
                if (!file.isFile || file.name.endsWith(".tmp")) return@forEach
                val canon = file.canonicalFile.path
                if (!canon.startsWith(rootCanonicalPath + File.separator)) return@forEach
                val rel = "vault/" + canon.removePrefix(rootCanonicalPath + File.separator)
                    .replace(File.separatorChar, '/')
                localFileMap[rel] = file
                localEntries += SyncFileEntry(rel, file.length(), file.lastModified())
            }

            val existingManifestUri = findChildDocument(
                treeUri = treeUri,
                parentDocUri = treeRootUri,
                targetName = SYNC_MANIFEST_NAME
            )?.uri
            val previousManifest = existingManifestUri?.let { mUri ->
                runCatching {
                    resolver.openInputStream(mUri)?.bufferedReader()?.use { reader ->
                        SyncManifest.decodeOrNull(reader.readText())
                    }
                }.getOrNull()
            }

            val syncPlan = VaultFolderSyncPlanner.plan(localEntries, previousManifest)
            val buffer = ByteArray(8 * 1024)
            val totalOps = syncPlan.toCopy.size + syncPlan.removedPaths.size
            var done = 0

            for (entry in syncPlan.toCopy) {
                coroutineContext.ensureActive()
                onProgress(VaultBackupProgress(done, totalOps, "Syncing ${entry.relativePath}"))
                val sourceFile = localFileMap[entry.relativePath] ?: continue
                val parentPath = entry.relativePath.substringBeforeLast('/', missingDelimiterValue = "")
                val fileName = entry.relativePath.substringAfterLast('/')
                val parentUri = ensureDirectoryChain(treeUri, parentPath, dirCache)

                findChildDocument(treeUri, parentUri, fileName)?.let { existing ->
                    runCatching { DocumentsContract.deleteDocument(resolver, existing.uri) }
                }
                val mime = mimeTypeFor(fileName)
                val targetUri = DocumentsContract.createDocument(resolver, parentUri, mime, fileName)
                    ?: error("Failed creating SAF document: ${entry.relativePath}")

                resolver.openOutputStream(targetUri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                        }
                        out.flush()
                    }
                } ?: error("Unable to open SAF output stream for ${entry.relativePath}")
                done++
            }

            for (removedRel in syncPlan.removedPaths) {
                coroutineContext.ensureActive()
                onProgress(VaultBackupProgress(done, totalOps, "Pruning $removedRel"))
                val parentPath = removedRel.substringBeforeLast('/', missingDelimiterValue = "")
                val fileName = removedRel.substringAfterLast('/')
                val parentUri = findDirectoryChainIfExists(treeUri, parentPath, dirCache)
                if (parentUri != null) {
                    findChildDocument(treeUri, parentUri, fileName)?.let { child ->
                        runCatching { DocumentsContract.deleteDocument(resolver, child.uri) }
                    }
                }
                done++
            }

            // Persist updated manifest cleanly at root
            val newManifest = SyncManifest(
                updatedAtEpochMs = System.currentTimeMillis(),
                files = localEntries.associateBy { it.relativePath }
            )
            findChildDocument(treeUri, treeRootUri, SYNC_MANIFEST_NAME)?.let { old ->
                runCatching { DocumentsContract.deleteDocument(resolver, old.uri) }
            }
            val manifestUri = DocumentsContract.createDocument(
                resolver,
                treeRootUri,
                "application/json",
                SYNC_MANIFEST_NAME
            )
            if (manifestUri != null) {
                resolver.openOutputStream(manifestUri)?.use { out ->
                    out.write(newManifest.encodeJson().toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            }

            VaultFolderSyncSummary(
                copiedCount = syncPlan.toCopy.size,
                unchangedCount = syncPlan.unchangedCount,
                removedCount = syncPlan.removedPaths.size,
                folderLabel = resolveTreeDisplayLabel(treeUri)
            )
        }.onFailure { t ->
            if (t is CancellationException) throw t
        }
        }
    }

    private data class ChildDocInfo(
        val uri: Uri,
        val isDirectory: Boolean
    )

    private fun ensureDirectoryChain(
        treeUri: Uri,
        dirPath: String,
        cache: MutableMap<String, Uri>
    ): Uri {
        if (dirPath.isEmpty()) return cache.getValue("")
        cache[dirPath]?.let { return it }

        val segments = dirPath.split('/').filter { it.isNotEmpty() }
        var curPath = ""
        var curUri = cache.getValue("")
        for (segment in segments) {
            curPath = if (curPath.isEmpty()) segment else "$curPath/$segment"
            val cached = cache[curPath]
            if (cached != null) {
                curUri = cached
                continue
            }
            val existing = findChildDocument(treeUri, curUri, segment)
            val nextUri = if (existing != null && existing.isDirectory) {
                existing.uri
            } else {
                DocumentsContract.createDocument(
                    context.contentResolver,
                    curUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    segment
                ) ?: error("Unable to create SAF directory: $curPath")
            }
            cache[curPath] = nextUri
            curUri = nextUri
        }
        return curUri
    }

    private fun findDirectoryChainIfExists(
        treeUri: Uri,
        dirPath: String,
        cache: MutableMap<String, Uri>
    ): Uri? {
        if (dirPath.isEmpty()) return cache.getValue("")
        cache[dirPath]?.let { return it }

        val segments = dirPath.split('/').filter { it.isNotEmpty() }
        var curPath = ""
        var curUri = cache.getValue("")
        for (segment in segments) {
            curPath = if (curPath.isEmpty()) segment else "$curPath/$segment"
            val cached = cache[curPath]
            if (cached != null) {
                curUri = cached
                continue
            }
            val existing = findChildDocument(treeUri, curUri, segment)
            if (existing == null || !existing.isDirectory) return null
            cache[curPath] = existing.uri
            curUri = existing.uri
        }
        return curUri
    }

    private fun findChildDocument(
        treeUri: Uri,
        parentDocUri: Uri,
        targetName: String
    ): ChildDocInfo? {
        val parentDocId = DocumentsContract.getDocumentId(parentDocUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                if (name == targetName && idIdx >= 0) {
                    val docId = cursor.getString(idIdx)
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else ""
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    return ChildDocInfo(
                        uri = childUri,
                        isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    )
                }
            }
        }
        return null
    }

    private fun mimeTypeFor(fileName: String): String = when {
        fileName.endsWith(".pdf", ignoreCase = true) -> "application/pdf"
        fileName.endsWith(".webp", ignoreCase = true) -> "image/webp"
        fileName.endsWith(".m4a", ignoreCase = true) -> "audio/mp4"
        fileName.endsWith(".json", ignoreCase = true) -> "application/json"
        else -> "application/octet-stream"
    }

    companion object {
        private const val SYNC_MANIFEST_NAME = ".notebringer-sync-manifest.json"
    }
}
