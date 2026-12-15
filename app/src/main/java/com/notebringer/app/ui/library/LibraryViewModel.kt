package com.notebringer.app.ui.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.IntentSenderRequest
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.notebringer.app.data.backup.VaultBackupManager
import com.notebringer.app.data.backup.VaultBackupProgress
import com.notebringer.app.data.backup.VaultBackupResult
import com.notebringer.app.data.backup.VaultFolderSyncExporter
import com.notebringer.app.data.backup.VaultStorageBreakdown
import com.notebringer.app.data.ink.BrushPresetStore
import com.notebringer.app.data.ink.EditorPreferences
import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.entity.FolderEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteSortOption
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PageSize
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.local.entity.newVaultId
import com.notebringer.app.data.media.DocumentScannerHelper
import com.notebringer.app.data.media.ImageBlockMetadata
import com.notebringer.app.data.media.ImageImportManager
import com.notebringer.app.data.pdf.ExportPdfOptions
import com.notebringer.app.data.pdf.ExportProgress
import com.notebringer.app.data.pdf.ExportResult
import com.notebringer.app.data.pdf.PdfExportCoordinator
import com.notebringer.app.data.pdf.PdfImportManager
import com.notebringer.app.data.pdf.PdfImportProgress
import com.notebringer.app.data.pdf.PdfImportResult
import com.notebringer.app.data.pkm.CollectionViewMapper
import com.notebringer.app.data.pkm.CollectionViewType
import com.notebringer.app.data.pkm.DayNoteHierarchyPlanner
import com.notebringer.app.data.pkm.DayNoteManager
import com.notebringer.app.data.pkm.SavedSearchHelper
import com.notebringer.app.data.repository.BranchRemovalOutcome
import com.notebringer.app.data.repository.EditorRepository
import com.notebringer.app.data.repository.FolderRepository
import com.notebringer.app.data.repository.LibraryQueryResult
import com.notebringer.app.data.repository.NoteRepository
import com.notebringer.app.data.repository.TagRepository
import com.notebringer.app.data.security.NoteAuthOutcome
import com.notebringer.app.data.security.NoteLockManager
import com.notebringer.app.data.security.NoteLockSessionStore
import com.notebringer.app.domain.model.BranchTreeBuilder
import com.notebringer.app.domain.model.BranchTreeNode
import com.notebringer.app.domain.model.DateGroupMapper
import com.notebringer.app.domain.model.LibraryFilter
import com.notebringer.app.domain.model.NoteHierarchyTreeBuilder
import com.notebringer.app.ui.editor.canvas.PaperTemplateRenderer
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class LibraryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val folderRepository: FolderRepository,
    private val noteRepository: NoteRepository,
    private val tagRepository: TagRepository,
    private val editorRepository: EditorRepository,
    private val pdfImportManager: PdfImportManager,
    private val pdfExportCoordinator: PdfExportCoordinator,
    private val brushPresetStore: BrushPresetStore,
    private val imageImportManager: ImageImportManager,
    private val documentScannerHelper: DocumentScannerHelper,
    private val noteLockManager: NoteLockManager,
    private val noteLockSessionStore: NoteLockSessionStore,
    private val vaultBackupManager: VaultBackupManager,
    private val vaultFolderSyncExporter: VaultFolderSyncExporter,
    private val dayNoteManager: DayNoteManager
) : ViewModel() {

    init {
        viewModelScope.launch {
            brushPresetStore.ensureLoaded()
        }
    }

    private val filterFlow = MutableStateFlow<LibraryFilter>(LibraryFilter.AllNotes)
    private val searchQueryFlow = MutableStateFlow("")
    private val sortOptionFlow = MutableStateFlow(NoteSortOption.GROUP_BY_DATE)
    private val isGridViewFlow = MutableStateFlow(true)
    private val expandedFolderIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val expandedNoteIdsFlow = MutableStateFlow<Set<String>>(emptySet())

    private val pdfImportProgressFlow = MutableStateFlow<PdfImportProgress?>(null)
    private val exportTargetFlow = MutableStateFlow<LibraryPdfExportTarget?>(null)
    private val exportProgressFlow = MutableStateFlow<ExportProgress?>(null)
    private val statusMessageFlow = MutableStateFlow<String?>(null)
    private val showBackupSheetFlow = MutableStateFlow(false)
    private val vaultBreakdownFlow = MutableStateFlow<VaultStorageBreakdown?>(null)
    private val backupProgressFlow = MutableStateFlow<VaultBackupProgress?>(null)
    private val pendingRestoreRestartFlow = MutableStateFlow(false)

    private var importJob: Job? = null
    private var exportJob: Job? = null
    private var backupJob: Job? = null

    private val queryTriggerFlow = combine(
        filterFlow,
        searchQueryFlow.debounce(150L),
        sortOptionFlow
    ) { filter, query, sort ->
        Triple(filter, query, sort)
    }

    private val notesFlow = queryTriggerFlow.flatMapLatest { (filter, query, sort) ->
        noteRepository.observeNotesWithMetadata(filter = filter, searchQuery = query, sortOption = sort)
    }

    private val foldersCombinedFlow = combine(
        folderRepository.observeActiveFolderTree(),
        folderRepository.observeAllActiveFolders(),
        expandedFolderIdsFlow
    ) { tree, flat, expanded ->
        Triple(tree, flat, expanded)
    }

    private val notesHierarchyCombinedFlow = combine(
        noteRepository.observeActiveNoteHierarchy(),
        noteRepository.observeActiveBranches(),
        tagRepository.observeAllAttributes(),
        expandedNoteIdsFlow
    ) { allNotes, allBranches, allAttributes, expandedNoteIds ->
        val legacyTree = NoteHierarchyTreeBuilder.buildTree(allNotes.filterNot { it.isFolder })
        val branchTree = BranchTreeBuilder.buildTree(allNotes, allBranches)
        val savedSearchIds = SavedSearchHelper.collectSavedSearchNoteIds(allAttributes)
        val existingDayDates = DayNoteHierarchyPlanner.resolveExistingDayNoteDates(allNotes, allAttributes).keys
        HierarchyCombined(
            legacyTree = legacyTree,
            branchTree = branchTree,
            allNotes = allNotes,
            allBranches = allBranches,
            allAttributes = allAttributes,
            existingDayNoteDates = existingDayDates,
            savedSearchNoteIds = savedSearchIds,
            expandedNoteIds = expandedNoteIds
        )
    }

    private val trashCombinedFlow = combine(
        noteRepository.observeTrashedNotes(),
        folderRepository.observeTrashedFolders()
    ) { trashedNotes, trashedFolders ->
        trashedNotes to trashedFolders
    }

    private val preferencesFlow = combine(
        filterFlow,
        searchQueryFlow,
        sortOptionFlow,
        isGridViewFlow
    ) { filter, rawQuery, sort, isGrid ->
        LibraryPreferences(filter, rawQuery, sort, isGrid)
    }

    private val pdfOpsFlow = combine(
        pdfImportProgressFlow,
        exportTargetFlow,
        exportProgressFlow,
        statusMessageFlow,
        brushPresetStore.observePreferences().map { it.smartLinksEnabled }
    ) { importProg, exportTarget, exportProg, statusMsg, smartLinks ->
        PdfOperationState(importProg, exportTarget, exportProg, statusMsg, smartLinks)
    }

    private val coreInputsFlow = combine(
        preferencesFlow,
        foldersCombinedFlow,
        tagRepository.observeAllTags(),
        notesHierarchyCombinedFlow
    ) { prefs, folderTriple, tags, noteHierarchyPair ->
        CoreLibraryInputs(prefs, folderTriple, tags, noteHierarchyPair)
    }

    private val backupStateFlow = combine(
        showBackupSheetFlow,
        vaultBreakdownFlow,
        backupProgressFlow,
        pendingRestoreRestartFlow,
        brushPresetStore.observePreferences()
    ) { showSheet, breakdown, backupProg, pendingRestart, editorPrefs ->
        BackupState(showSheet, breakdown, backupProg, pendingRestart, editorPrefs)
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        coreInputsFlow,
        notesFlow,
        trashCombinedFlow,
        pdfOpsFlow,
        backupStateFlow
    ) { core, queryResult: LibraryQueryResult, trashPair, pdfOps, backupState ->
        val prefs = core.prefs
        val (tree, flatFolders, expandedIds) = core.folderTriple
        val tags = core.tags
        val hierarchy = core.hierarchy
        val (trashedNotes, trashedFolders) = trashPair
        val notes = queryResult.notes

        val breadcrumb = if (prefs.filter is LibraryFilter.Folder) {
            buildBreadcrumb(prefs.filter.folderId, flatFolders)
        } else {
            emptyList()
        }
        val branchBreadcrumb = if (prefs.filter is LibraryFilter.Branch) {
            buildBranchBreadcrumb(prefs.filter.parentNoteId, hierarchy.allNotes, hierarchy.allBranches)
        } else {
            emptyList()
        }
        val cloneCounts = hierarchy.allBranches.groupingBy { it.noteId }.eachCount()

        val dateSections = if (prefs.sortOption == NoteSortOption.GROUP_BY_DATE) {
            DateGroupMapper.groupNotes(notes)
        } else {
            emptyList()
        }

        val activeCollectionParentNoteId = when {
            prefs.rawQuery.isNotBlank() -> null
            prefs.filter is LibraryFilter.Branch -> prefs.filter.parentNoteId
            prefs.filter is LibraryFilter.Folder &&
                hierarchy.allNotes.any { it.id == prefs.filter.folderId } -> prefs.filter.folderId
            else -> null
        }
        val collectionSettings = CollectionViewMapper.resolveParentCollectionSettings(
            parentNoteId = activeCollectionParentNoteId,
            allAttributes = hierarchy.allAttributes
        )
        val effectiveCollectionViewType = if (activeCollectionParentNoteId != null) {
            collectionSettings.viewType
        } else {
            CollectionViewType.LIST
        }
        val collectionTableModel = if (
            activeCollectionParentNoteId != null &&
            effectiveCollectionViewType == CollectionViewType.TABLE
        ) {
            CollectionViewMapper.buildTableModel(
                childNotes = notes,
                allActiveNotes = hierarchy.allNotes,
                allActiveBranches = hierarchy.allBranches,
                allAttributes = hierarchy.allAttributes
            )
        } else {
            null
        }
        val collectionKanbanModel = if (
            activeCollectionParentNoteId != null &&
            effectiveCollectionViewType == CollectionViewType.KANBAN
        ) {
            CollectionViewMapper.buildKanbanModel(
                childNotes = notes,
                groupByKey = collectionSettings.kanbanGroupBy,
                allActiveNotes = hierarchy.allNotes,
                allActiveBranches = hierarchy.allBranches,
                allAttributes = hierarchy.allAttributes
            )
        } else {
            null
        }

        LibraryUiState(
            filter = prefs.filter,
            searchQuery = prefs.rawQuery,
            sortOption = prefs.sortOption,
            isGridView = prefs.isGridView,
            folderTree = tree,
            flatFolders = flatFolders,
            expandedFolderIds = expandedIds,
            noteHierarchyTree = hierarchy.legacyTree,
            branchTree = hierarchy.branchTree,
            allActiveHierarchyNotes = hierarchy.allNotes,
            allActiveBranches = hierarchy.allBranches,
            cloneCountByNoteId = cloneCounts,
            savedSearchNoteIds = hierarchy.savedSearchNoteIds,
            searchParseHint = queryResult.parseHint,
            activeSavedSearchQuery = queryResult.activeSavedSearchQuery,
            activeSavedSearchTitle = queryResult.activeSavedSearchTitle,
            expandedNoteIds = hierarchy.expandedNoteIds,
            activeBreadcrumb = breadcrumb,
            activeBranchBreadcrumb = branchBreadcrumb,
            existingDayNoteDates = hierarchy.existingDayNoteDates,
            activeCollectionParentNoteId = activeCollectionParentNoteId,
            collectionViewType = effectiveCollectionViewType,
            collectionKanbanGroupBy = collectionSettings.kanbanGroupBy,
            collectionTableModel = collectionTableModel,
            collectionKanbanModel = collectionKanbanModel,
            allTags = tags,
            notes = notes,
            dateSections = dateSections,
            trashedNotes = trashedNotes,
            trashedFolders = trashedFolders,
            pdfImportProgress = pdfOps.importProgress,
            exportTarget = pdfOps.exportTarget,
            exportProgress = pdfOps.exportProgress,
            smartLinksEnabled = pdfOps.smartLinksEnabled,
            showBackupSheet = backupState.showSheet,
            vaultBreakdown = backupState.breakdown,
            backupProgress = backupState.progress,
            syncFolderUri = backupState.editorPrefs.syncFolderUri,
            syncFolderLabel = backupState.editorPrefs.syncFolderLabel,
            lastSyncEpochMs = backupState.editorPrefs.lastSyncEpochMs,
            pendingRestoreRestart = backupState.pendingRestart,
            statusMessage = pdfOps.statusMessage,
            isLoading = false
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = LibraryUiState()
    )

    fun selectFilter(filter: LibraryFilter) {
        filterFlow.value = filter
        if (filter is LibraryFilter.Folder) {
            expandAncestors(filter.folderId)
        }
    }

    fun updateSearchQuery(query: String) {
        searchQueryFlow.value = query
    }

    fun saveCurrentSearch(
        title: String,
        queryOverride: String? = null
    ) {
        val rawQuery = (queryOverride ?: searchQueryFlow.value).trim()
        if (rawQuery.isEmpty()) return
        val targetParentId = when (val f = filterFlow.value) {
            is LibraryFilter.Branch -> f.parentNoteId
            is LibraryFilter.Folder -> f.folderId
            else -> null
        }
        viewModelScope.launch {
            val saved = noteRepository.createSavedSearchNote(
                title = title,
                searchQuery = rawQuery,
                parentNoteId = targetParentId
            )
            searchQueryFlow.value = ""
            filterFlow.value = LibraryFilter.SavedSearch(saved.id)
            statusMessageFlow.value = "Saved search \"${saved.title}\" created"
        }
    }

    fun updateSavedSearchQuery(savedSearchNoteId: String, rawQuery: String) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) {
            statusMessageFlow.value = "Saved search query cannot be empty"
            return
        }
        viewModelScope.launch {
            val ok = noteRepository.updateSavedSearchQuery(savedSearchNoteId, trimmed)
            statusMessageFlow.value = if (ok) "Saved search query updated" else "Unable to update saved search"
        }
    }

    fun selectSortOption(option: NoteSortOption) {
        sortOptionFlow.value = option
    }

    fun toggleGridView() {
        isGridViewFlow.update { !it }
    }

    fun toggleFolderExpanded(folderId: String) {
        expandedFolderIdsFlow.update { current ->
            if (folderId in current) current - folderId else current + folderId
        }
    }

    fun toggleNoteTreeExpanded(noteId: String) {
        expandedNoteIdsFlow.update { current ->
            if (noteId in current) current - noteId else current + noteId
        }
    }

    fun toggleBranchExpanded(branchId: String, currentlyExpanded: Boolean) {
        viewModelScope.launch {
            noteRepository.setBranchExpanded(branchId, !currentlyExpanded)
        }
    }

    fun cloneNoteToParent(noteId: String, targetParentNoteId: String?, prefix: String? = null) {
        viewModelScope.launch {
            val cloned = noteRepository.cloneNoteToParent(noteId, targetParentNoteId, prefix)
            if (cloned != null) {
                statusMessageFlow.value = "Note cloned in tree (edits stay synced)"
            } else {
                statusMessageFlow.value = "Already placed under that parent or would create a cycle"
            }
        }
    }

    fun moveBranch(branchId: String, targetParentNoteId: String?) {
        viewModelScope.launch {
            val moved = noteRepository.moveBranch(branchId, targetParentNoteId)
            if (!moved) {
                statusMessageFlow.value = "Cannot move into itself, a descendant, or a duplicate parent"
            }
        }
    }

    fun removeBranchOrTrashNote(branchId: String) {
        viewModelScope.launch {
            when (noteRepository.removeBranchOrTrashNote(branchId)) {
                BranchRemovalOutcome.REMOVED_CLONE ->
                    statusMessageFlow.value = "Removed clone from branch; note remains elsewhere"
                BranchRemovalOutcome.MOVED_NOTE_TO_TRASH ->
                    statusMessageFlow.value = "Moved to Trash"
                BranchRemovalOutcome.NOT_FOUND -> Unit
            }
        }
    }

    fun createNote(
        title: String,
        folderId: String?,
        pageMode: PageMode,
        pageSize: PageSize,
        template: PaperTemplate,
        paperTheme: PaperTheme,
        parentNoteId: String? = null,
        onCreated: (NoteEntity) -> Unit
    ) {
        viewModelScope.launch {
            val currentBranchParent = (filterFlow.value as? LibraryFilter.Branch)?.parentNoteId
            val effectiveParentId = parentNoteId ?: currentBranchParent
            val resolvedFolderId = folderId ?: if (effectiveParentId == null) {
                (filterFlow.value as? LibraryFilter.Folder)?.folderId
            } else {
                null
            }
            val created = noteRepository.createNote(
                title = title,
                folderId = resolvedFolderId,
                parentNoteId = effectiveParentId,
                pageMode = pageMode,
                pageSize = pageSize,
                template = template,
                paperTheme = paperTheme
            )
            if (effectiveParentId != null) {
                expandedNoteIdsFlow.update { it + effectiveParentId }
            }
            onCreated(created)
        }
    }

    fun renameNote(noteId: String, newTitle: String) {
        viewModelScope.launch {
            noteRepository.renameNote(noteId, newTitle)
        }
    }

    fun moveNoteToFolder(noteId: String, folderId: String?) {
        viewModelScope.launch {
            val moved = noteRepository.moveNoteToFolder(noteId, folderId)
            if (!moved) {
                statusMessageFlow.value = "Cannot move into itself, a descendant, or a duplicate parent"
            }
        }
    }

    fun togglePinned(noteId: String, currentlyPinned: Boolean) {
        viewModelScope.launch {
            noteRepository.setPinned(noteId, !currentlyPinned)
        }
    }

    fun toggleFavorite(noteId: String, currentlyFavorite: Boolean) {
        viewModelScope.launch {
            noteRepository.setFavorite(noteId, !currentlyFavorite)
        }
    }

    fun toggleLocked(
        activity: FragmentActivity,
        noteId: String,
        currentlyLocked: Boolean,
        launchLegacyIntent: (Intent, (Boolean) -> Unit) -> Unit
    ) {
        if (!currentlyLocked) {
            if (!noteLockManager.isDeviceAuthenticationConfigured(activity)) {
                statusMessageFlow.value =
                    "Set up a device screen lock (PIN, pattern, password, or biometrics) in Settings first."
                return
            }
            viewModelScope.launch {
                noteRepository.setLocked(noteId, true)
                statusMessageFlow.value =
                    "Note locked in-app (previews & search hidden; local backups stay unencrypted)"
            }
        } else {
            noteLockManager.authenticate(
                activity = activity,
                title = "Remove Note Lock",
                subtitle = "Confirm identity to unlock this note permanently",
                launchLegacyCredentialIntent = launchLegacyIntent
            ) { outcome ->
                when (outcome) {
                    NoteAuthOutcome.Success -> viewModelScope.launch {
                        noteRepository.setLocked(noteId, false)
                        noteLockSessionStore.lockNote(noteId)
                        statusMessageFlow.value = "Note lock removed"
                    }
                    NoteAuthOutcome.Cancelled -> Unit
                    is NoteAuthOutcome.Unavailable -> statusMessageFlow.value = outcome.reason
                    is NoteAuthOutcome.Error -> statusMessageFlow.value = outcome.message
                }
            }
        }
    }

    fun toggleSmartLinksSetting() {
        viewModelScope.launch {
            brushPresetStore.updatePreferences { it.copy(smartLinksEnabled = !it.smartLinksEnabled) }
        }
    }

    fun markExternalActivityTransition() {
        noteLockSessionStore.markExternalTransition()
    }

    fun launchDocumentScanner(
        activity: FragmentActivity,
        onIntentSenderReady: (IntentSenderRequest) -> Unit
    ) {
        documentScannerHelper.launchScanner(
            activity = activity,
            allowMultiPage = true,
            onIntentSenderReady = onIntentSenderReady,
            onUnavailableOrError = { msg -> statusMessageFlow.value = msg }
        )
    }

    fun handleDocumentScanResult(
        resultCode: Int,
        data: Intent?,
        onImported: (NoteEntity) -> Unit
    ) {
        val output = documentScannerHelper.parseScanResult(resultCode, data) ?: return
        if (output.pdfUri != null) {
            importPdf(output.pdfUri, onImported)
            return
        }
        if (output.pageImageUris.isNotEmpty()) {
            importScannedImagesAsNewNote(output.pageImageUris, onImported)
        }
    }

    private fun importScannedImagesAsNewNote(
        imageUris: List<Uri>,
        onImported: (NoteEntity) -> Unit
    ) {
        val targetFolderId = (filterFlow.value as? LibraryFilter.Folder)?.folderId
            ?: (filterFlow.value as? LibraryFilter.Branch)?.parentNoteId
        viewModelScope.launch {
            val note = noteRepository.createNote(
                title = "Scanned Document",
                folderId = targetFolderId,
                pageMode = PageMode.PAGED,
                pageSize = PageSize.A4,
                template = PaperTemplate.BLANK,
                paperTheme = PaperTheme.LIGHT
            )
            var currentPageId = editorRepository.observeNoteWithPages(note.id)
                .first()?.pages?.firstOrNull()?.page?.id

            for ((idx, uri) in imageUris.withIndex()) {
                val targetPage = if (idx == 0 && currentPageId != null) {
                    editorRepository.observeNoteWithPages(note.id)
                        .first()?.pages?.firstOrNull()?.page
                } else {
                    editorRepository.insertBlankPageAt(note.id, targetIndex = idx)
                } ?: continue

                val blockId = newVaultId()
                val imported = imageImportManager.importImageUri(note.id, blockId, uri) ?: continue
                val aspect = (imported.pixelWidth.toFloat() / imported.pixelHeight.coerceAtLeast(1))
                    .coerceIn(0.25f, 4f)
                val maxW = targetPage.widthPt - 48f
                val maxH = targetPage.heightPt - 48f
                val wPt: Float
                val hPt: Float
                if (maxW / aspect <= maxH) {
                    wPt = maxW
                    hPt = (maxW / aspect).coerceAtLeast(64f)
                } else {
                    hPt = maxH
                    wPt = (maxH * aspect).coerceIn(120f, maxW)
                }
                val now = System.currentTimeMillis()
                val imgBlock = ContentBlockEntity(
                    id = blockId,
                    pageId = targetPage.id,
                    noteId = note.id,
                    type = ContentBlockType.IMAGE,
                    placement = BlockPlacement.FLOATING,
                    xPt = ((targetPage.widthPt - wPt) * 0.5f).coerceAtLeast(16f),
                    yPt = ((targetPage.heightPt - hPt) * 0.5f).coerceAtLeast(16f),
                    widthPt = wPt,
                    heightPt = hPt,
                    zIndex = 0,
                    rawContent = "",
                    assetRelativePath = imported.relativePath,
                    metadataJson = ImageBlockMetadata().encodeJson(),
                    createdAt = now,
                    updatedAt = now
                )
                editorRepository.persistBlockMutations(note.id, listOf(imgBlock), emptyList())
            }
            onImported(note)
        }
    }

    fun moveNoteToTrash(noteId: String) {
        viewModelScope.launch {
            noteRepository.moveNoteToTrash(noteId)
        }
    }

    fun restoreNoteFromTrash(noteId: String) {
        viewModelScope.launch {
            noteRepository.restoreNoteFromTrash(noteId)
        }
    }

    fun deleteNotePermanently(noteId: String) {
        viewModelScope.launch {
            noteRepository.deleteNotePermanently(noteId)
        }
    }

    fun createFolder(name: String, parentId: String?, colorArgb: Int) {
        viewModelScope.launch {
            val created = folderRepository.createFolder(name, parentId, colorArgb)
            if (parentId != null) {
                expandedFolderIdsFlow.update { it + parentId }
            }
            filterFlow.value = LibraryFilter.Folder(created.id)
        }
    }

    fun renameFolder(folderId: String, name: String, colorArgb: Int) {
        viewModelScope.launch {
            folderRepository.renameFolder(folderId, name, colorArgb)
        }
    }

    fun moveFolder(folderId: String, newParentId: String?) {
        viewModelScope.launch {
            val moved = folderRepository.moveFolder(folderId, newParentId)
            if (moved && newParentId != null) {
                expandedFolderIdsFlow.update { it + newParentId }
            }
        }
    }

    fun moveFolderToTrash(folderId: String) {
        viewModelScope.launch {
            folderRepository.moveFolderToTrash(folderId)
            val currentFilter = filterFlow.value
            if (currentFilter is LibraryFilter.Folder && currentFilter.folderId == folderId) {
                filterFlow.value = LibraryFilter.AllNotes
            }
        }
    }

    fun restoreFolderFromTrash(folderId: String) {
        viewModelScope.launch {
            folderRepository.restoreFolderFromTrash(folderId)
        }
    }

    fun deleteFolderPermanently(folderId: String) {
        viewModelScope.launch {
            folderRepository.deleteFolderPermanently(folderId)
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            noteRepository.emptyTrash()
        }
    }

    fun createTag(name: String, colorArgb: Int, attachToNoteId: String? = null) {
        viewModelScope.launch {
            val tag = tagRepository.createOrGetTag(name, colorArgb) ?: return@launch
            if (attachToNoteId != null) {
                tagRepository.attachTagToNote(attachToNoteId, tag.id)
            }
        }
    }

    fun toggleTagForNote(noteId: String, tagId: String, currentlyAttached: Boolean) {
        viewModelScope.launch {
            if (currentlyAttached) {
                tagRepository.detachTagFromNote(noteId, tagId)
            } else {
                tagRepository.attachTagToNote(noteId, tagId)
            }
        }
    }

    fun deleteTag(tagId: String) {
        viewModelScope.launch {
            tagRepository.deleteTag(tagId)
            val current = filterFlow.value
            if (current is LibraryFilter.Tag && current.tagId == tagId) {
                filterFlow.value = LibraryFilter.AllNotes
            }
        }
    }

    fun importPdf(
        uri: Uri,
        onImported: (NoteEntity) -> Unit
    ) {
        if (importJob?.isActive == true) return
        val targetFolderId = (filterFlow.value as? LibraryFilter.Folder)?.folderId
            ?: (filterFlow.value as? LibraryFilter.Branch)?.parentNoteId
        importJob = viewModelScope.launch {
            pdfImportProgressFlow.value = PdfImportProgress(currentPage = 0, totalPages = 1)
            when (val res = pdfImportManager.importPdf(uri, targetFolderId) { prog ->
                pdfImportProgressFlow.value = prog
            }) {
                is PdfImportResult.Success -> {
                    pdfImportProgressFlow.value = null
                    onImported(res.note)
                }
                PdfImportResult.Cancelled -> {
                    pdfImportProgressFlow.value = null
                    statusMessageFlow.value = "PDF import cancelled"
                }
                is PdfImportResult.Error -> {
                    pdfImportProgressFlow.value = null
                    statusMessageFlow.value = res.message
                }
            }
        }
    }

    fun cancelPdfImport() {
        importJob?.cancel()
        importJob = null
        pdfImportProgressFlow.value = null
    }

    fun requestExportPdf(noteId: String, systemInDarkTheme: Boolean) {
        viewModelScope.launch {
            brushPresetStore.ensureLoaded()
            val prefs = brushPresetStore.observePreferences().first()
            val snapshot = editorRepository.getNoteExportSnapshot(
                noteId = noteId,
                systemInDarkTheme = systemInDarkTheme,
                amoledDarkPaper = prefs.amoledDarkPaper,
                invertPdfInDarkPaper = prefs.invertPdfInDarkPaper
            ) ?: run {
                statusMessageFlow.value = "Unable to load note for export"
                return@launch
            }
            if (snapshot.note.isLocked) {
                statusMessageFlow.value = "Locked notes cannot be exported directly"
                return@launch
            }
            val firstTheme = snapshot.pages.firstOrNull()?.page?.paperThemeOverride ?: snapshot.note.paperTheme
            val defaultDarkPaper = PaperTemplateRenderer.resolvePalette(
                theme = firstTheme,
                systemInDarkTheme = systemInDarkTheme,
                amoledDarkPaper = prefs.amoledDarkPaper
            ).isDarkPaper

            exportTargetFlow.value = LibraryPdfExportTarget(
                noteId = snapshot.note.id,
                noteTitle = snapshot.note.title,
                totalPages = snapshot.pages.size,
                pageIsPdfList = snapshot.pages.map { it.page.backgroundPdfPageIndex != null },
                defaultDarkPaper = defaultDarkPaper
            )
        }
    }

    fun dismissExportDialog() {
        if (exportProgressFlow.value != null) return
        exportTargetFlow.value = null
    }

    fun exportToSafUri(uri: Uri, options: ExportPdfOptions, systemInDarkTheme: Boolean) {
        val target = exportTargetFlow.value ?: return
        if (exportJob?.isActive == true) return
        exportJob = viewModelScope.launch {
            exportProgressFlow.value = ExportProgress(0, target.totalPages.coerceAtLeast(1), "Preparing PDF...")
            try {
                brushPresetStore.ensureLoaded()
                val prefs = brushPresetStore.observePreferences().first()
                val result = pdfExportCoordinator.exportToSafUri(
                    noteId = target.noteId,
                    options = options,
                    currentPageIndex = 0,
                    destinationUri = uri,
                    systemInDarkTheme = systemInDarkTheme,
                    amoledDarkPaper = prefs.amoledDarkPaper,
                    invertPdfInDarkPaper = prefs.invertPdfInDarkPaper,
                    onProgress = { exportProgressFlow.value = it }
                )
                handleExportResult(result, successMessage = "PDF saved")
            } catch (_: CancellationException) {
                exportProgressFlow.value = null
                statusMessageFlow.value = "PDF export cancelled"
            }
        }
    }

    fun exportForShare(
        options: ExportPdfOptions,
        systemInDarkTheme: Boolean,
        onShareIntentReady: (Intent) -> Unit
    ) {
        val target = exportTargetFlow.value ?: return
        if (exportJob?.isActive == true) return
        exportJob = viewModelScope.launch {
            exportProgressFlow.value = ExportProgress(0, target.totalPages.coerceAtLeast(1), "Preparing PDF...")
            try {
                brushPresetStore.ensureLoaded()
                val prefs = brushPresetStore.observePreferences().first()
                val (result, intent) = pdfExportCoordinator.exportToShareIntent(
                    noteId = target.noteId,
                    options = options,
                    currentPageIndex = 0,
                    systemInDarkTheme = systemInDarkTheme,
                    amoledDarkPaper = prefs.amoledDarkPaper,
                    invertPdfInDarkPaper = prefs.invertPdfInDarkPaper,
                    onProgress = { exportProgressFlow.value = it }
                )
                if (result is ExportResult.Success && intent != null) {
                    exportProgressFlow.value = null
                    exportTargetFlow.value = null
                    onShareIntentReady(intent)
                } else {
                    handleExportResult(result, successMessage = "PDF ready to share")
                }
            } catch (_: CancellationException) {
                exportProgressFlow.value = null
                statusMessageFlow.value = "PDF export cancelled"
            }
        }
    }

    fun cancelPdfExport() {
        exportJob?.cancel()
        exportJob = null
        exportProgressFlow.value = null
    }

    fun clearStatusMessage() {
        statusMessageFlow.value = null
    }

    fun openBackupSheet() {
        showBackupSheetFlow.value = true
        refreshVaultBreakdown()
    }

    fun dismissBackupSheet() {
        if (backupProgressFlow.value != null) return
        showBackupSheetFlow.value = false
    }

    fun refreshVaultBreakdown() {
        viewModelScope.launch {
            vaultBreakdownFlow.value = vaultBackupManager.inspectVaultStorage()
        }
    }

    fun exportBackupToZipUri(uri: Uri) {
        if (backupJob?.isActive == true) return
        backupJob = viewModelScope.launch {
            backupProgressFlow.value = VaultBackupProgress(0, 0, "Preparing ZIP backup...")
            val result = withContext(Dispatchers.IO) {
                val os = context.contentResolver.openOutputStream(uri)
                    ?: return@withContext VaultBackupResult.Error("Unable to open destination ZIP file.")
                os.use { stream ->
                    vaultBackupManager.exportVaultZip(stream) { prog ->
                        backupProgressFlow.value = prog
                    }
                }
            }
            backupProgressFlow.value = null
            when (result) {
                is VaultBackupResult.Success -> {
                    statusMessageFlow.value = "ZIP backup created (${result.processedCount} files)"
                    refreshVaultBreakdown()
                }
                VaultBackupResult.Cancelled -> statusMessageFlow.value = "ZIP backup cancelled"
                is VaultBackupResult.Error -> statusMessageFlow.value = result.message
            }
        }
    }

    fun restoreBackupFromZipUri(
        uri: Uri,
        onRestoreCompleteRestart: (() -> Unit)? = null
    ) {
        if (backupJob?.isActive == true) return
        backupJob = viewModelScope.launch {
            backupProgressFlow.value = VaultBackupProgress(0, 0, "Validating backup archive...")
            val result = withContext(Dispatchers.IO) {
                val ins = context.contentResolver.openInputStream(uri)
                    ?: return@withContext VaultBackupResult.Error("Unable to open selected backup archive.")
                ins.use { stream ->
                    vaultBackupManager.restoreVaultZip(stream) { prog ->
                        backupProgressFlow.value = prog
                    }
                }
            }
            backupProgressFlow.value = null
            when (result) {
                is VaultBackupResult.Success -> {
                    showBackupSheetFlow.value = false
                    if (result.requiresRestart) {
                        if (onRestoreCompleteRestart != null) {
                            onRestoreCompleteRestart()
                        } else {
                            pendingRestoreRestartFlow.value = true
                        }
                    } else {
                        statusMessageFlow.value = "Backup restored (${result.processedCount} items)"
                    }
                }
                VaultBackupResult.Cancelled -> statusMessageFlow.value = "Restore cancelled"
                is VaultBackupResult.Error -> statusMessageFlow.value = result.message
            }
        }
    }

    fun acknowledgeRestoreRestart() {
        pendingRestoreRestartFlow.value = false
    }

    fun onSyncFolderPicked(treeUri: Uri) {
        viewModelScope.launch {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val label = vaultFolderSyncExporter.resolveTreeDisplayLabel(treeUri)
            brushPresetStore.updatePreferences {
                it.copy(
                    syncFolderUri = treeUri.toString(),
                    syncFolderLabel = label
                )
            }
            statusMessageFlow.value = "Sync folder set: $label"
        }
    }

    fun runFolderSyncNow() {
        if (backupJob?.isActive == true) return
        backupJob = viewModelScope.launch {
            brushPresetStore.ensureLoaded()
            val prefs = brushPresetStore.observePreferences().first()
            val rawUri = prefs.syncFolderUri
            if (rawUri.isNullOrBlank()) {
                statusMessageFlow.value = "Choose a sync folder first."
                return@launch
            }
            backupProgressFlow.value = VaultBackupProgress(0, 0, "Preparing incremental sync...")
            val result = vaultFolderSyncExporter.exportToFolder(Uri.parse(rawUri)) { prog ->
                backupProgressFlow.value = prog
            }
            backupProgressFlow.value = null
            result.onSuccess { summary ->
                val now = System.currentTimeMillis()
                brushPresetStore.updatePreferences { it.copy(lastSyncEpochMs = now) }
                statusMessageFlow.value =
                    "Sync complete: ${summary.copiedCount} updated, ${summary.unchangedCount} unchanged"
            }.onFailure { err ->
                statusMessageFlow.value = err.localizedMessage ?: "Folder sync failed."
            }
        }
    }

    fun clearSyncFolder() {
        viewModelScope.launch {
            brushPresetStore.ensureLoaded()
            val prevUri = brushPresetStore.observePreferences().first().syncFolderUri
            if (!prevUri.isNullOrBlank()) {
                runCatching {
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    context.contentResolver.releasePersistableUriPermission(Uri.parse(prevUri), flags)
                }
            }
            brushPresetStore.updatePreferences {
                it.copy(syncFolderUri = null, syncFolderLabel = null, lastSyncEpochMs = null)
            }
            statusMessageFlow.value = "Sync folder cleared"
        }
    }

    fun openTodayDayNote(onOpened: (String) -> Unit) {
        viewModelScope.launch {
            val note = dayNoteManager.openOrCreateTodayNote()
            onOpened(note.id)
        }
    }

    fun openDayNoteForDate(date: LocalDate, onOpened: (String) -> Unit) {
        viewModelScope.launch {
            val note = dayNoteManager.openOrCreateDayNote(date)
            onOpened(note.id)
        }
    }

    fun setCollectionViewType(viewType: CollectionViewType) {
        val parentNoteId = uiState.value.activeCollectionParentNoteId ?: return
        viewModelScope.launch {
            tagRepository.upsertLabelAttribute(
                noteId = parentNoteId,
                rawName = CollectionViewMapper.VIEW_TYPE_LABEL,
                rawValue = viewType.attrValue,
                isInheritable = false
            )
        }
    }

    fun setCollectionKanbanGroupBy(attrKey: String) {
        val parentNoteId = uiState.value.activeCollectionParentNoteId ?: return
        val cleaned = attrKey.trim().removePrefix("#").ifEmpty { CollectionViewMapper.DEFAULT_KANBAN_GROUP_BY }
        viewModelScope.launch {
            tagRepository.upsertLabelAttribute(
                noteId = parentNoteId,
                rawName = CollectionViewMapper.KANBAN_GROUP_BY_LABEL,
                rawValue = cleaned,
                isInheritable = false
            )
        }
    }

    fun updateCollectionCellLabel(noteId: String, labelKey: String, rawValue: String) {
        val cleanKey = labelKey.trim().removePrefix("#")
        if (cleanKey.isEmpty()) return
        val cleanValue = rawValue.trim()
        viewModelScope.launch {
            if (cleanValue.isEmpty()) {
                tagRepository.deleteLabelByName(noteId, cleanKey)
            } else {
                tagRepository.upsertLabelAttribute(
                    noteId = noteId,
                    rawName = cleanKey,
                    rawValue = cleanValue,
                    isInheritable = false
                )
            }
        }
    }

    fun moveCollectionKanbanCard(noteId: String, targetValue: String?) {
        val groupKey = uiState.value.collectionKanbanGroupBy
        viewModelScope.launch {
            if (targetValue.isNullOrBlank()) {
                tagRepository.deleteLabelByName(noteId, groupKey)
            } else {
                tagRepository.upsertLabelAttribute(
                    noteId = noteId,
                    rawName = groupKey,
                    rawValue = targetValue,
                    isInheritable = false
                )
            }
        }
    }

    private fun handleExportResult(result: ExportResult, successMessage: String) {
        when (result) {
            is ExportResult.Success -> {
                exportProgressFlow.value = null
                exportTargetFlow.value = null
                statusMessageFlow.value = "$successMessage (${result.pageCount} page${if (result.pageCount == 1) "" else "s"})"
            }
            ExportResult.Cancelled -> {
                exportProgressFlow.value = null
                statusMessageFlow.value = "PDF export cancelled"
            }
            is ExportResult.Error -> {
                exportProgressFlow.value = null
                statusMessageFlow.value = result.message
            }
        }
    }

    private fun expandAncestors(folderId: String) {
        val byId = uiState.value.flatFolders.associateBy { it.id }
        val toExpand = mutableSetOf<String>()
        var cursor = byId[folderId]?.parentId
        val visited = mutableSetOf<String>()
        while (cursor != null && visited.add(cursor)) {
            toExpand += cursor
            cursor = byId[cursor]?.parentId
        }
        if (toExpand.isNotEmpty()) {
            expandedFolderIdsFlow.update { it + toExpand }
        }
    }

    private fun buildBreadcrumb(
        folderId: String,
        flatFolders: List<FolderEntity>
    ): List<FolderEntity> {
        val byId = flatFolders.associateBy { it.id }
        val chain = mutableListOf<FolderEntity>()
        var cursor = byId[folderId]
        val visited = HashSet<String>()
        while (cursor != null && visited.add(cursor.id)) {
            chain += cursor
            cursor = cursor.parentId?.let { byId[it] }
        }
        return chain.reversed()
    }

    private fun buildBranchBreadcrumb(
        parentNoteId: String,
        allNotes: List<NoteEntity>,
        allBranches: List<BranchEntity>
    ): List<NoteEntity> {
        val notesById = allNotes.associateBy { it.id }
        val target = notesById[parentNoteId] ?: return emptyList()
        val paths = BranchTreeBuilder.getBreadcrumbPaths(parentNoteId, notesById, allBranches)
        val firstAncestors = paths.firstOrNull().orEmpty().mapNotNull { notesById[it.noteId] }
        return firstAncestors + target
    }

    private data class HierarchyCombined(
        val legacyTree: List<com.notebringer.app.domain.model.NoteTreeNode>,
        val branchTree: List<BranchTreeNode>,
        val allNotes: List<NoteEntity>,
        val allBranches: List<BranchEntity>,
        val allAttributes: List<AttributeEntity>,
        val existingDayNoteDates: Set<LocalDate>,
        val savedSearchNoteIds: Set<String>,
        val expandedNoteIds: Set<String>
    )

    private data class CoreLibraryInputs(
        val prefs: LibraryPreferences,
        val folderTriple: Triple<List<com.notebringer.app.domain.model.FolderTreeNode>, List<FolderEntity>, Set<String>>,
        val tags: List<com.notebringer.app.data.local.entity.TagEntity>,
        val hierarchy: HierarchyCombined
    )

    private data class LibraryPreferences(
        val filter: LibraryFilter,
        val rawQuery: String,
        val sortOption: NoteSortOption,
        val isGridView: Boolean
    )

    private data class PdfOperationState(
        val importProgress: PdfImportProgress?,
        val exportTarget: LibraryPdfExportTarget?,
        val exportProgress: ExportProgress?,
        val statusMessage: String?,
        val smartLinksEnabled: Boolean
    )

    private data class BackupState(
        val showSheet: Boolean,
        val breakdown: VaultStorageBreakdown?,
        val progress: VaultBackupProgress?,
        val pendingRestart: Boolean,
        val editorPrefs: EditorPreferences
    )
}
