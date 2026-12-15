package com.notebringer.app.data.repository

import androidx.room.withTransaction
import com.notebringer.app.data.backup.VaultMutationCoordinator
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.AttributeDao
import com.notebringer.app.data.local.dao.BranchDao
import com.notebringer.app.data.local.dao.FolderDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.PageDao
import com.notebringer.app.data.local.dao.StrokeLayerDao
import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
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
import com.notebringer.app.data.pkm.SavedSearchHelper
import com.notebringer.app.data.pkm.TriliumSearchEngine
import com.notebringer.app.data.pkm.TriliumSearchParser
import com.notebringer.app.domain.model.BranchTreeBuilder
import com.notebringer.app.domain.model.LibraryFilter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

data class LibraryQueryResult(
    val notes: List<NoteWithTags>,
    val parseHint: String? = null,
    val activeSavedSearchQuery: String? = null,
    val activeSavedSearchTitle: String? = null
)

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
    private val attributeDao: AttributeDao,
    private val tagsCacheSyncHelper: TagsCacheSyncHelper,
    private val vaultStorageManager: VaultStorageManager,
    private val pdfBackgroundRenderer: PdfBackgroundRenderer,
    private val vaultMutationCoordinator: VaultMutationCoordinator
) {
    fun observeNotes(
        filter: LibraryFilter,
        searchQuery: String,
        sortOption: NoteSortOption
    ): Flow<List<NoteWithTags>> =
        observeNotesWithMetadata(filter, searchQuery, sortOption).map { it.notes }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeNotesWithMetadata(
        filter: LibraryFilter,
        searchQuery: String,
        sortOption: NoteSortOption
    ): Flow<LibraryQueryResult> {
        if (searchQuery.isNotBlank()) {
            return observeTriliumSearch(
                rawQuery = searchQuery,
                sortOption = sortOption,
                excludeNoteId = (filter as? LibraryFilter.SavedSearch)?.savedSearchNoteId,
                savedSearchTitle = null
            )
        }
        if (filter is LibraryFilter.SavedSearch) {
            return combine(
                noteDao.observeActiveNoteHierarchy(),
                attributeDao.observeAttributesForNote(filter.savedSearchNoteId)
            ) { allActive, ownedAttrs ->
                val searchNote = allActive.firstOrNull { it.id == filter.savedSearchNoteId }
                val storedQuery = SavedSearchHelper.getSavedSearchQuery(filter.savedSearchNoteId, ownedAttrs)
                    ?: ""
                searchNote?.title to storedQuery
            }.flatMapLatest { (title, storedQuery) ->
                if (storedQuery.isBlank()) {
                    kotlinx.coroutines.flow.flowOf(
                        LibraryQueryResult(
                            notes = emptyList(),
                            parseHint = null,
                            activeSavedSearchQuery = "",
                            activeSavedSearchTitle = title ?: "Saved Search"
                        )
                    )
                } else {
                    observeTriliumSearch(
                        rawQuery = storedQuery,
                        sortOption = sortOption,
                        excludeNoteId = filter.savedSearchNoteId,
                        savedSearchTitle = title ?: "Saved Search"
                    )
                }
            }
        }

        val sourceFlow = when (filter) {
            LibraryFilter.AllNotes -> noteDao.observeAllActiveNotes()
            LibraryFilter.Uncategorized -> noteDao.observeNotesInFolder(null)
            LibraryFilter.Favorites -> noteDao.observeFavoriteNotes()
            is LibraryFilter.Folder -> noteDao.observeNotesInFolder(filter.folderId)
            is LibraryFilter.Branch -> noteDao.observeDirectBranchChildNotes(filter.parentNoteId)
            is LibraryFilter.Tag -> noteDao.observeNotesByTag(filter.tagId)
            is LibraryFilter.SavedSearch -> noteDao.observeAllActiveNotes()
        }
        return sourceFlow.map { list ->
            LibraryQueryResult(notes = sortNotes(list, sortOption))
        }
    }

    private fun observeTriliumSearch(
        rawQuery: String,
        sortOption: NoteSortOption,
        excludeNoteId: String?,
        savedSearchTitle: String?
    ): Flow<LibraryQueryResult> {
        val parseResult = TriliumSearchParser.parse(rawQuery)
        val preFilterQuery = parseResult.requiredPositiveFtsTerms
            .takeIf { it.isNotEmpty() }
            ?.let { terms -> FtsQuerySanitizer.toPrefixQuery(terms.joinToString(" ")) }
        val candidateFlow = if (preFilterQuery != null) {
            noteDao.searchUnlockedNotes(preFilterQuery)
        } else {
            noteDao.observeAllActiveUnlockedNotes()
        }
        return combine(
            candidateFlow,
            noteDao.observeActiveNoteHierarchy(),
            branchDao.observeAllActiveBranches(),
            attributeDao.observeAllAttributes()
        ) { candidates, allActiveNotes, allActiveBranches, allAttributes ->
            val evaluated = TriliumSearchEngine.evaluateParsed(
                candidates = candidates,
                allActiveNotes = allActiveNotes,
                allActiveBranches = allActiveBranches,
                allAttributes = allAttributes,
                parseResult = parseResult,
                excludeNoteId = excludeNoteId
            )
            LibraryQueryResult(
                notes = sortNotes(evaluated, sortOption),
                parseHint = parseResult.primaryHint,
                activeSavedSearchQuery = if (savedSearchTitle != null) rawQuery else null,
                activeSavedSearchTitle = savedSearchTitle
            )
        }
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
    ): NoteEntity = vaultMutationCoordinator.withVaultWriteLock {
        val now = System.currentTimeMillis()
        val requestedParentId = parentNoteId ?: folderId
        val noteId = newVaultId()
        val pageId = newVaultId()
        val layerId = newVaultId()

        val note = NoteEntity(
            id = noteId,
            folderId = null,
            parentNoteId = null,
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
            val validParentId = requestedParentId?.takeIf { pid ->
                val p = noteDao.getById(pid)
                p != null && !p.isTrashed
            }
            noteDao.upsert(note)
            pageDao.upsert(firstPage)
            strokeLayerDao.upsert(firstLayer)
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
                    isExpanded = true,
                    createdAt = now,
                    updatedAt = now
                )
            )
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
        note
    }

    suspend fun createSavedSearchNote(
        title: String,
        searchQuery: String,
        parentNoteId: String? = null
    ): NoteEntity = vaultMutationCoordinator.withVaultWriteLock {
        val now = System.currentTimeMillis()
        val trimmedQuery = searchQuery.trim()
        val resolvedTitle = title.trim().ifEmpty {
            trimmedQuery.take(36).ifEmpty { "Saved Search" }
        }
        val noteId = newVaultId()
        val pageId = newVaultId()
        val layerId = newVaultId()

        val note = NoteEntity(
            id = noteId,
            folderId = null,
            parentNoteId = null,
            isFolder = false,
            title = resolvedTitle,
            pageMode = PageMode.PAGED,
            defaultPageSize = PageSize.A4,
            defaultTemplate = PaperTemplate.BLANK,
            paperTheme = PaperTheme.SYSTEM,
            createdAt = now,
            updatedAt = now
        )
        val firstPage = PageEntity(
            id = pageId,
            noteId = noteId,
            pageIndex = 0,
            widthPt = PageSize.A4.widthPt,
            heightPt = PageSize.A4.heightPt,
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
            val validParentId = parentNoteId?.takeIf { pid ->
                val p = noteDao.getById(pid)
                p != null && !p.isTrashed
            }
            noteDao.upsert(note)
            pageDao.upsert(firstPage)
            strokeLayerDao.upsert(firstLayer)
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
                    isExpanded = true,
                    createdAt = now,
                    updatedAt = now
                )
            )
            attributeDao.upsert(
                AttributeEntity(
                    id = newVaultId(),
                    noteId = noteId,
                    type = AttributeType.LABEL,
                    name = SavedSearchHelper.SAVED_SEARCH_LABEL,
                    value = "true",
                    isInheritable = false,
                    position = 0,
                    createdAt = now
                )
            )
            attributeDao.upsert(
                AttributeEntity(
                    id = newVaultId(),
                    noteId = noteId,
                    type = AttributeType.LABEL,
                    name = SavedSearchHelper.SEARCH_STRING_LABEL,
                    value = trimmedQuery,
                    isInheritable = false,
                    position = 1,
                    createdAt = now
                )
            )
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
        note
    }

    suspend fun updateSavedSearchQuery(noteId: String, rawQuery: String): Boolean =
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val note = noteDao.getById(noteId) ?: return@withTransaction false
                if (note.isTrashed) return@withTransaction false
                val now = System.currentTimeMillis()
                val existingFlag = attributeDao.findByTypeAndName(
                    noteId,
                    AttributeType.LABEL,
                    SavedSearchHelper.SAVED_SEARCH_LABEL
                )
                if (existingFlag == null) {
                    attributeDao.upsert(
                        AttributeEntity(
                            id = newVaultId(),
                            noteId = noteId,
                            type = AttributeType.LABEL,
                            name = SavedSearchHelper.SAVED_SEARCH_LABEL,
                            value = "true",
                            isInheritable = false,
                            position = attributeDao.nextPositionForNote(noteId),
                            createdAt = now
                        )
                    )
                }
                val existingQuery = attributeDao.findByTypeAndName(
                    noteId,
                    AttributeType.LABEL,
                    SavedSearchHelper.SEARCH_STRING_LABEL
                )
                val queryEntity = existingQuery?.copy(value = rawQuery.trim())
                    ?: AttributeEntity(
                        id = newVaultId(),
                        noteId = noteId,
                        type = AttributeType.LABEL,
                        name = SavedSearchHelper.SEARCH_STRING_LABEL,
                        value = rawQuery.trim(),
                        isInheritable = false,
                        position = attributeDao.nextPositionForNote(noteId),
                        createdAt = now
                    )
                attributeDao.upsert(queryEntity)
                noteDao.touchUpdatedAt(noteId, now)
                tagsCacheSyncHelper.syncSubtree(noteId)
                true
            }
        }

    suspend fun cloneNoteToParent(
        noteId: String,
        targetParentNoteId: String?,
        prefix: String? = null
    ): BranchEntity? = vaultMutationCoordinator.withVaultWriteLock {
        database.withTransaction {
            if (targetParentNoteId == noteId) return@withTransaction null
            val note = noteDao.getById(noteId) ?: return@withTransaction null
            if (note.isTrashed) return@withTransaction null
            if (targetParentNoteId != null) {
                val parent = noteDao.getById(targetParentNoteId) ?: return@withTransaction null
                if (parent.isTrashed) return@withTransaction null
            }

            val activeBranches = branchDao.getAllActiveBranches()
            if (BranchTreeBuilder.wouldCreateCycle(noteId, targetParentNoteId, activeBranches)) {
                return@withTransaction null
            }

            val existing = if (targetParentNoteId == null) {
                branchDao.findRootBranch(noteId)
            } else {
                branchDao.findBranch(noteId, targetParentNoteId)
            }
            if (existing != null) return@withTransaction null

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
            branchDao.upsert(clonedBranch)
            noteDao.touchUpdatedAt(noteId, now)
            tagsCacheSyncHelper.syncSubtree(noteId)
            clonedBranch
        }
    }

    suspend fun moveBranch(branchId: String, newParentNoteId: String?): Boolean =
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val branch = branchDao.getById(branchId) ?: return@withTransaction false
                if (branch.parentNoteId == newParentNoteId) return@withTransaction true
                if (newParentNoteId != null) {
                    val target = noteDao.getById(newParentNoteId) ?: return@withTransaction false
                    if (target.isTrashed) return@withTransaction false
                }
                val activeBranches = branchDao.getAllActiveBranches()
                if (BranchTreeBuilder.wouldCreateCycle(branch.noteId, newParentNoteId, activeBranches)) {
                    return@withTransaction false
                }
                val duplicate = if (newParentNoteId == null) {
                    branchDao.findRootBranch(branch.noteId)
                } else {
                    branchDao.findBranch(branch.noteId, newParentNoteId)
                }
                if (duplicate != null && duplicate.branchId != branchId) {
                    return@withTransaction false
                }
                val now = System.currentTimeMillis()
                val nextPos = if (newParentNoteId == null) {
                    branchDao.nextRootPosition()
                } else {
                    branchDao.nextChildPosition(newParentNoteId)
                }
                branchDao.moveBranch(branchId, newParentNoteId, nextPos, now)
                val targetNote = noteDao.getById(branch.noteId)
                if (targetNote?.isFolder == true) {
                    folderDao.getById(branch.noteId)?.let {
                        folderDao.move(branch.noteId, newParentNoteId, now)
                    }
                }
                noteDao.touchUpdatedAt(branch.noteId, now)
                tagsCacheSyncHelper.syncSubtree(branch.noteId)
                true
            }
        }

    suspend fun setBranchExpanded(branchId: String, isExpanded: Boolean) {
        vaultMutationCoordinator.withVaultWriteLock {
            branchDao.setExpanded(branchId, isExpanded, System.currentTimeMillis())
        }
    }

    /**
     * Removes a single branch placement when the note is cloned in at least one other active
     * parent, or moves the note and its single-parent descendants to Trash when removing its
     * final active placement (retaining the final branch row for Trash restore).
     */
    suspend fun removeBranchOrTrashNote(branchId: String): BranchRemovalOutcome =
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val branch = branchDao.getById(branchId) ?: return@withTransaction BranchRemovalOutcome.NOT_FOUND
                val allActiveNotes = noteDao.getAllActiveNotes().associateBy { it.id }
                val activeBranchesForNote = branchDao.getBranchesForNote(branch.noteId).filter { b ->
                    b.parentNoteId == null || (allActiveNotes[b.parentNoteId]?.isTrashed == false)
                }

                val now = System.currentTimeMillis()
                if (activeBranchesForNote.size > 1) {
                    branchDao.deleteBranch(branchId)
                    noteDao.touchUpdatedAt(branch.noteId, now)
                    tagsCacheSyncHelper.syncSubtree(branch.noteId)
                    BranchRemovalOutcome.REMOVED_CLONE
                } else {
                    moveNoteSubtreeToTrashInternal(branch.noteId, now)
                    BranchRemovalOutcome.MOVED_NOTE_TO_TRASH
                }
            }
        }

    suspend fun renameNote(noteId: String, title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        val now = System.currentTimeMillis()
        vaultMutationCoordinator.withVaultWriteLock {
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
    }

    suspend fun moveNoteToFolder(noteId: String, folderId: String?): Boolean =
        setParentNote(noteId, folderId)

    suspend fun setParentNote(noteId: String, parentNoteId: String?): Boolean =
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val note = noteDao.getById(noteId) ?: return@withTransaction false
                if (note.isTrashed) return@withTransaction false
                if (parentNoteId != null) {
                    val target = noteDao.getById(parentNoteId) ?: return@withTransaction false
                    if (target.isTrashed) return@withTransaction false
                }

                val activeBranches = branchDao.getAllActiveBranches()
                if (BranchTreeBuilder.wouldCreateCycle(noteId, parentNoteId, activeBranches)) {
                    return@withTransaction false
                }

                val now = System.currentTimeMillis()
                val noteBranches = branchDao.getBranchesForNote(noteId)
                val primaryBranch = noteBranches.firstOrNull()
                if (primaryBranch == null) {
                    val pos = if (parentNoteId == null) {
                        branchDao.nextRootPosition()
                    } else {
                        branchDao.nextChildPosition(parentNoteId)
                    }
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
                } else if (primaryBranch.parentNoteId != parentNoteId) {
                    val duplicate = if (parentNoteId == null) {
                        branchDao.findRootBranch(noteId)
                    } else {
                        branchDao.findBranch(noteId, parentNoteId)
                    }
                    if (duplicate != null && duplicate.branchId != primaryBranch.branchId) {
                        return@withTransaction false
                    }
                    val pos = if (parentNoteId == null) {
                        branchDao.nextRootPosition()
                    } else {
                        branchDao.nextChildPosition(parentNoteId)
                    }
                    branchDao.moveBranch(primaryBranch.branchId, parentNoteId, pos, now)
                }

                noteDao.touchUpdatedAt(noteId, now)
                tagsCacheSyncHelper.syncSubtree(noteId)
                true
            }
        }

    suspend fun setPinned(noteId: String, pinned: Boolean) {
        vaultMutationCoordinator.withVaultWriteLock {
            noteDao.setPinned(noteId, pinned, System.currentTimeMillis())
        }
    }

    suspend fun setFavorite(noteId: String, favorite: Boolean) {
        vaultMutationCoordinator.withVaultWriteLock {
            noteDao.setFavorite(noteId, favorite, System.currentTimeMillis())
        }
    }

    suspend fun setLocked(noteId: String, locked: Boolean) {
        vaultMutationCoordinator.withVaultWriteLock {
            noteDao.setLocked(noteId, locked, System.currentTimeMillis())
        }
    }

    suspend fun moveNoteToTrash(noteId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                moveNoteSubtreeToTrashInternal(noteId, System.currentTimeMillis())
            }
        }
    }

    private suspend fun moveNoteSubtreeToTrashInternal(rootNoteId: String, now: Long) {
        val target = noteDao.getById(rootNoteId) ?: return
        if (target.isTrashed) return
        val allBranches = branchDao.getAllBranches()
        val allNotes = noteDao.getAllActiveNotes().associateBy { it.id }
        val toTrash = LinkedHashSet<String>()
        toTrash += rootNoteId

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

        val trashList = toTrash.toList()
        noteDao.moveToTrashBulk(trashList, now)
        val folderIds = trashList.filter { id -> allNotes[id]?.isFolder == true || id == rootNoteId && target.isFolder }
        if (folderIds.isNotEmpty()) {
            folderDao.moveToTrashBulk(folderIds, now)
        }
    }

    suspend fun restoreNoteFromTrash(noteId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val note = noteDao.getById(noteId) ?: return@withTransaction
                val now = System.currentTimeMillis()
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
                    if (note.folderId != null) {
                        noteDao.detachFromFolder(noteId, now)
                    }
                }
                noteDao.restoreFromTrash(noteId, now)
                if (note.isFolder) {
                    folderDao.getById(noteId)?.let { f ->
                        if (!hasLivePlacement) folderDao.moveToRoot(noteId, now)
                        folderDao.restoreFromTrashBulk(listOf(f.id), now)
                    }
                }
                tagsCacheSyncHelper.syncSubtree(noteId)
            }
        }
    }

    suspend fun deleteNotePermanently(noteId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                pdfBackgroundRenderer.releaseNoteDocuments(noteId)
                noteDao.deletePermanently(noteId)
                folderDao.deletePermanently(noteId)
            }
            vaultStorageManager.deleteNoteDirectory(noteId)
        }
    }

    suspend fun emptyTrash() {
        vaultMutationCoordinator.withVaultWriteLock {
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
