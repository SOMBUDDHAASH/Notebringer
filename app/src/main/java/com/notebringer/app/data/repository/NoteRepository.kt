package com.notebringer.app.data.repository

import androidx.room.withTransaction
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.BranchDao
import com.notebringer.app.data.local.dao.FolderDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.PageDao
import com.notebringer.app.data.local.dao.StrokeLayerDao
import com.notebringer.app.data.local.entity.BranchEntity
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
import com.notebringer.app.domain.model.BranchTreeBuilder
import com.notebringer.app.domain.model.LibraryFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

enum class BranchRemovalOutcome {
    REMOVED_CLONE,
    MOVED_NOTE_TO_TRASH,
    NOT_FOUND
}

@Singleton
class NoteRepository @Inject constructor(
    private val database: NotebringerDatabase,
    private val noteDao: NoteDao,
    private val pageDao: PageDao,
    private val strokeLayerDao: StrokeLayerDao,
    private val folderDao: FolderDao,
    private val branchDao: BranchDao,
    private val tagsCacheSyncHelper: TagsCacheSyncHelper,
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
                is LibraryFilter.Branch -> noteDao.observeDirectBranchChildNotes(filter.parentNoteId)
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

    fun observeActiveBranches(): Flow<List<BranchEntity>> =
        branchDao.observeAllActiveBranches()

    fun observeBranchesForNote(noteId: String): Flow<List<BranchEntity>> =
        branchDao.observeBranchesForNote(noteId)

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
        val effectiveParentId = parentNoteId ?: folderId
        val resolvedFolderId = folderId ?: parentNoteId?.let { noteDao.getById(it)?.folderId }
        val noteId = newVaultId()
        val pageId = newVaultId()
        val layerId = newVaultId()

        val note = NoteEntity(
            id = noteId,
            folderId = resolvedFolderId,
            parentNoteId = parentNoteId,
            isFolder = false,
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
            val branchPos = if (effectiveParentId == null) {
                branchDao.nextRootPosition()
            } else {
                branchDao.nextChildPosition(effectiveParentId)
            }
            branchDao.upsert(
                BranchEntity(
                    branchId = newVaultId(),
                    noteId = noteId,
                    parentNoteId = effectiveParentId,
                    notePosition = branchPos,
                    isExpanded = true,
                    createdAt = now,
                    updatedAt = now
                )
            )
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
        return note
    }

    suspend fun cloneNoteToParent(
        noteId: String,
        targetParentNoteId: String?,
        prefix: String? = null
    ): BranchEntity? {
        val note = noteDao.getById(noteId) ?: return null
        if (note.isTrashed) return null
        if (targetParentNoteId != null) {
            val parent = noteDao.getById(targetParentNoteId) ?: return null
            if (parent.isTrashed) return null
        }

        val activeBranches = branchDao.getAllActiveBranches()
        if (BranchTreeBuilder.wouldCreateCycle(noteId, targetParentNoteId, activeBranches)) {
            return null
        }

        val existing = if (targetParentNoteId == null) {
            branchDao.findRootBranch(noteId)
        } else {
            branchDao.findBranch(noteId, targetParentNoteId)
        }
        if (existing != null) return null

        val now = System.currentTimeMillis()
        val pos = if (targetParentNoteId == null) {
            branchDao.nextRootPosition()
        } else {
            branchDao.nextChildPosition(targetParentNoteId)
        }
        val clonedBranch = BranchEntity(
            branchId = newVaultId(),
            noteId = noteId,
            parentNoteId = targetParentNoteId,
            prefix = prefix?.trim()?.takeIf { it.isNotEmpty() },
            notePosition = pos,
            isExpanded = true,
            createdAt = now,
            updatedAt = now
        )
        database.withTransaction {
            branchDao.upsert(clonedBranch)
            noteDao.touchUpdatedAt(noteId, now)
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
        return clonedBranch
    }

    suspend fun moveBranch(branchId: String, newParentNoteId: String?): Boolean {
        val branch = branchDao.getById(branchId) ?: return false
        if (branch.parentNoteId == newParentNoteId) return true
        val activeBranches = branchDao.getAllActiveBranches()
        if (BranchTreeBuilder.wouldCreateCycle(branch.noteId, newParentNoteId, activeBranches)) {
            return false
        }
        val duplicate = if (newParentNoteId == null) {
            branchDao.findRootBranch(branch.noteId)
        } else {
            branchDao.findBranch(branch.noteId, newParentNoteId)
        }
        if (duplicate != null && duplicate.branchId != branchId) {
            return false
        }
        val now = System.currentTimeMillis()
        database.withTransaction {
            val nextPos = if (newParentNoteId == null) {
                branchDao.nextRootPosition()
            } else {
                branchDao.nextChildPosition(newParentNoteId)
            }
            branchDao.moveBranch(branchId, newParentNoteId, nextPos, now)
            val allNoteBranches = branchDao.getBranchesForNote(branch.noteId)
            if (allNoteBranches.size <= 1) {
                noteDao.setParentNote(branch.noteId, newParentNoteId, now)
            }
            tagsCacheSyncHelper.syncSubtree(branch.noteId)
        }
        return true
    }

    suspend fun setBranchExpanded(branchId: String, isExpanded: Boolean) {
        branchDao.setExpanded(branchId, isExpanded, System.currentTimeMillis())
    }

    suspend fun removeBranchOrTrashNote(branchId: String): BranchRemovalOutcome {
        val branch = branchDao.getById(branchId) ?: return BranchRemovalOutcome.NOT_FOUND
        val allActiveNotes = noteDao.getAllActiveNotes().associateBy { it.id }
        val activeBranchesForNote = branchDao.getBranchesForNote(branch.noteId).filter { b ->
            val pOk = b.parentNoteId == null || (allActiveNotes[b.parentNoteId]?.isTrashed == false)
            pOk
        }

        if (activeBranchesForNote.size > 1) {
            database.withTransaction {
                branchDao.deleteBranch(branchId)
                noteDao.touchUpdatedAt(branch.noteId, System.currentTimeMillis())
                tagsCacheSyncHelper.syncSubtree(branch.noteId)
            }
            return BranchRemovalOutcome.REMOVED_CLONE
        }

        moveNoteToTrash(branch.noteId)
        return BranchRemovalOutcome.MOVED_NOTE_TO_TRASH
    }

    suspend fun renameNote(noteId: String, title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        val now = System.currentTimeMillis()
        database.withTransaction {
            noteDao.rename(noteId, trimmed, now)
            val existingNote = noteDao.getById(noteId)
            if (existingNote?.isFolder == true) {
                folderDao.getById(noteId)?.let { f ->
                    folderDao.rename(noteId, trimmed, f.colorArgb, now)
                }
            }
        }
    }

    suspend fun moveNoteToFolder(noteId: String, folderId: String?) {
        val now = System.currentTimeMillis()
        database.withTransaction {
            noteDao.moveToFolder(noteId, folderId, now)
            val primaryBranch = branchDao.getBranchesForNote(noteId).firstOrNull()
            if (primaryBranch != null) {
                val activeBranches = branchDao.getAllActiveBranches()
                val duplicate = if (folderId == null) {
                    branchDao.findRootBranch(noteId)
                } else {
                    branchDao.findBranch(noteId, folderId)
                }
                if (!BranchTreeBuilder.wouldCreateCycle(noteId, folderId, activeBranches) &&
                    (duplicate == null || duplicate.branchId == primaryBranch.branchId)
                ) {
                    val pos = if (folderId == null) branchDao.nextRootPosition() else branchDao.nextChildPosition(folderId)
                    branchDao.moveBranch(primaryBranch.branchId, folderId, pos, now)
                }
            }
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
    }

    suspend fun setParentNote(noteId: String, parentNoteId: String?): Boolean {
        val activeBranches = branchDao.getAllActiveBranches()
        if (BranchTreeBuilder.wouldCreateCycle(noteId, parentNoteId, activeBranches)) {
            return false
        }
        val now = System.currentTimeMillis()
        database.withTransaction {
            noteDao.setParentNote(noteId, parentNoteId, now)
            val primaryBranch = branchDao.getBranchesForNote(noteId).firstOrNull()
            val pos = if (parentNoteId == null) branchDao.nextRootPosition() else branchDao.nextChildPosition(parentNoteId)
            if (primaryBranch != null) {
                branchDao.moveBranch(primaryBranch.branchId, parentNoteId, pos, now)
            } else {
                branchDao.upsert(
                    BranchEntity(
                        branchId = newVaultId(),
                        noteId = noteId,
                        parentNoteId = parentNoteId,
                        notePosition = pos,
                        createdAt = now,
                        updatedAt = now
                    )
                )
            }
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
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
        database.withTransaction {
            val allBranches = branchDao.getAllBranches()
            val allNotes = noteDao.getAllActiveNotes().associateBy { it.id }
            val toTrash = LinkedHashSet<String>()
            toTrash += noteId

            // Trash descendants only if they have no other live parent outside the trashed subtree
            var changed: Boolean
            do {
                changed = false
                for ((candidateId, _) in allNotes) {
                    if (candidateId in toTrash) continue
                    val incoming = allBranches.filter { it.noteId == candidateId }
                    if (incoming.isEmpty()) continue
                    val hasSurvivingBranch = incoming.any { br ->
                        val pid = br.parentNoteId
                        pid == null || (pid !in toTrash && allNotes[pid]?.isTrashed == false)
                    }
                    if (!hasSurvivingBranch) {
                        toTrash += candidateId
                        changed = true
                    }
                }
            } while (changed)

            noteDao.moveToTrashBulk(toTrash.toList(), System.currentTimeMillis())
        }
    }

    suspend fun restoreNoteFromTrash(noteId: String) {
        database.withTransaction {
            val note = noteDao.getById(noteId) ?: return@withTransaction
            val now = System.currentTimeMillis()
            val parentFolder = note.folderId?.let { folderDao.getById(it) }
            if (parentFolder == null || parentFolder.isTrashed) {
                noteDao.detachFromFolder(noteId, now)
            }
            val branches = branchDao.getBranchesForNote(noteId)
            val allActive = noteDao.getAllActiveNotes().associateBy { it.id }
            val hasLivePlacement = branches.any { br ->
                br.parentNoteId == null || br.parentNoteId in allActive
            }
            if (!hasLivePlacement) {
                val firstBranch = branches.firstOrNull()
                if (firstBranch != null && branchDao.findRootBranch(noteId) == null) {
                    branchDao.moveBranch(firstBranch.branchId, null, branchDao.nextRootPosition(), now)
                } else if (firstBranch == null) {
                    branchDao.upsert(
                        BranchEntity(
                            branchId = newVaultId(),
                            noteId = noteId,
                            parentNoteId = null,
                            notePosition = branchDao.nextRootPosition(),
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                }
            }
            noteDao.restoreFromTrash(noteId, now)
            tagsCacheSyncHelper.syncSubtree(noteId)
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
