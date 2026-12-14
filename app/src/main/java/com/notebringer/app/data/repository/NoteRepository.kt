package com.notebringer.app.data.repository

import androidx.room.withTransaction
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.FolderDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.PageDao
import com.notebringer.app.data.local.dao.StrokeLayerDao
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteSortOption
import com.notebringer.app.data.local.entity.NoteWithPages
import com.notebringer.app.data.local.entity.NoteWithTags
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PageSize
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.local.entity.StrokeLayerEntity
import com.notebringer.app.data.local.entity.newVaultId
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.local.util.FtsQuerySanitizer
import com.notebringer.app.data.pdf.PdfBackgroundRenderer
import com.notebringer.app.domain.model.LibraryFilter
import com.notebringer.app.domain.model.NoteHierarchyTreeBuilder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NoteRepository @Inject constructor(
    private val database: NotebringerDatabase,
    private val noteDao: NoteDao,
    private val pageDao: PageDao,
    private val strokeLayerDao: StrokeLayerDao,
    private val folderDao: FolderDao,
    private val vaultStorageManager: VaultStorageManager,
    private val pdfBackgroundRenderer: PdfBackgroundRenderer
) {
    fun observeNotes(
        filter: LibraryFilter,
        searchQuery: String,
        sortOption: NoteSortOption
    ): Flow<List<NoteWithTags>> {
        val sanitizedQuery = FtsQuerySanitizer.toPrefixQuery(searchQuery)
        val sourceFlow = if (sanitizedQuery != null) {
            noteDao.searchUnlockedNotes(sanitizedQuery)
        } else {
            when (filter) {
                LibraryFilter.AllNotes -> noteDao.observeAllActiveNotes()
                LibraryFilter.Uncategorized -> noteDao.observeNotesInFolder(null)
                LibraryFilter.Favorites -> noteDao.observeFavoriteNotes()
                is LibraryFilter.Folder -> noteDao.observeNotesInFolder(filter.folderId)
                is LibraryFilter.Tag -> noteDao.observeNotesByTag(filter.tagId)
            }
        }
        return sourceFlow.map { list -> sortNotes(list, sortOption) }
    }

    fun observeTrashedNotes(): Flow<List<NoteWithTags>> =
        noteDao.observeTrashedNotes()

    fun observeNoteWithPages(noteId: String): Flow<NoteWithPages?> =
        noteDao.observeNoteWithPages(noteId)

    fun observeActiveNoteHierarchy(): Flow<List<NoteEntity>> =
        noteDao.observeActiveNoteHierarchy()

    fun observeChildNotes(parentNoteId: String): Flow<List<NoteEntity>> =
        noteDao.observeChildNotes(parentNoteId)

    suspend fun getAllActiveNotes(): List<NoteEntity> =
        noteDao.getAllActiveNotes()

    suspend fun findActiveNoteByTitle(title: String): NoteEntity? =
        noteDao.findActiveNoteByTitle(title)

    suspend fun createNote(
        title: String,
        folderId: String? = null,
        parentNoteId: String? = null,
        pageMode: PageMode = PageMode.PAGED,
        pageSize: PageSize = PageSize.A4,
        template: PaperTemplate = PaperTemplate.BLANK,
        paperTheme: PaperTheme = PaperTheme.SYSTEM
    ): NoteEntity {
        val now = System.currentTimeMillis()
        val resolvedFolderId = folderId ?: parentNoteId?.let { noteDao.getById(it)?.folderId }
        val noteId = newVaultId()
        val pageId = newVaultId()
        val layerId = newVaultId()

        val note = NoteEntity(
            id = noteId,
            folderId = resolvedFolderId,
            parentNoteId = parentNoteId,
            title = title.trim().ifEmpty { "Untitled Note" },
            pageMode = pageMode,
            defaultPageSize = pageSize,
            defaultTemplate = template,
            paperTheme = paperTheme,
            createdAt = now,
            updatedAt = now
        )
        val firstPage = PageEntity(
            id = pageId,
            noteId = noteId,
            pageIndex = 0,
            widthPt = pageSize.widthPt,
            heightPt = pageSize.heightPt,
            updatedAt = now
        )
        val firstLayer = StrokeLayerEntity(
            id = layerId,
            pageId = pageId,
            noteId = noteId,
            layerOrder = 0,
            fileRelativePath = vaultStorageManager.defaultStrokeLayerRelativePath(noteId, layerId),
            updatedAt = now
        )

        vaultStorageManager.ensureNoteDirectory(noteId)
        database.withTransaction {
            noteDao.upsert(note)
            pageDao.upsert(firstPage)
            strokeLayerDao.upsert(firstLayer)
        }
        return note
    }

    suspend fun renameNote(noteId: String, title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        noteDao.rename(noteId, trimmed, System.currentTimeMillis())
    }

    suspend fun moveNoteToFolder(noteId: String, folderId: String?) {
        noteDao.moveToFolder(noteId, folderId, System.currentTimeMillis())
    }

    suspend fun setParentNote(noteId: String, parentNoteId: String?): Boolean {
        val allById = noteDao.getAllActiveNotes().associateBy { it.id }
        if (NoteHierarchyTreeBuilder.wouldCreateCycle(noteId, parentNoteId, allById)) {
            return false
        }
        noteDao.setParentNote(noteId, parentNoteId, System.currentTimeMillis())
        return true
    }

    suspend fun setPinned(noteId: String, pinned: Boolean) {
        noteDao.setPinned(noteId, pinned, System.currentTimeMillis())
    }

    suspend fun setFavorite(noteId: String, favorite: Boolean) {
        noteDao.setFavorite(noteId, favorite, System.currentTimeMillis())
    }

    suspend fun setLocked(noteId: String, locked: Boolean) {
        noteDao.setLocked(noteId, locked, System.currentTimeMillis())
    }

    suspend fun moveNoteToTrash(noteId: String) {
        noteDao.moveToTrash(noteId, System.currentTimeMillis())
    }

    suspend fun restoreNoteFromTrash(noteId: String) {
        database.withTransaction {
            val note = noteDao.getById(noteId) ?: return@withTransaction
            val now = System.currentTimeMillis()
            val parentFolder = note.folderId?.let { folderDao.getById(it) }
            if (parentFolder == null || parentFolder.isTrashed) {
                noteDao.detachFromFolder(noteId, now)
            }
            noteDao.restoreFromTrash(noteId, now)
        }
    }

    suspend fun deleteNotePermanently(noteId: String) {
        pdfBackgroundRenderer.releaseNoteDocuments(noteId)
        noteDao.deletePermanently(noteId)
        vaultStorageManager.deleteNoteDirectory(noteId)
    }

    suspend fun emptyTrash() {
        val trashedNoteIds = database.withTransaction {
            val ids = noteDao.getTrashedNoteIds()
            ids.forEach { pdfBackgroundRenderer.releaseNoteDocuments(it) }
            noteDao.emptyTrash()
            folderDao.emptyTrashedFolders()
            ids
        }
        trashedNoteIds.forEach { noteId ->
            vaultStorageManager.deleteNoteDirectory(noteId)
        }
    }

    private fun sortNotes(
        notes: List<NoteWithTags>,
        sortOption: NoteSortOption
    ): List<NoteWithTags> {
        val comparator: Comparator<NoteWithTags> = when (sortOption) {
            NoteSortOption.GROUP_BY_DATE,
            NoteSortOption.UPDATED_DESC ->
                compareByDescending<NoteWithTags> { it.note.isPinned }
                    .thenByDescending { it.note.updatedAt }
            NoteSortOption.UPDATED_ASC ->
                compareByDescending<NoteWithTags> { it.note.isPinned }
                    .thenBy { it.note.updatedAt }
            NoteSortOption.CREATED_DESC ->
                compareByDescending<NoteWithTags> { it.note.isPinned }
                    .thenByDescending { it.note.createdAt }
            NoteSortOption.TITLE_ASC ->
                compareByDescending<NoteWithTags> { it.note.isPinned }
                    .thenBy { it.note.title.lowercase() }
            NoteSortOption.TITLE_DESC ->
                compareByDescending<NoteWithTags> { it.note.isPinned }
                    .thenByDescending { it.note.title.lowercase() }
        }
        return notes.sortedWith(comparator)
    }
}
