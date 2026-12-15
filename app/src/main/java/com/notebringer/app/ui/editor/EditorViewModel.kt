package com.notebringer.app.ui.editor

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.result.IntentSenderRequest
import androidx.compose.ui.geometry.Offset
import androidx.fragment.app.FragmentActivity
import androidx.ink.strokes.Stroke
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.notebringer.app.data.audio.AudioBookmarkMetadata
import com.notebringer.app.data.audio.AudioNotePlayer
import com.notebringer.app.data.audio.AudioNoteRecorder
import com.notebringer.app.data.ink.ActiveToolMode
import com.notebringer.app.data.ink.Bounds2D
import com.notebringer.app.data.ink.BrushPreset
import com.notebringer.app.data.ink.BrushPresetStore
import com.notebringer.app.data.ink.EraserMode
import com.notebringer.app.data.ink.InkBrushFactory
import com.notebringer.app.data.ink.InkToolType
import com.notebringer.app.data.ink.LassoEngine
import com.notebringer.app.data.ink.PersistedStroke
import com.notebringer.app.data.ink.Point2D
import com.notebringer.app.data.ink.ShapeSnapRecognizer
import com.notebringer.app.data.ink.StrokeEraserEngine
import com.notebringer.app.data.ink.StylusButtonAction
import com.notebringer.app.data.ink.ThumbnailGenerator
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.entity.NoteWithPages
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PageSize
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.local.entity.newVaultId
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.markdown.AiClipboardNormalizer
import com.notebringer.app.data.markdown.MarkdownMathParser
import com.notebringer.app.data.media.DocumentScannerHelper
import com.notebringer.app.data.media.ImageBlockMetadata
import com.notebringer.app.data.media.ImageImportManager
import com.notebringer.app.data.pdf.ExportPdfOptions
import com.notebringer.app.data.pdf.ExportProgress
import com.notebringer.app.data.pdf.ExportResult
import com.notebringer.app.data.pdf.PdfBackgroundRenderer
import com.notebringer.app.data.pdf.PdfExportCoordinator
import com.notebringer.app.data.repository.EditorRepository
import com.notebringer.app.data.security.NoteAuthOutcome
import com.notebringer.app.data.security.NoteLockManager
import com.notebringer.app.data.security.NoteLockSessionStore
import com.notebringer.app.ui.editor.canvas.DocumentLayoutSnapshot
import com.notebringer.app.ui.editor.canvas.InkCanvasGeometry
import com.notebringer.app.ui.editor.components.AudioRecordingItem
import com.notebringer.app.ui.editor.history.BlockEditorCommand
import com.notebringer.app.ui.editor.history.CrossPageBlockMoveCommand
import com.notebringer.app.ui.editor.history.EditorCommand
import com.notebringer.app.ui.editor.history.EditorHistoryManager
import com.notebringer.app.ui.editor.history.IndexedStroke
import com.notebringer.app.ui.editor.history.InkEditorCommand
import com.notebringer.app.ui.editor.history.StrokeReplacement
import com.notebringer.app.ui.navigation.EditorRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteRevisionEntity
import com.notebringer.app.data.markdown.ActiveSlashQuery
import com.notebringer.app.data.markdown.SlashCommandEngine
import com.notebringer.app.data.markdown.SlashCommandId
import com.notebringer.app.data.repository.BranchRemovalOutcome
import com.notebringer.app.data.repository.NoteRepository
import com.notebringer.app.data.repository.TagRepository
import java.time.LocalDate
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlin.math.max

@HiltViewModel
class EditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val editorRepository: EditorRepository,
    private val noteRepository: NoteRepository,
    private val tagRepository: TagRepository,
    private val brushPresetStore: BrushPresetStore,
    private val thumbnailGenerator: ThumbnailGenerator,
    private val pdfBackgroundRenderer: PdfBackgroundRenderer,
    private val pdfExportCoordinator: PdfExportCoordinator,
    private val vaultStorageManager: VaultStorageManager,
    private val imageImportManager: ImageImportManager,
    private val documentScannerHelper: DocumentScannerHelper,
    private val audioNoteRecorder: AudioNoteRecorder,
    private val audioNotePlayer: AudioNotePlayer,
    private val noteLockManager: NoteLockManager,
    private val noteLockSessionStore: NoteLockSessionStore
) : ViewModel() {

    private val route = savedStateHandle.toRoute<EditorRoute>()
    val noteId: String = route.noteId
    private val initialBranchId: String? = route.branchId

    private val historyManager = EditorHistoryManager()
    val canUndo: StateFlow<Boolean> = historyManager.canUndo
    val canRedo: StateFlow<Boolean> = historyManager.canRedo

    private val _uiState = MutableStateFlow(EditorUiState(activeBranchId = initialBranchId))
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    /** Signals `EditorScreen` to scroll to a requested page index (e.g., from Page Sorter). */
    private val _scrollToPageRequest = MutableStateFlow<Int?>(null)
    val scrollToPageRequest: StateFlow<Int?> = _scrollToPageRequest.asStateFlow()

    private val dirtyPageIds = LinkedHashSet<String>()
    private val dirtyBlockUpserts = LinkedHashMap<String, ContentBlockEntity>()
    private val dirtyBlockDeletes = LinkedHashSet<String>()
    private val rawEditStartSnapshots = HashMap<String, String>()
    private val candidateOrphanAssets = LinkedHashSet<String>()
    private val imageRawDimensions = HashMap<String, Pair<Int, Int>>()

    private val loadingPages = HashSet<String>()
    private var debounceSaveJob: Job? = null
    private var titleSaveJob: Job? = null
    private var exportJob: Job? = null
    private var recordingTickerJob: Job? = null
    private var activeRecordingBlockDraft: ContentBlockEntity? = null
    private var titleInitialized = false
    private var systemInDarkThemeSnapshot = false

    @Volatile
    private var latestViewportCenter: Pair<String, Offset>? = null

    // Accumulates an entire eraser drag gesture per page into a single Undo command
    private var activeEraseGestureOriginalStrokes: MutableMap<String, List<PersistedStroke>> = mutableMapOf()
    private var activeEraseGestureActive = false

    private val shutdownFlushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        viewModelScope.launch {
            brushPresetStore.ensureLoaded()
            launch {
                brushPresetStore.observePresets().collectLatest { presets ->
                    _uiState.update { state ->
                        val activePreset = state.activePresetId?.let { id ->
                            presets.firstOrNull { it.id == id }
                        } ?: presets.firstOrNull()
                        state.copy(
                            presets = presets,
                            activePresetId = activePreset?.id ?: state.activePresetId
                        )
                    }
                }
            }
            launch {
                brushPresetStore.observePreferences().collectLatest { prefs ->
                    _uiState.update { state ->
                        val initialPreset = if (state.activePresetId == null && prefs.lastUsedPresetId != null) {
                            state.presets.firstOrNull { it.id == prefs.lastUsedPresetId }
                        } else null

                        state.copy(
                            stylusOnlyMode = prefs.stylusOnlyMode,
                            activeEraserMode = prefs.activeEraserMode,
                            eraserRadiusPt = prefs.eraserRadiusPt,
                            amoledDarkPaper = prefs.amoledDarkPaper,
                            invertPdfInDarkPaper = prefs.invertPdfInDarkPaper,
                            shapeAutoSnapEnabled = prefs.shapeAutoSnapEnabled,
                            stylusButtonAction = prefs.stylusButtonAction,
                            smartLinksEnabled = prefs.smartLinksEnabled,
                            activeInkTool = initialPreset?.toolType ?: state.activeInkTool,
                            activeColorArgb = initialPreset?.colorArgb ?: state.activeColorArgb,
                            activeSizePt = initialPreset?.sizePt ?: state.activeSizePt,
                            activeOpacity = initialPreset?.opacity ?: state.activeOpacity,
                            activePresetId = initialPreset?.id ?: state.activePresetId
                        )
                    }
                }
            }
            launch {
                noteLockSessionStore.unlockedNoteIds.collectLatest { unlockedIds ->
                    _uiState.update { it.copy(sessionUnlockedNoteIds = unlockedIds) }
                }
            }
            launch {
                audioNoteRecorder.session.collectLatest { session ->
                    _uiState.update { it.copy(recordingSession = session) }
                }
            }
            launch {
                audioNotePlayer.playbackState.collectLatest { playback ->
                    _uiState.update { it.copy(playbackState = playback) }
                }
            }
            launch {
                editorRepository.observeNoteWithPages(noteId).collectLatest { noteWithPages ->
                    handleNoteWithPagesLoaded(noteWithPages)
                }
            }
            launch {
                noteRepository.observeActiveNoteHierarchy().collectLatest { allNotes ->
                    _uiState.update { it.copy(allActiveNotes = allNotes) }
                }
            }
            launch {
                noteRepository.observeActiveBranches().collectLatest { allBranches ->
                    _uiState.update { it.copy(allActiveBranches = allBranches) }
                }
            }
            launch {
                editorRepository.observeEditorPkmGraph(noteId, initialBranchId).collectLatest { pkm ->
                    val notesById = _uiState.value.allActiveNotes.associateBy { it.id }
                    val resolvedActiveBranchId = _uiState.value.activeBranchId
                        ?.takeIf { id -> pkm.noteBranches.any { it.branchId == id } }
                        ?: pkm.noteBranches.firstOrNull()?.branchId
                    val selectedPath = pkm.breadcrumbPaths.firstOrNull { path ->
                        path.lastOrNull()?.branchId == resolvedActiveBranchId
                    } ?: pkm.breadcrumbPaths.firstOrNull().orEmpty()
                    val ancestorEntities = selectedPath.mapNotNull { seg -> notesById[seg.noteId] }

                    _uiState.update {
                        it.copy(
                            activeBranchId = resolvedActiveBranchId,
                            parentBreadcrumb = ancestorEntities,
                            breadcrumbPaths = pkm.breadcrumbPaths,
                            childNotes = pkm.childNotes,
                            noteBranches = pkm.noteBranches,
                            resolvedAttributes = pkm.resolvedAttributes,
                            backlinks = pkm.backlinks,
                            attributes = pkm.resolvedAttributes.owned,
                            effectiveVersioningLimit = pkm.effectiveVersioningLimit
                        )
                    }
                }
            }
            launch {
                editorRepository.observeRevisions(noteId).collectLatest { revisions ->
                    _uiState.update { it.copy(revisions = revisions) }
                }
            }
        }
    }

    fun updateSystemDarkTheme(isDark: Boolean) {
        systemInDarkThemeSnapshot = isDark
    }

    private fun handleNoteWithPagesLoaded(noteWithPages: NoteWithPages?) {
        if (noteWithPages == null) {
            _uiState.update { it.copy(isLoading = false) }
            return
        }
        if (noteWithPages.pages.isEmpty()) {
            viewModelScope.launch {
                editorRepository.ensureInitialPageIfEmpty(noteId)
            }
        }
        val sortedPageContents = noteWithPages.pages.sortedBy { it.page.pageIndex }
        val sortedPages = sortedPageContents.map { it.page }

        val previousEditingIds = _uiState.value.blocksByPage.values
            .asSequence()
            .flatten()
            .filter { it.isEditingRaw }
            .mapTo(HashSet()) { it.id }
        val isInitialLoad = _uiState.value.note == null

        val mergedBlocksByPage = sortedPageContents.associate { pwc ->
            val persistedList = pwc.contentBlocks
                .filterNot { it.id in dirtyBlockDeletes }
                .map { persisted ->
                    val resolved = dirtyBlockUpserts[persisted.id] ?: persisted
                    val liveEditing = !isInitialLoad && (resolved.id in previousEditingIds || dirtyBlockUpserts[resolved.id]?.isEditingRaw == true)
                    if (resolved.isEditingRaw != liveEditing) resolved.copy(isEditingRaw = liveEditing) else resolved
                }
                .toMutableList()

            val existingIds = persistedList.map { it.id }.toHashSet()
            dirtyBlockUpserts.values
                .filter { it.pageId == pwc.page.id && it.id !in existingIds && it.id !in dirtyBlockDeletes }
                .forEach { persistedList.add(it) }

            persistedList.sortBy { it.zIndex }
            pwc.page.id to persistedList
        }

        _uiState.update { state ->
            val title = if (!titleInitialized) {
                titleInitialized = true
                noteWithPages.note.title
            } else {
                state.editableTitle
            }
            state.copy(
                note = noteWithPages.note,
                pages = sortedPages,
                blocksByPage = mergedBlocksByPage,
                editableTitle = title,
                isLoading = false
            )
        }

        val currentIdx = _uiState.value.currentPageIndex
        sortedPages.forEachIndexed { idx, page ->
            if (idx in (currentIdx - 1)..(currentIdx + 1)) {
                ensurePageLoaded(page.id)
            }
        }
    }

    fun ensurePageLoaded(pageId: String) {
        if (_uiState.value.strokesByPage.containsKey(pageId) || !loadingPages.add(pageId)) return
        viewModelScope.launch {
            try {
                val loaded = editorRepository.loadPageStrokes(pageId, null)
                _uiState.update { state ->
                    if (state.strokesByPage.containsKey(pageId)) {
                        state
                    } else {
                        state.copy(strokesByPage = state.strokesByPage + (pageId to loaded))
                    }
                }
            } finally {
                loadingPages.remove(pageId)
            }
        }
    }

    fun updateVisiblePages(firstVisibleIndex: Int, lastVisibleIndex: Int) {
        val pages = _uiState.value.pages
        if (pages.isEmpty()) return
        val clampedCurrent = firstVisibleIndex.coerceIn(0, pages.lastIndex)
        if (_uiState.value.currentPageIndex != clampedCurrent) {
            _uiState.update { it.copy(currentPageIndex = clampedCurrent) }
        }
        val prefetchStart = (firstVisibleIndex - 1).coerceAtLeast(0)
        val prefetchEnd = (lastVisibleIndex + 1).coerceAtMost(pages.lastIndex)
        for (i in prefetchStart..prefetchEnd) {
            ensurePageLoaded(pages[i].id)
        }
    }

    fun updateTitle(newTitle: String) {
        _uiState.update { it.copy(editableTitle = newTitle) }
        titleSaveJob?.cancel()
        titleSaveJob = viewModelScope.launch {
            delay(450L)
            editorRepository.renameNote(noteId, newTitle)
        }
    }

    fun selectInkTool(toolType: InkToolType) {
        finishRawEditingAllBlocks()
        _uiState.update { state ->
            val switchingFromDifferentTool = state.activeInkTool != toolType
            state.copy(
                activeToolMode = ActiveToolMode.BRUSH,
                tempStylusToolOverride = null,
                activeInkTool = toolType,
                activeSizePt = if (switchingFromDifferentTool) toolType.defaultSizePt else state.activeSizePt,
                activeOpacity = if (switchingFromDifferentTool) toolType.defaultOpacity else state.activeOpacity,
                activePresetId = null,
                selectedBlockId = null,
                lassoPageId = null,
                selectedStrokeIds = emptySet(),
                selectionBoundsPt = null
            )
        }
    }

    fun selectEraserTool() {
        finishRawEditingAllBlocks()
        _uiState.update {
            it.copy(
                activeToolMode = ActiveToolMode.ERASER,
                tempStylusToolOverride = null,
                showBrushPopover = false,
                selectedBlockId = null,
                lassoPageId = null,
                selectedStrokeIds = emptySet(),
                selectionBoundsPt = null
            )
        }
    }

    fun selectLassoTool() {
        finishRawEditingAllBlocks()
        _uiState.update {
            it.copy(
                activeToolMode = ActiveToolMode.LASSO,
                tempStylusToolOverride = null,
                showBrushPopover = false,
                selectedBlockId = null
            )
        }
    }

    fun selectInteractTool() {
        _uiState.update {
            it.copy(
                activeToolMode = ActiveToolMode.INTERACT,
                tempStylusToolOverride = null,
                showBrushPopover = false,
                lassoPageId = null,
                selectedStrokeIds = emptySet(),
                selectionBoundsPt = null
            )
        }
    }

    fun setStylusTempToolOverride(overrideMode: ActiveToolMode?) {
        _uiState.update { state ->
            if (state.tempStylusToolOverride == overrideMode) state
            else state.copy(tempStylusToolOverride = overrideMode)
        }
    }

    fun openStylusQuickPalette(anchorPx: Offset) {
        _uiState.update { it.copy(stylusQuickPaletteAnchorPx = anchorPx, showBrushPopover = false) }
    }

    fun dismissStylusQuickPalette() {
        _uiState.update { it.copy(stylusQuickPaletteAnchorPx = null) }
    }

    fun selectBlock(blockId: String?) {
        finishRawEditingAllBlocks(openTextBoxBlockId = blockId)
        _uiState.update { it.copy(selectedBlockId = blockId) }
    }

    fun setEraserMode(mode: EraserMode) {
        _uiState.update { it.copy(activeEraserMode = mode) }
        viewModelScope.launch {
            brushPresetStore.updatePreferences { it.copy(activeEraserMode = mode) }
        }
    }

    fun setEraserRadius(radiusPt: Float) {
        val clamped = radiusPt.coerceIn(4f, 36f)
        _uiState.update { it.copy(eraserRadiusPt = clamped) }
        viewModelScope.launch {
            brushPresetStore.updatePreferences { it.copy(eraserRadiusPt = clamped) }
        }
    }

    fun updateBrushColor(colorArgb: Int) {
        _uiState.update { it.copy(activeColorArgb = colorArgb, activePresetId = null) }
    }

    fun updateBrushSize(sizePt: Float) {
        val clamped = sizePt.coerceIn(InkBrushFactory.MIN_BRUSH_SIZE_PT, InkBrushFactory.MAX_BRUSH_SIZE_PT)
        _uiState.update { it.copy(activeSizePt = clamped, activePresetId = null) }
    }

    fun updateBrushOpacity(opacity: Float) {
        _uiState.update { it.copy(activeOpacity = opacity.coerceIn(0.1f, 1.0f), activePresetId = null) }
    }

    fun applyPreset(preset: BrushPreset) {
        finishRawEditingAllBlocks()
        _uiState.update {
            it.copy(
                activeToolMode = ActiveToolMode.BRUSH,
                activeInkTool = preset.toolType,
                activeColorArgb = preset.colorArgb,
                activeSizePt = preset.sizePt,
                activeOpacity = preset.opacity,
                activePresetId = preset.id,
                selectedBlockId = null
            )
        }
        viewModelScope.launch {
            brushPresetStore.updatePreferences { it.copy(lastUsedPresetId = preset.id) }
        }
    }

    fun saveCurrentAsPreset() {
        val state = _uiState.value
        val preset = BrushPreset(
            label = "${state.activeInkTool.displayName} ${state.activeSizePt.toInt()}pt",
            toolType = state.activeInkTool,
            colorArgb = state.activeColorArgb,
            sizePt = state.activeSizePt,
            opacity = state.activeOpacity
        )
        viewModelScope.launch {
            brushPresetStore.addPreset(preset)
            _uiState.update { it.copy(activePresetId = preset.id) }
        }
    }

    fun deletePreset(presetId: String) {
        viewModelScope.launch {
            brushPresetStore.deletePreset(presetId)
        }
    }

    fun movePreset(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            brushPresetStore.movePreset(fromIndex, toIndex)
        }
    }

    fun toggleStylusOnlyMode() {
        val next = !_uiState.value.stylusOnlyMode
        _uiState.update { it.copy(stylusOnlyMode = next) }
        viewModelScope.launch {
            brushPresetStore.updatePreferences { it.copy(stylusOnlyMode = next) }
        }
    }

    fun toggleAmoledDarkPaper() {
        val next = !_uiState.value.amoledDarkPaper
        _uiState.update { it.copy(amoledDarkPaper = next) }
        viewModelScope.launch {
            brushPresetStore.updatePreferences { it.copy(amoledDarkPaper = next) }
        }
    }

    fun toggleInvertPdfInDarkPaper() {
        val next = !_uiState.value.invertPdfInDarkPaper
        _uiState.update { it.copy(invertPdfInDarkPaper = next) }
        viewModelScope.launch {
            brushPresetStore.updatePreferences { it.copy(invertPdfInDarkPaper = next) }
        }
    }

    fun toggleShapeAutoSnap() {
        val next = !_uiState.value.shapeAutoSnapEnabled
        _uiState.update { it.copy(shapeAutoSnapEnabled = next) }
        viewModelScope.launch {
            brushPresetStore.updatePreferences { it.copy(shapeAutoSnapEnabled = next) }
        }
    }

    fun toggleSmartLinks() {
        val next = !_uiState.value.smartLinksEnabled
        _uiState.update { it.copy(smartLinksEnabled = next) }
        viewModelScope.launch {
            brushPresetStore.updatePreferences { it.copy(smartLinksEnabled = next) }
        }
    }

    fun selectStylusButtonAction(action: StylusButtonAction) {
        _uiState.update { it.copy(stylusButtonAction = action, tempStylusToolOverride = null) }
        viewModelScope.launch {
            brushPresetStore.updatePreferences { it.copy(stylusButtonAction = action) }
        }
    }

    fun postStatusMessage(msg: String) {
        _uiState.update { it.copy(statusMessage = msg) }
    }

    fun setShowExportPdfDialog(show: Boolean) {
        if (!show && _uiState.value.exportProgress != null) return
        _uiState.update { it.copy(showExportPdfDialog = show) }
    }

    suspend fun loadPdfDisplayPage(pdfPageIndex: Int, longestEdgePx: Int): Bitmap? {
        val pdfRelPath = _uiState.value.note?.sourcePdfRelativePath ?: return null
        return editorRepository.loadPdfDisplayPage(
            relativePath = pdfRelPath,
            pdfPageIndex = pdfPageIndex,
            requestedLongestEdgePx = longestEdgePx
        )
    }

    fun exportToSafUri(uri: Uri, options: ExportPdfOptions) {
        if (exportJob?.isActive == true) return
        val currentIdx = _uiState.value.currentPageIndex
        val state = _uiState.value
        exportJob = viewModelScope.launch {
            _uiState.update { it.copy(exportProgress = ExportProgress(0, state.pages.size.coerceAtLeast(1), "Flushing edits...")) }
            try {
                flushDirtyStateNow()
                val result = pdfExportCoordinator.exportToSafUri(
                    noteId = noteId,
                    options = options,
                    currentPageIndex = currentIdx,
                    destinationUri = uri,
                    systemInDarkTheme = systemInDarkThemeSnapshot,
                    amoledDarkPaper = state.amoledDarkPaper,
                    invertPdfInDarkPaper = state.invertPdfInDarkPaper,
                    onProgress = { progress ->
                        _uiState.update { it.copy(exportProgress = progress) }
                    }
                )
                handleExportFinished(result, successMessage = "PDF saved")
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        exportProgress = null,
                        statusMessage = "PDF export cancelled"
                    )
                }
            }
        }
    }

    fun exportForShare(
        options: ExportPdfOptions,
        onShareIntentReady: (Intent) -> Unit
    ) {
        if (exportJob?.isActive == true) return
        val currentIdx = _uiState.value.currentPageIndex
        val state = _uiState.value
        exportJob = viewModelScope.launch {
            _uiState.update { it.copy(exportProgress = ExportProgress(0, state.pages.size.coerceAtLeast(1), "Flushing edits...")) }
            try {
                flushDirtyStateNow()
                val (result, shareIntent) = pdfExportCoordinator.exportToShareIntent(
                    noteId = noteId,
                    options = options,
                    currentPageIndex = currentIdx,
                    systemInDarkTheme = systemInDarkThemeSnapshot,
                    amoledDarkPaper = state.amoledDarkPaper,
                    invertPdfInDarkPaper = state.invertPdfInDarkPaper,
                    onProgress = { progress ->
                        _uiState.update { it.copy(exportProgress = progress) }
                    }
                )
                if (result is ExportResult.Success && shareIntent != null) {
                    _uiState.update { it.copy(exportProgress = null, showExportPdfDialog = false) }
                    onShareIntentReady(shareIntent)
                } else {
                    handleExportFinished(result, successMessage = "PDF ready to share")
                }
            } catch (_: CancellationException) {
                _uiState.update {
                    it.copy(
                        exportProgress = null,
                        statusMessage = "PDF export cancelled"
                    )
                }
            }
        }
    }

    fun cancelPdfExport() {
        exportJob?.cancel()
        exportJob = null
        _uiState.update { it.copy(exportProgress = null) }
    }

    private fun handleExportFinished(result: ExportResult, successMessage: String) {
        when (result) {
            is ExportResult.Success -> _uiState.update {
                it.copy(
                    exportProgress = null,
                    showExportPdfDialog = false,
                    statusMessage = "$successMessage (${result.pageCount} page${if (result.pageCount == 1) "" else "s"})"
                )
            }
            ExportResult.Cancelled -> _uiState.update {
                it.copy(exportProgress = null, statusMessage = "PDF export cancelled")
            }
            is ExportResult.Error -> _uiState.update {
                it.copy(exportProgress = null, statusMessage = result.message)
            }
        }
    }

    fun toggleToolbarCollapsed() {
        _uiState.update { it.copy(isToolbarCollapsed = !it.isToolbarCollapsed, showBrushPopover = false) }
    }

    fun setShowBrushPopover(show: Boolean) {
        _uiState.update { it.copy(showBrushPopover = show) }
    }

    fun setShowPageSettingsSheet(show: Boolean) {
        _uiState.update { it.copy(showPageSettingsSheet = show) }
    }

    fun setShowPageSorter(show: Boolean) {
        _uiState.update { it.copy(showPageSorter = show) }
    }

    // -------------------------------------------------------------------------
    // Phase 3: AI Smart Paste & Rich Content Blocks
    // -------------------------------------------------------------------------

    fun preparePasteFromClipboard(plainText: String?, htmlText: String?) {
        val normalized = AiClipboardNormalizer.normalize(plainText, htmlText)
        if (normalized.markdown.isBlank()) {
            _uiState.update { it.copy(statusMessage = "Clipboard is empty") }
            return
        }
        _uiState.update { it.copy(pendingPasteResult = normalized) }
    }

    fun dismissPasteSheet() {
        _uiState.update { it.copy(pendingPasteResult = null) }
    }

    fun updateViewportCenter(pageId: String, pageCenterPt: Offset) {
        latestViewportCenter = pageId to pageCenterPt
    }

    fun insertPastedAiContent(placement: BlockPlacement) {
        val state = _uiState.value
        val payload = state.pendingPasteResult ?: return
        val viewportCenter = latestViewportCenter
        val targetPage = viewportCenter?.first?.let { pid ->
            state.pages.firstOrNull { it.id == pid }
        } ?: state.activePage ?: state.pages.firstOrNull() ?: return
        val existingBlocks = state.blocksByPage[targetPage.id].orEmpty()
        val nextZ = (existingBlocks.maxOfOrNull { it.zIndex } ?: -1) + 1
        val floatingWidth = (targetPage.widthPt * 0.72f).coerceIn(200f, targetPage.widthPt - 48f)
        val floatingOffsetIndex = existingBlocks.count { it.placement == BlockPlacement.FLOATING } % 4

        val centeredX = if (viewportCenter != null && viewportCenter.first == targetPage.id) {
            (viewportCenter.second.x - floatingWidth * 0.5f + floatingOffsetIndex * 10f)
                .coerceIn(16f, (targetPage.widthPt - floatingWidth - 16f).coerceAtLeast(16f))
        } else {
            28f + floatingOffsetIndex * 18f
        }
        val centeredY = if (viewportCenter != null && viewportCenter.first == targetPage.id) {
            (viewportCenter.second.y - 80f + floatingOffsetIndex * 12f)
                .coerceIn(20f, (targetPage.heightPt - 180f).coerceAtLeast(20f))
        } else {
            64f + floatingOffsetIndex * 24f
        }

        val now = System.currentTimeMillis()
        val block = ContentBlockEntity(
            id = newVaultId(),
            pageId = targetPage.id,
            noteId = noteId,
            type = ContentBlockType.AI_MARKDOWN,
            placement = placement,
            xPt = if (placement == BlockPlacement.FLOATING) centeredX else 24f,
            yPt = if (placement == BlockPlacement.FLOATING) centeredY else 24f,
            widthPt = if (placement == BlockPlacement.FLOATING) floatingWidth else (targetPage.widthPt - 48f),
            heightPt = 160f,
            zIndex = nextZ,
            rawContent = payload.markdown,
            isEditingRaw = false,
            sourceApp = payload.sourceApp,
            createdAt = now,
            updatedAt = now
        )

        addNewBlock(block, enterInteractMode = true)
        _uiState.update { it.copy(pendingPasteResult = null) }
    }

    fun addTextBoxOnActivePage() {
        val state = _uiState.value
        val viewportCenter = latestViewportCenter
        val targetPage = viewportCenter?.first?.let { pid ->
            state.pages.firstOrNull { it.id == pid }
        } ?: state.activePage ?: state.pages.firstOrNull() ?: return
        val existingBlocks = state.blocksByPage[targetPage.id].orEmpty()
        val nextZ = (existingBlocks.maxOfOrNull { it.zIndex } ?: -1) + 1
        val widthPt = (targetPage.widthPt * 0.56f).coerceIn(160f, 340f)
        val heightPt = 96f
        val centerPt = if (viewportCenter != null && viewportCenter.first == targetPage.id) {
            viewportCenter.second
        } else {
            Offset(targetPage.widthPt * 0.5f, targetPage.heightPt * 0.42f)
        }
        val boxX = (centerPt.x - widthPt * 0.5f)
            .coerceIn(12f, (targetPage.widthPt - widthPt - 12f).coerceAtLeast(12f))
        val boxY = (centerPt.y - heightPt * 0.5f)
            .coerceIn(16f, (targetPage.heightPt - heightPt - 16f).coerceAtLeast(16f))
        val now = System.currentTimeMillis()

        val textBox = ContentBlockEntity(
            id = newVaultId(),
            pageId = targetPage.id,
            noteId = noteId,
            type = ContentBlockType.TEXT_BOX,
            placement = BlockPlacement.FLOATING,
            xPt = boxX,
            yPt = boxY,
            widthPt = widthPt,
            heightPt = heightPt,
            zIndex = nextZ,
            rawContent = "",
            isEditingRaw = true,
            sourceApp = null,
            createdAt = now,
            updatedAt = now
        )

        rawEditStartSnapshots[textBox.id] = ""
        addNewBlock(textBox, enterInteractMode = true)
    }

    private fun addNewBlock(block: ContentBlockEntity, enterInteractMode: Boolean) {
        finishRawEditingAllBlocks(openTextBoxBlockId = if (block.isEditingRaw) block.id else null)
        val existing = _uiState.value.blocksByPage[block.pageId].orEmpty()
        val updated = existing + block
        dirtyBlockDeletes.remove(block.id)
        dirtyBlockUpserts[block.id] = block
        historyManager.record(BlockEditorCommand.AddBlock(block.pageId, block))

        _uiState.update { state ->
            state.copy(
                blocksByPage = state.blocksByPage + (block.pageId to updated),
                selectedBlockId = block.id,
                lassoPageId = null,
                selectedStrokeIds = emptySet(),
                selectionBoundsPt = null,
                activeToolMode = if (enterInteractMode) ActiveToolMode.INTERACT else state.activeToolMode
            )
        }
        scheduleDebouncedSave()
    }

    fun toggleBlockEditRaw(pageId: String, blockId: String) {
        val currentList = _uiState.value.blocksByPage[pageId].orEmpty()
        val target = currentList.firstOrNull { it.id == blockId } ?: return
        val enteringEdit = !target.isEditingRaw

        if (enteringEdit) {
            rawEditStartSnapshots[blockId] = target.rawContent
        } else {
            val beforeContent = rawEditStartSnapshots.remove(blockId) ?: target.rawContent
            if (beforeContent != target.rawContent) {
                historyManager.record(
                    BlockEditorCommand.UpdateBlockContent(
                        pageId = pageId,
                        blockId = blockId,
                        beforeContent = beforeContent,
                        afterContent = target.rawContent,
                        beforeEditingRaw = true,
                        afterEditingRaw = false
                    )
                )
            }
        }

        val updatedBlock = target.copy(
            isEditingRaw = enteringEdit,
            updatedAt = System.currentTimeMillis()
        )
        applyUpdatedBlock(pageId, updatedBlock)
    }

    fun updateBlockRawContent(pageId: String, blockId: String, newRaw: String) {
        val currentList = _uiState.value.blocksByPage[pageId].orEmpty()
        val target = currentList.firstOrNull { it.id == blockId } ?: return
        if (target.rawContent == newRaw) return
        val updatedBlock = target.copy(
            rawContent = newRaw,
            updatedAt = System.currentTimeMillis()
        )
        applyUpdatedBlock(pageId, updatedBlock)
    }

    // -------------------------------------------------------------------------
    // Phase 7: Wiki Links, Sub-Notes, Slash Links, Revisions & Attributes
    // -------------------------------------------------------------------------

    fun onWikiLinkClicked(targetTitle: String) {
        val cleaned = targetTitle.trim()
        if (cleaned.isEmpty()) return
        viewModelScope.launch {
            flushPendingSaves()
            val targetNote = noteRepository.findActiveNoteByTitle(cleaned)
            if (targetNote != null) {
                if (targetNote.id == noteId) {
                    postStatusMessage("Already viewing \"$cleaned\"")
                } else {
                    _uiState.update {
                        it.copy(navigateToNoteRequest = NavigateToNoteRequest(targetNote.id, null))
                    }
                }
            } else {
                _uiState.update { it.copy(pendingMissingWikiLinkTitle = cleaned) }
            }
        }
    }

    fun dismissMissingWikiLinkDialog() {
        _uiState.update { it.copy(pendingMissingWikiLinkTitle = null) }
    }

    fun confirmCreateAndOpenMissingWikiLink() {
        val missingTitle = _uiState.value.pendingMissingWikiLinkTitle ?: return
        val parentNote = _uiState.value.note
        val siblingParentId = _uiState.value.noteBranches.firstOrNull()?.parentNoteId
        viewModelScope.launch {
            val created = noteRepository.createNote(
                title = missingTitle,
                folderId = null,
                parentNoteId = siblingParentId,
                pageMode = parentNote?.pageMode ?: PageMode.PAGED,
                pageSize = parentNote?.defaultPageSize ?: PageSize.A4,
                template = parentNote?.defaultTemplate ?: PaperTemplate.BLANK,
                paperTheme = parentNote?.paperTheme ?: PaperTheme.SYSTEM
            )
            editorRepository.linkNotesDirectly(sourceNoteId = noteId, targetNoteId = created.id)
            _uiState.update {
                it.copy(
                    pendingMissingWikiLinkTitle = null,
                    navigateToNoteRequest = NavigateToNoteRequest(created.id, null)
                )
            }
        }
    }

    fun openNoteViaNavigation(targetNoteId: String, branchId: String? = null) {
        if (targetNoteId == noteId) return
        flushPendingSaves()
        _uiState.update {
            it.copy(
                showPageSettingsSheet = false,
                showAttributesSheet = false,
                navigateToNoteRequest = NavigateToNoteRequest(targetNoteId, branchId)
            )
        }
    }

    fun consumeNavigateToNoteRequest() {
        _uiState.update { it.copy(navigateToNoteRequest = null) }
    }

    fun createChildSubNote(rawTitle: String) {
        val currentNote = _uiState.value.note ?: return
        val title = rawTitle.trim().ifEmpty { "Sub-note" }
        flushPendingSaves()
        viewModelScope.launch {
            val created = noteRepository.createNote(
                title = title,
                folderId = null,
                parentNoteId = noteId,
                pageMode = currentNote.pageMode,
                pageSize = currentNote.defaultPageSize,
                template = currentNote.defaultTemplate,
                paperTheme = currentNote.paperTheme
            )
            _uiState.update {
                it.copy(navigateToNoteRequest = NavigateToNoteRequest(created.id, null))
            }
        }
    }

    fun setParentNote(parentNoteId: String?) {
        viewModelScope.launch {
            val ok = noteRepository.setParentNote(noteId, parentNoteId)
            if (!ok) {
                postStatusMessage("Cannot nest a note under itself or one of its descendants")
            }
        }
    }

    fun requestSlashLinkPicker(pageId: String, blockId: String, query: ActiveSlashQuery) {
        _uiState.update {
            it.copy(
                pendingSlashLinkRequest = PendingSlashLinkRequest(
                    pageId = pageId,
                    blockId = blockId,
                    startIndex = query.startIndex,
                    endIndex = query.endIndex,
                    query = query.query
                )
            )
        }
    }

    fun dismissSlashLinkPicker() {
        _uiState.update { it.copy(pendingSlashLinkRequest = null) }
    }

    fun completeSlashLinkSelection(targetTitle: String) {
        val req = _uiState.value.pendingSlashLinkRequest ?: return
        val cleaned = targetTitle.trim()
        if (cleaned.isEmpty()) {
            dismissSlashLinkPicker()
            return
        }
        val block = _uiState.value.blocksByPage[req.pageId]?.firstOrNull { it.id == req.blockId }
        if (block == null) {
            dismissSlashLinkPicker()
            return
        }
        val replacement = SlashCommandEngine.applyCommand(
            text = block.rawContent,
            activeQuery = ActiveSlashQuery(req.startIndex, req.endIndex, req.query),
            commandId = SlashCommandId.LINK,
            todayIsoDate = LocalDate.now().toString(),
            wikiTargetTitle = cleaned
        )
        updateBlockRawContent(req.pageId, req.blockId, replacement.newText)
        _uiState.update {
            it.copy(
                pendingSlashLinkRequest = null,
                pendingBlockTextReplacement = PendingBlockTextReplacement(
                    blockId = req.blockId,
                    newText = replacement.newText,
                    newCursorIndex = replacement.newCursorIndex
                )
            )
        }
    }

    fun consumeBlockTextReplacement(blockId: String) {
        if (_uiState.value.pendingBlockTextReplacement?.blockId == blockId) {
            _uiState.update { it.copy(pendingBlockTextReplacement = null) }
        }
    }

    fun setShowRevisionHistoryDialog(show: Boolean) {
        _uiState.update { it.copy(showRevisionHistoryDialog = show) }
    }

    fun restoreRevision(revisionId: String) {
        viewModelScope.launch {
            flushDirtyStateNow()
            val restored = editorRepository.restoreTextRevision(noteId, revisionId)
            if (restored == null) {
                postStatusMessage("Unable to restore revision")
                return@launch
            }
            dirtyBlockUpserts.clear()
            dirtyBlockDeletes.clear()
            rawEditStartSnapshots.clear()
            val pages = _uiState.value.pages
            val grouped = pages.associate { page ->
                page.id to restored.filter { it.pageId == page.id }.sortedBy { it.zIndex }
            }
            val rev = _uiState.value.revisions.firstOrNull { it.id == revisionId }
            _uiState.update {
                it.copy(
                    blocksByPage = grouped,
                    editableTitle = rev?.title ?: it.editableTitle,
                    selectedBlockId = null,
                    showRevisionHistoryDialog = false,
                    statusMessage = "Revision restored"
                )
            }
        }
    }

    fun setShowAttributesSheet(show: Boolean) {
        _uiState.update { it.copy(showAttributesSheet = show) }
    }

    fun setShowCloneNoteDialog(show: Boolean) {
        _uiState.update { it.copy(showCloneNoteDialog = show) }
    }

    fun cycleBreadcrumbBranch() {
        val branches = _uiState.value.noteBranches
        if (branches.size <= 1) return
        val curIdx = branches.indexOfFirst { it.branchId == _uiState.value.activeBranchId }
        val nextBranch = branches[(curIdx + 1) % branches.size]
        val paths = _uiState.value.breadcrumbPaths
        val selectedPath = paths.firstOrNull { path ->
            path.lastOrNull()?.branchId == nextBranch.branchId
        } ?: paths.firstOrNull().orEmpty()
        val notesById = _uiState.value.allActiveNotes.associateBy { it.id }
        _uiState.update {
            it.copy(
                activeBranchId = nextBranch.branchId,
                parentBreadcrumb = selectedPath.mapNotNull { seg -> notesById[seg.noteId] }
            )
        }
    }

    fun cloneCurrentNoteTo(targetParentNoteId: String?, prefix: String?) {
        viewModelScope.launch {
            val cloned = noteRepository.cloneNoteToParent(noteId, targetParentNoteId, prefix)
            _uiState.update { it.copy(showCloneNoteDialog = false) }
            if (cloned != null) {
                postStatusMessage("Note cloned in tree (edits stay synced)")
            } else {
                postStatusMessage("Already placed under that parent or would create a cycle")
            }
        }
    }

    fun removeBranchFromCurrentNote(branchId: String) {
        viewModelScope.launch {
            if (noteRepository.removeBranchOrTrashNote(branchId) == BranchRemovalOutcome.REMOVED_CLONE) {
                postStatusMessage("Clone placement removed")
            }
        }
    }

    fun upsertCustomAttribute(key: String, value: String) {
        upsertLabelAttribute(key, value, isInheritable = false)
    }

    fun upsertLabelAttribute(name: String, value: String, isInheritable: Boolean) {
        viewModelScope.launch {
            val saved = tagRepository.upsertLabelAttribute(noteId, name, value, isInheritable)
            if (!saved) {
                postStatusMessage("Label name cannot be empty")
            }
        }
    }

    fun addRelationAttribute(name: String, targetNoteId: String, isInheritable: Boolean) {
        viewModelScope.launch {
            val saved = tagRepository.addRelationAttribute(noteId, name, targetNoteId, isInheritable)
            if (!saved) {
                postStatusMessage("Invalid relation name or target note")
            }
        }
    }

    fun setAttributeInheritable(attributeId: String, isInheritable: Boolean) {
        viewModelScope.launch {
            tagRepository.setAttributeInheritable(noteId, attributeId, isInheritable)
        }
    }

    fun deleteCustomAttribute(attributeId: String) {
        viewModelScope.launch {
            tagRepository.deleteAttribute(noteId, attributeId)
        }
    }

    fun toggleBlockTaskCheckbox(pageId: String, blockId: String, sourceLineIndex: Int) {
        val currentList = _uiState.value.blocksByPage[pageId].orEmpty()
        val target = currentList.firstOrNull { it.id == blockId } ?: return
        val toggled = MarkdownMathParser.toggleTaskCheckboxAtLine(target.rawContent, sourceLineIndex)
        if (toggled == target.rawContent) return

        historyManager.record(
            BlockEditorCommand.UpdateBlockContent(
                pageId = pageId,
                blockId = blockId,
                beforeContent = target.rawContent,
                afterContent = toggled,
                beforeEditingRaw = target.isEditingRaw,
                afterEditingRaw = target.isEditingRaw
            )
        )
        applyUpdatedBlock(pageId, target.copy(rawContent = toggled, updatedAt = System.currentTimeMillis()))
    }

    fun toggleBlockPlacement(pageId: String, blockId: String) {
        val page = _uiState.value.pages.firstOrNull { it.id == pageId } ?: return
        val target = _uiState.value.blocksByPage[pageId].orEmpty().firstOrNull { it.id == blockId } ?: return
        val nextPlacement = if (target.placement == BlockPlacement.FLOATING) {
            BlockPlacement.FLOW
        } else {
            BlockPlacement.FLOATING
        }
        val nextWidth = if (nextPlacement == BlockPlacement.FLOATING) {
            target.widthPt.coerceIn(160f, (page.widthPt * 0.75f).coerceAtLeast(200f))
        } else {
            (page.widthPt - 48f).coerceAtLeast(160f)
        }
        val nextX = if (nextPlacement == BlockPlacement.FLOATING) target.xPt.coerceAtLeast(24f) else 24f
        val nextY = if (nextPlacement == BlockPlacement.FLOATING) target.yPt.coerceAtLeast(24f) else 24f

        historyManager.record(
            BlockEditorCommand.TransformBlock(
                pageId = pageId,
                blockId = blockId,
                beforeXPt = target.xPt,
                beforeYPt = target.yPt,
                beforeWidthPt = target.widthPt,
                beforeHeightPt = target.heightPt,
                beforeZIndex = target.zIndex,
                beforePlacement = target.placement,
                afterXPt = nextX,
                afterYPt = nextY,
                afterWidthPt = nextWidth,
                afterHeightPt = target.heightPt,
                afterZIndex = target.zIndex,
                afterPlacement = nextPlacement
            )
        )

        applyUpdatedBlock(
            pageId,
            target.copy(
                placement = nextPlacement,
                xPt = nextX,
                yPt = nextY,
                widthPt = nextWidth,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    fun bringBlockToFront(pageId: String, blockId: String) {
        val currentList = _uiState.value.blocksByPage[pageId].orEmpty()
        val target = currentList.firstOrNull { it.id == blockId } ?: return
        val maxZ = currentList.maxOfOrNull { it.zIndex } ?: 0
        if (target.zIndex >= maxZ) return
        val nextZ = maxZ + 1

        historyManager.record(
            BlockEditorCommand.TransformBlock(
                pageId = pageId,
                blockId = blockId,
                beforeXPt = target.xPt,
                beforeYPt = target.yPt,
                beforeWidthPt = target.widthPt,
                beforeHeightPt = target.heightPt,
                beforeZIndex = target.zIndex,
                beforePlacement = target.placement,
                afterXPt = target.xPt,
                afterYPt = target.yPt,
                afterWidthPt = target.widthPt,
                afterHeightPt = target.heightPt,
                afterZIndex = nextZ,
                afterPlacement = target.placement
            )
        )
        applyUpdatedBlock(pageId, target.copy(zIndex = nextZ, updatedAt = System.currentTimeMillis()))
    }

    fun duplicateBlock(pageId: String, blockId: String) {
        val currentList = _uiState.value.blocksByPage[pageId].orEmpty()
        val target = currentList.firstOrNull { it.id == blockId } ?: return
        val nextZ = (currentList.maxOfOrNull { it.zIndex } ?: 0) + 1
        val now = System.currentTimeMillis()
        val copy = target.copy(
            id = newVaultId(),
            xPt = target.xPt + 16f,
            yPt = target.yPt + 16f,
            zIndex = nextZ,
            isEditingRaw = false,
            createdAt = now,
            updatedAt = now
        )
        addNewBlock(copy, enterInteractMode = false)
    }

    fun commitBlockTransform(
        pageId: String,
        blockId: String,
        targetPageId: String,
        xPt: Float,
        yPt: Float,
        widthPt: Float,
        heightPt: Float
    ) {
        val target = _uiState.value.blocksByPage[pageId].orEmpty().firstOrNull { it.id == blockId } ?: return
        if (targetPageId != pageId) {
            val destinationPage = _uiState.value.pages.firstOrNull { it.id == targetPageId } ?: return
            val moved = target.copy(
                pageId = targetPageId,
                xPt = xPt.coerceIn(0f, (destinationPage.widthPt - widthPt).coerceAtLeast(0f)),
                yPt = yPt.coerceIn(0f, (destinationPage.heightPt - heightPt).coerceAtLeast(0f)),
                widthPt = widthPt,
                heightPt = heightPt,
                updatedAt = System.currentTimeMillis()
            )
            val sourceBlocks = _uiState.value.blocksByPage[pageId].orEmpty().filterNot { it.id == blockId }
            val targetBlocks = _uiState.value.blocksByPage[targetPageId].orEmpty() + moved
            historyManager.record(
                CrossPageBlockMoveCommand(
                    pageId = pageId,
                    targetPageId = targetPageId,
                    before = target,
                    after = moved
                )
            )
            dirtyBlockUpserts[blockId] = moved
            dirtyBlockDeletes.remove(blockId)
            _uiState.update { state ->
                state.copy(
                    blocksByPage = state.blocksByPage +
                        (pageId to sourceBlocks) +
                        (targetPageId to targetBlocks.sortedBy { it.zIndex }),
                    selectedBlockId = blockId
                )
            }
            scheduleDebouncedSave()
            return
        }
        if (target.xPt == xPt && target.yPt == yPt &&
            target.widthPt == widthPt && target.heightPt == heightPt
        ) {
            return
        }

        historyManager.record(
            BlockEditorCommand.TransformBlock(
                pageId = pageId,
                blockId = blockId,
                beforeXPt = target.xPt,
                beforeYPt = target.yPt,
                beforeWidthPt = target.widthPt,
                beforeHeightPt = target.heightPt,
                beforeZIndex = target.zIndex,
                beforePlacement = target.placement,
                afterXPt = xPt,
                afterYPt = yPt,
                afterWidthPt = widthPt,
                afterHeightPt = heightPt,
                afterZIndex = target.zIndex,
                afterPlacement = target.placement
            )
        )

        applyUpdatedBlock(
            pageId,
            target.copy(
                xPt = xPt,
                yPt = yPt,
                widthPt = widthPt,
                heightPt = heightPt,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    fun moveBlockToPage(pageId: String, blockId: String, targetPageId: String) {
        if (pageId == targetPageId) return
        val block = _uiState.value.blocksByPage[pageId].orEmpty().firstOrNull { it.id == blockId } ?: return
        val target = _uiState.value.pages.firstOrNull { it.id == targetPageId } ?: return
        commitBlockTransform(
            pageId = pageId,
            blockId = blockId,
            targetPageId = targetPageId,
            xPt = block.xPt.coerceIn(0f, (target.widthPt - block.widthPt).coerceAtLeast(0f)),
            yPt = block.yPt.coerceIn(0f, (target.heightPt - block.heightPt).coerceAtLeast(0f)),
            widthPt = block.widthPt,
            heightPt = block.heightPt
        )
    }

    fun deleteBlock(pageId: String, blockId: String) {
        val currentList = _uiState.value.blocksByPage[pageId].orEmpty()
        val target = currentList.firstOrNull { it.id == blockId } ?: return
        val updated = currentList.filterNot { it.id == blockId }

        if (target.type == ContentBlockType.IMAGE && !target.assetRelativePath.isNullOrBlank()) {
            candidateOrphanAssets += target.assetRelativePath
        }
        rawEditStartSnapshots.remove(blockId)
        dirtyBlockUpserts.remove(blockId)
        dirtyBlockDeletes += blockId
        historyManager.record(BlockEditorCommand.RemoveBlock(pageId, target))

        _uiState.update { state ->
            state.copy(
                blocksByPage = state.blocksByPage + (pageId to updated),
                selectedBlockId = if (state.selectedBlockId == blockId) null else state.selectedBlockId
            )
        }
        scheduleDebouncedSave()
    }

    // -------------------------------------------------------------------------
    // Phase 5: Image Insert / Crop / Rotate & Document Scanner
    // -------------------------------------------------------------------------

    fun insertImagesFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val state = _uiState.value
            val startPage = state.activePage ?: state.pages.firstOrNull() ?: return@launch
            var targetPage: PageEntity = startPage
            var insertedCount = 0
            var lastErrorMessage: String? = null

            for ((index, uri) in uris.withIndex()) {
                if (index > 0) {
                    val nextPageIdx = _uiState.value.pages.size
                    targetPage = editorRepository.insertBlankPageAt(
                        noteId = noteId,
                        targetIndex = nextPageIdx
                    ) ?: break
                    _uiState.update { s ->
                        s.copy(strokesByPage = s.strokesByPage + (targetPage.id to emptyList()))
                    }
                }

                val blockId = newVaultId()
                val importResult = imageImportManager.importImageUriResult(noteId, blockId, uri)
                val imported = importResult.getOrElse { err ->
                    lastErrorMessage = err.localizedMessage ?: err.javaClass.simpleName
                    null
                } ?: continue
                imageRawDimensions[blockId] = imported.pixelWidth to imported.pixelHeight

                val existingBlocks = _uiState.value.blocksByPage[targetPage.id].orEmpty()
                val nextZ = (existingBlocks.maxOfOrNull { it.zIndex } ?: -1) + 1
                val aspect = (imported.pixelWidth.toFloat() / imported.pixelHeight.coerceAtLeast(1))
                    .coerceIn(0.25f, 4f)
                val maxBoxW = (targetPage.widthPt * 0.65f).coerceIn(140f, targetPage.widthPt - 48f)
                val maxBoxH = (targetPage.heightPt * 0.55f).coerceIn(120f, targetPage.heightPt - 64f)
                val wPt: Float
                val hPt: Float
                if (maxBoxW / aspect <= maxBoxH) {
                    wPt = maxBoxW
                    hPt = (maxBoxW / aspect).coerceAtLeast(64f)
                } else {
                    hPt = maxBoxH
                    wPt = (maxBoxH * aspect).coerceIn(120f, targetPage.widthPt - 48f)
                }
                val viewportCenter = latestViewportCenter
                val xPt = if (viewportCenter != null && viewportCenter.first == targetPage.id) {
                    (viewportCenter.second.x - wPt * 0.5f)
                        .coerceIn(12f, (targetPage.widthPt - wPt - 12f).coerceAtLeast(12f))
                } else {
                    ((targetPage.widthPt - wPt) * 0.5f).coerceAtLeast(16f)
                }
                val yPt = if (viewportCenter != null && viewportCenter.first == targetPage.id) {
                    (viewportCenter.second.y - hPt * 0.5f)
                        .coerceIn(16f, (targetPage.heightPt - hPt - 16f).coerceAtLeast(16f))
                } else {
                    ((targetPage.heightPt - hPt) * 0.35f).coerceAtLeast(24f)
                }
                val now = System.currentTimeMillis()

                val block = ContentBlockEntity(
                    id = blockId,
                    pageId = targetPage.id,
                    noteId = noteId,
                    type = ContentBlockType.IMAGE,
                    placement = BlockPlacement.FLOATING,
                    xPt = xPt,
                    yPt = yPt,
                    widthPt = wPt,
                    heightPt = hPt,
                    zIndex = nextZ,
                    rawContent = "",
                    assetRelativePath = imported.relativePath,
                    metadataJson = ImageBlockMetadata().encodeJson(),
                    createdAt = now,
                    updatedAt = now
                )
                candidateOrphanAssets += imported.relativePath
                addNewBlock(block, enterInteractMode = true)
                insertedCount++
            }

            if (insertedCount == 0) {
                val detail = lastErrorMessage?.let { ": $it" }.orEmpty()
                postStatusMessage("Unable to import selected image$detail")
            } else if (uris.size > 1) {
                _scrollToPageRequest.value = (_uiState.value.pages.size - 1).coerceAtLeast(0)
            }
        }
    }

    fun openCropDialogForBlock(pageId: String, blockId: String) {
        val block = _uiState.value.blocksByPage[pageId].orEmpty().firstOrNull { it.id == blockId } ?: return
        if (block.type != ContentBlockType.IMAGE || block.assetRelativePath.isNullOrBlank()) return
        _uiState.update { it.copy(cropTargetBlock = block) }
    }

    fun dismissCropDialog() {
        _uiState.update { it.copy(cropTargetBlock = null) }
    }

    fun resolveVaultFilePath(relativePath: String): String =
        vaultStorageManager.resolveVaultFile(relativePath).absolutePath

    fun rotateImageBlock(pageId: String, blockId: String) {
        val block = _uiState.value.blocksByPage[pageId].orEmpty().firstOrNull { it.id == blockId } ?: return
        val nextMeta = ImageBlockMetadata.decodeOrDefault(block.metadataJson).rotateQuarterTurnClockwise()
        commitImageMetadata(pageId, block, nextMeta)
    }

    fun applyImageCrop(pageId: String, blockId: String, updatedMeta: ImageBlockMetadata) {
        val block = _uiState.value.blocksByPage[pageId].orEmpty().firstOrNull { it.id == blockId } ?: return
        _uiState.update { it.copy(cropTargetBlock = null) }
        commitImageMetadata(pageId, block, updatedMeta.normalized())
    }

    private fun commitImageMetadata(
        pageId: String,
        block: ContentBlockEntity,
        nextMeta: ImageBlockMetadata
    ) {
        val page = _uiState.value.pages.firstOrNull { it.id == pageId }
        val maxPageW = page?.widthPt ?: 595.28f
        val maxPageH = page?.heightPt ?: 841.89f
        val relPath = block.assetRelativePath
        val dims = if (relPath != null) {
            imageRawDimensions.getOrPut(block.id) {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val file = vaultStorageManager.resolveVaultFile(relPath)
                if (file.isFile) android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
                (opts.outWidth.coerceAtLeast(1)) to (opts.outHeight.coerceAtLeast(1))
            }
        } else {
            1 to 1
        }
        val aspect = nextMeta.aspectRatioOrNull(dims.first, dims.second)
            ?: (block.widthPt / block.heightPt.coerceAtLeast(1f))
        val targetW = block.widthPt.coerceIn(120f, (maxPageW - block.xPt).coerceAtLeast(120f))
        val targetH = (targetW / aspect.coerceIn(0.2f, 5f))
            .coerceIn(64f, (maxPageH - block.yPt).coerceAtLeast(64f))
        val nextJson = nextMeta.encodeJson()

        historyManager.record(
            BlockEditorCommand.UpdateBlockMetadataAndSize(
                pageId = pageId,
                blockId = block.id,
                beforeMetadataJson = block.metadataJson,
                beforeWidthPt = block.widthPt,
                beforeHeightPt = block.heightPt,
                afterMetadataJson = nextJson,
                afterWidthPt = targetW,
                afterHeightPt = targetH
            )
        )
        applyUpdatedBlock(
            pageId,
            block.copy(
                metadataJson = nextJson,
                widthPt = targetW,
                heightPt = targetH,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    fun launchScanToPage(
        activity: FragmentActivity,
        onIntentSenderReady: (IntentSenderRequest) -> Unit
    ) {
        documentScannerHelper.launchScanner(
            activity = activity,
            allowMultiPage = true,
            onIntentSenderReady = onIntentSenderReady,
            onUnavailableOrError = ::postStatusMessage
        )
    }

    fun handleScanToPageResult(resultCode: Int, data: Intent?) {
        val output = documentScannerHelper.parseScanResult(resultCode, data) ?: return
        if (output.pageImageUris.isNotEmpty()) {
            insertImagesFromUris(output.pageImageUris)
        } else {
            postStatusMessage("No scanned pages were returned")
        }
    }

    private fun finishRawEditingAllBlocks(openTextBoxBlockId: String? = null) {
        val currentMap = _uiState.value.blocksByPage
        var anyModified = false
        val now = System.currentTimeMillis()
        val updatedMap = LinkedHashMap<String, List<ContentBlockEntity>>(currentMap.size)

        for ((pageId, list) in currentMap) {
            var listModified = false
            val nextList = list.map { block ->
                val shouldBeTextEditing = openTextBoxBlockId != null &&
                    block.id == openTextBoxBlockId &&
                    block.type == ContentBlockType.TEXT_BOX
                val keepCurrentEditing = openTextBoxBlockId != null &&
                    block.id == openTextBoxBlockId &&
                    block.isEditingRaw

                if (block.isEditingRaw && !keepCurrentEditing && !shouldBeTextEditing) {
                    val beforeContent = rawEditStartSnapshots.remove(block.id) ?: block.rawContent
                    if (beforeContent != block.rawContent) {
                        historyManager.record(
                            BlockEditorCommand.UpdateBlockContent(
                                pageId = pageId,
                                blockId = block.id,
                                beforeContent = beforeContent,
                                afterContent = block.rawContent,
                                beforeEditingRaw = true,
                                afterEditingRaw = false
                            )
                        )
                    }
                    val closed = block.copy(isEditingRaw = false, updatedAt = now)
                    dirtyBlockDeletes.remove(closed.id)
                    dirtyBlockUpserts[closed.id] = closed
                    listModified = true
                    anyModified = true
                    closed
                } else if (shouldBeTextEditing && !block.isEditingRaw) {
                    rawEditStartSnapshots[block.id] = block.rawContent
                    val opened = block.copy(isEditingRaw = true, updatedAt = now)
                    dirtyBlockDeletes.remove(opened.id)
                    dirtyBlockUpserts[opened.id] = opened
                    listModified = true
                    anyModified = true
                    opened
                } else {
                    block
                }
            }
            updatedMap[pageId] = if (listModified) nextList else list
        }

        if (anyModified) {
            _uiState.update { state -> state.copy(blocksByPage = updatedMap) }
            scheduleDebouncedSave()
        }
    }

    private fun applyUpdatedBlock(pageId: String, updatedBlock: ContentBlockEntity) {
        val currentList = _uiState.value.blocksByPage[pageId].orEmpty()
        val updatedList = currentList.map { if (it.id == updatedBlock.id) updatedBlock else it }
            .sortedBy { it.zIndex }
        dirtyBlockDeletes.remove(updatedBlock.id)
        dirtyBlockUpserts[updatedBlock.id] = updatedBlock

        _uiState.update { state ->
            state.copy(blocksByPage = state.blocksByPage + (pageId to updatedList))
        }
        scheduleDebouncedSave()
    }

    // -------------------------------------------------------------------------
    // Phase 2: Ink Strokes, Erasing & History
    // -------------------------------------------------------------------------

    fun onDocumentStrokesFinished(
        finishedStrokes: List<Stroke>,
        layoutSnapshot: DocumentLayoutSnapshot
    ) {
        if (finishedStrokes.isEmpty() || layoutSnapshot.pages.isEmpty()) return

        val state = _uiState.value
        val authoredArgb = state.activeAuthoredArgbWithOpacity()
        val authoredBrush = InkBrushFactory.createBrush(
            toolType = state.activeInkTool,
            colorArgb = authoredArgb,
            sizePt = state.activeSizePt,
            opacity = 1.0f,
            epsilon = BrushPreset.DEFAULT_EPSILON
        )

        var shouldAppendInfinitePage = false
        val updatedMap = state.strokesByPage.toMutableMap()
        val snapEnabled = state.shapeAutoSnapEnabled
        val recElapsedMs = if (audioNoteRecorder.session.value != null) {
            audioNoteRecorder.currentElapsedMs()
        } else {
            null
        }

        for (rawStroke in finishedStrokes) {
            val (anchorDocPt, maxDocYPt) = InkCanvasGeometry.measureStrokeAnchorAndMaxY(rawStroke)
            val targetMetric = InkCanvasGeometry.findPageMetricForDocumentPoint(
                layout = layoutSnapshot,
                docYpt = anchorDocPt.y
            ) ?: continue

            val pageLocalStroke = InkCanvasGeometry.shiftStrokeToPageLocal(
                sourceStroke = rawStroke,
                targetBrush = authoredBrush,
                pageDocLeftPt = targetMetric.docLeftPt,
                pageDocTopPt = targetMetric.docTopPt
            ) ?: continue

            val rawPersisted = PersistedStroke(
                id = UUID.randomUUID().toString(),
                toolType = state.activeInkTool,
                brushFamilyId = state.activeInkTool.brushFamilyId,
                authoredColorArgb = authoredArgb,
                sizePt = state.activeSizePt,
                epsilon = BrushPreset.DEFAULT_EPSILON,
                stroke = pageLocalStroke
            )

            val pageId = targetMetric.page.id
            val existing = updatedMap[pageId].orEmpty()
            val snapped = if (snapEnabled) ShapeSnapRecognizer.snapStrokeIfHeld(rawPersisted) else null

            val finalStroke = if (snapped != null) {
                val origIndex = existing.size
                updatedMap[pageId] = existing + snapped
                historyManager.record(InkEditorCommand.AddStroke(pageId, rawPersisted))
                historyManager.record(
                    InkEditorCommand.ReplaceStrokes(
                        pageId = pageId,
                        replacements = listOf(
                            StrokeReplacement(
                                original = IndexedStroke(origIndex, rawPersisted),
                                replacements = listOf(snapped)
                            )
                        )
                    )
                )
                snapped
            } else {
                updatedMap[pageId] = existing + rawPersisted
                historyManager.record(InkEditorCommand.AddStroke(pageId, rawPersisted))
                rawPersisted
            }

            if (recElapsedMs != null) {
                recordStrokeTimestampDuringAudio(
                    strokeId = finalStroke.id,
                    pageId = pageId,
                    offsetMs = recElapsedMs
                )
            }

            editorRepository.updateCachedPageStrokes(pageId, updatedMap[pageId].orEmpty())
            dirtyPageIds += pageId

            if (state.note?.pageMode == PageMode.INFINITE &&
                targetMetric.index == layoutSnapshot.pages.lastIndex
            ) {
                val localMaxY = maxDocYPt - targetMetric.docTopPt
                if (localMaxY >= targetMetric.page.heightPt - INFINITE_APPEND_THRESHOLD_PT) {
                    shouldAppendInfinitePage = true
                }
            }
        }

        _uiState.update { it.copy(strokesByPage = updatedMap) }
        scheduleDebouncedSave()

        if (shouldAppendInfinitePage) {
            appendBlankPage(scrollToNewPage = false)
        }
    }

    // -------------------------------------------------------------------------
    // Phase 5: Lasso Selection & Stroke Transforms
    // -------------------------------------------------------------------------

    fun onLassoPolygonCompleted(pageId: String, polygonPt: List<Point2D>) {
        val strokes = _uiState.value.strokesByPage[pageId].orEmpty()
        val matched = LassoEngine.selectMatchingStrokes(strokes, polygonPt)
        if (matched.isEmpty()) {
            clearLassoSelection()
            return
        }
        val bounds = LassoEngine.computeSelectionBounds(matched)
        _uiState.update {
            it.copy(
                lassoPageId = pageId,
                selectedStrokeIds = matched.map { s -> s.id }.toSet(),
                selectionBoundsPt = bounds
            )
        }
    }

    fun clearLassoSelection() {
        _uiState.update {
            it.copy(
                lassoPageId = null,
                selectedStrokeIds = emptySet(),
                selectionBoundsPt = null
            )
        }
    }

    fun commitLassoMove(dxPt: Float, dyPt: Float) {
        val state = _uiState.value
        val pageId = state.lassoPageId ?: return
        val pageStrokes = state.strokesByPage[pageId].orEmpty()
        val selected = pageStrokes.filter { it.id in state.selectedStrokeIds }
        if (selected.isEmpty()) return

        val moved = LassoEngine.translateStrokes(selected, dxPt, dyPt)
        applyLassoReplacement(pageId, pageStrokes, selected, moved)
    }

    fun commitLassoResize(beforeBounds: Bounds2D, afterBounds: Bounds2D) {
        val state = _uiState.value
        val pageId = state.lassoPageId ?: return
        val pageStrokes = state.strokesByPage[pageId].orEmpty()
        val selected = pageStrokes.filter { it.id in state.selectedStrokeIds }
        if (selected.isEmpty()) return

        val resized = LassoEngine.resizeStrokes(selected, beforeBounds, afterBounds)
        applyLassoReplacement(pageId, pageStrokes, selected, resized)
    }

    fun recolorLassoSelection(newColorArgb: Int) {
        val state = _uiState.value
        val pageId = state.lassoPageId ?: return
        val pageStrokes = state.strokesByPage[pageId].orEmpty()
        val selected = pageStrokes.filter { it.id in state.selectedStrokeIds }
        if (selected.isEmpty()) return

        val recolored = LassoEngine.recolorStrokes(selected, newColorArgb)
        applyLassoReplacement(pageId, pageStrokes, selected, recolored)
    }

    fun duplicateLassoSelection() {
        val state = _uiState.value
        val pageId = state.lassoPageId ?: return
        val pageStrokes = state.strokesByPage[pageId].orEmpty()
        val selected = pageStrokes.filter { it.id in state.selectedStrokeIds }
        if (selected.isEmpty()) return

        val clones = LassoEngine.duplicateStrokes(selected, offsetPt = 16f)
        if (clones.isEmpty()) return

        val updated = pageStrokes + clones
        editorRepository.updateCachedPageStrokes(pageId, updated)
        historyManager.record(InkEditorCommand.AddStrokes(pageId, clones))
        dirtyPageIds += pageId

        _uiState.update { s ->
            s.copy(
                strokesByPage = s.strokesByPage + (pageId to updated),
                selectedStrokeIds = clones.map { it.id }.toSet(),
                selectionBoundsPt = LassoEngine.computeSelectionBounds(clones)
            )
        }
        scheduleDebouncedSave()
    }

    fun deleteLassoSelection() {
        val state = _uiState.value
        val pageId = state.lassoPageId ?: return
        val pageStrokes = state.strokesByPage[pageId].orEmpty()
        val removed = pageStrokes.mapIndexedNotNull { idx, item ->
            if (item.id in state.selectedStrokeIds) IndexedStroke(idx, item) else null
        }
        if (removed.isEmpty()) {
            clearLassoSelection()
            return
        }

        val updated = pageStrokes.filterNot { it.id in state.selectedStrokeIds }
        editorRepository.updateCachedPageStrokes(pageId, updated)
        historyManager.record(InkEditorCommand.RemoveStrokes(pageId, removed))
        dirtyPageIds += pageId

        _uiState.update { s ->
            s.copy(
                strokesByPage = s.strokesByPage + (pageId to updated),
                lassoPageId = null,
                selectedStrokeIds = emptySet(),
                selectionBoundsPt = null
            )
        }
        scheduleDebouncedSave()
    }

    private fun applyLassoReplacement(
        pageId: String,
        pageStrokes: List<PersistedStroke>,
        selected: List<PersistedStroke>,
        replacements: List<PersistedStroke>
    ) {
        if (selected.size != replacements.size) return
        val oldToNew = selected.zip(replacements).toMap()
        val replacementCommands = pageStrokes.mapIndexedNotNull { idx, item ->
            val next = oldToNew[item] ?: return@mapIndexedNotNull null
            remapAudioStrokeTimestamps(item.id, next.id, pageId)
            StrokeReplacement(
                original = IndexedStroke(idx, item),
                replacements = listOf(next)
            )
        }
        val cmd = InkEditorCommand.ReplaceStrokes(pageId, replacementCommands)
        val mutated = cmd.apply(pageStrokes)

        editorRepository.updateCachedPageStrokes(pageId, mutated)
        historyManager.record(cmd)
        dirtyPageIds += pageId

        _uiState.update { s ->
            s.copy(
                strokesByPage = s.strokesByPage + (pageId to mutated),
                selectedStrokeIds = replacements.map { it.id }.toSet(),
                selectionBoundsPt = LassoEngine.computeSelectionBounds(replacements)
            )
        }
        scheduleDebouncedSave()
    }

    // -------------------------------------------------------------------------
    // Phase 5: Audio Bookmarks & Biometric Lock
    // -------------------------------------------------------------------------

    fun toggleAudioBar() {
        _uiState.update { it.copy(showAudioBar = !it.showAudioBar) }
    }

    fun startAudioRecording() {
        val state = _uiState.value
        val activePage = state.activePage ?: state.pages.firstOrNull() ?: return
        val blockId = newVaultId()
        val recIndex = state.audioRecordings.size + 1
        val title = "Recording $recIndex"

        viewModelScope.launch {
            val started = audioNoteRecorder.start(noteId = noteId, blockId = blockId, title = title)
            if (!started) {
                postStatusMessage("Unable to access microphone for audio recording")
                return@launch
            }
            val now = System.currentTimeMillis()
            activeRecordingBlockDraft = ContentBlockEntity(
                id = blockId,
                pageId = activePage.id,
                noteId = noteId,
                type = ContentBlockType.AUDIO_MARKER,
                placement = BlockPlacement.FLOW,
                xPt = 0f,
                yPt = 0f,
                widthPt = 120f,
                heightPt = 32f,
                zIndex = 0,
                rawContent = title,
                assetRelativePath = vaultStorageManager.defaultAssetRelativePath(noteId, "$blockId.m4a"),
                metadataJson = AudioBookmarkMetadata(
                    durationMs = 0L,
                    recordedAtEpochMs = now,
                    title = title
                ).encodeJson(),
                createdAt = now,
                updatedAt = now
            )
            _uiState.update { it.copy(showAudioBar = true, recordingElapsedMs = 0L) }
            startRecordingTicker()
        }
    }

    fun pauseAudioRecording() {
        audioNoteRecorder.pause()
    }

    fun resumeAudioRecording() {
        audioNoteRecorder.resume()
    }

    fun stopAndSaveAudioRecording() {
        recordingTickerJob?.cancel()
        recordingTickerJob = null
        val draft = activeRecordingBlockDraft
        activeRecordingBlockDraft = null
        val completed = audioNoteRecorder.stopAndSave()

        _uiState.update { it.copy(recordingElapsedMs = 0L) }
        if (completed == null || draft == null) {
            postStatusMessage("Recording was too short and discarded")
            return
        }

        val currentMeta = AudioBookmarkMetadata.decodeOrDefault(draft.metadataJson)
        val finalizedMeta = currentMeta.copy(
            durationMs = completed.durationMs,
            recordedAtEpochMs = completed.startedAtEpochMs,
            title = completed.title
        )
        val finalizedBlock = draft.copy(
            assetRelativePath = completed.relativePath,
            metadataJson = finalizedMeta.encodeJson(),
            updatedAt = System.currentTimeMillis()
        )
        val pageBlocks = _uiState.value.blocksByPage[finalizedBlock.pageId].orEmpty()
        dirtyBlockDeletes.remove(finalizedBlock.id)
        dirtyBlockUpserts[finalizedBlock.id] = finalizedBlock

        _uiState.update { s ->
            s.copy(
                blocksByPage = s.blocksByPage + (finalizedBlock.pageId to (pageBlocks + finalizedBlock)),
                selectedRecordingBlockId = finalizedBlock.id,
                showAudioBar = true
            )
        }
        scheduleDebouncedSave()
    }

    private fun startRecordingTicker() {
        recordingTickerJob?.cancel()
        recordingTickerJob = viewModelScope.launch {
            while (isActive) {
                if (audioNoteRecorder.session.value == null) break
                _uiState.update { it.copy(recordingElapsedMs = audioNoteRecorder.currentElapsedMs()) }
                kotlinx.coroutines.delay(250L)
            }
        }
    }

    private fun recordStrokeTimestampDuringAudio(strokeId: String, pageId: String, offsetMs: Long) {
        val draft = activeRecordingBlockDraft ?: return
        val nextMeta = AudioBookmarkMetadata.decodeOrDefault(draft.metadataJson)
            .withStrokeTimestamp(strokeId = strokeId, pageId = pageId, offsetMs = offsetMs)
        activeRecordingBlockDraft = draft.copy(metadataJson = nextMeta.encodeJson())
    }

    private fun remapAudioStrokeTimestamps(oldStrokeId: String, newStrokeId: String, pageId: String) {
        activeRecordingBlockDraft?.let { draft ->
            val updated = AudioBookmarkMetadata.decodeOrDefault(draft.metadataJson)
                .remapStrokeId(oldStrokeId, newStrokeId, pageId)
            activeRecordingBlockDraft = draft.copy(metadataJson = updated.encodeJson())
        }
        val state = _uiState.value
        val blocksByPage = state.blocksByPage.toMutableMap()
        var changed = false
        for ((pId, list) in blocksByPage) {
            val nextList = list.map { block ->
                if (block.type != ContentBlockType.AUDIO_MARKER) return@map block
                val oldMeta = AudioBookmarkMetadata.decodeOrDefault(block.metadataJson)
                if (oldStrokeId !in oldMeta.strokeTimestamps) return@map block
                changed = true
                val updatedMeta = oldMeta.remapStrokeId(oldStrokeId, newStrokeId, pageId)
                val nextBlock = block.copy(
                    metadataJson = updatedMeta.encodeJson(),
                    updatedAt = System.currentTimeMillis()
                )
                dirtyBlockUpserts[nextBlock.id] = nextBlock
                nextBlock
            }
            if (changed) blocksByPage[pId] = nextList
        }
        if (changed) {
            _uiState.update { it.copy(blocksByPage = blocksByPage) }
        }
    }

    fun selectRecording(blockId: String) {
        val item = _uiState.value.audioRecordings.firstOrNull { it.blockId == blockId } ?: return
        _uiState.update { it.copy(selectedRecordingBlockId = blockId) }
        audioNotePlayer.playOrSeek(item.blockId, item.relativePath, seekToMs = 0L)
    }

    fun toggleAudioPlayPause() {
        val state = _uiState.value
        val item = state.audioRecordings.firstOrNull {
            it.blockId == (state.playbackState.activeBlockId ?: state.selectedRecordingBlockId)
        } ?: state.audioRecordings.firstOrNull()
        audioNotePlayer.togglePlayPause(item?.blockId, item?.relativePath)
    }

    fun seekAudioTo(ms: Long) {
        audioNotePlayer.seekTo(ms)
    }

    fun cycleAudioPlaybackSpeed() {
        audioNotePlayer.cycleSpeed()
    }

    fun toggleJumpToStrokeMode() {
        _uiState.update { it.copy(jumpToStrokeEnabled = !it.jumpToStrokeEnabled) }
    }

    fun onTapStrokeForAudioJump(pageId: String, pointPt: Offset) {
        val recordings = _uiState.value.audioRecordings
        if (recordings.isEmpty()) return
        val strokesOnPage = _uiState.value.strokesByPage[pageId].orEmpty()
        if (strokesOnPage.isEmpty()) return

        val strokeToRec = HashMap<String, Pair<AudioRecordingItem, Long>>()
        for (rec in recordings) {
            for ((sId, offsetMs) in rec.metadata.strokeTimestamps) {
                strokeToRec[sId] = rec to offsetMs
            }
        }
        val linkedStrokes = strokesOnPage.filter { it.id in strokeToRec }
        if (linkedStrokes.isEmpty()) return

        val hit = StrokeEraserEngine.findWholeStrokeHits(
            strokes = linkedStrokes,
            startPt = pointPt,
            endPt = pointPt,
            eraserRadiusPt = 12f
        ).lastOrNull() ?: return

        val (targetRec, offsetMs) = strokeToRec[hit.id] ?: return
        _uiState.update {
            it.copy(
                selectedRecordingBlockId = targetRec.blockId,
                showAudioBar = true
            )
        }
        audioNotePlayer.playOrSeek(
            blockId = targetRec.blockId,
            relativePath = targetRec.relativePath,
            seekToMs = offsetMs
        )
    }

    fun deleteAudioRecording(item: AudioRecordingItem) {
        if (_uiState.value.playbackState.activeBlockId == item.blockId) {
            audioNotePlayer.stopAndRelease()
        }
        val currentList = _uiState.value.blocksByPage[item.pageId].orEmpty()
        val updated = currentList.filterNot { it.id == item.blockId }
        dirtyBlockUpserts.remove(item.blockId)
        dirtyBlockDeletes += item.blockId
        _uiState.update { s ->
            s.copy(
                blocksByPage = s.blocksByPage + (item.pageId to updated),
                selectedRecordingBlockId = if (s.selectedRecordingBlockId == item.blockId) null else s.selectedRecordingBlockId
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            vaultStorageManager.deleteRelativeFileQuietly(item.relativePath)
        }
        scheduleDebouncedSave()
    }

    fun authenticateLockedNote(
        activity: FragmentActivity,
        launchLegacyIntent: (Intent, (Boolean) -> Unit) -> Unit
    ) {
        noteLockManager.authenticate(
            activity = activity,
            title = "Unlock Private Note",
            subtitle = "Verify your identity to access this note",
            launchLegacyCredentialIntent = launchLegacyIntent
        ) { outcome ->
            when (outcome) {
                NoteAuthOutcome.Success -> noteLockSessionStore.unlockNote(noteId)
                NoteAuthOutcome.Cancelled -> Unit
                is NoteAuthOutcome.Unavailable -> postStatusMessage(outcome.reason)
                is NoteAuthOutcome.Error -> postStatusMessage(outcome.message)
            }
        }
    }

    fun toggleNoteLockFromEditor(
        activity: FragmentActivity,
        launchLegacyIntent: (Intent, (Boolean) -> Unit) -> Unit
    ) {
        val currentNote = _uiState.value.note ?: return
        if (!currentNote.isLocked) {
            if (!noteLockManager.isDeviceAuthenticationConfigured(activity)) {
                postStatusMessage("Set up a device PIN, pattern, password, or biometric lock in Settings first.")
                return
            }
            noteLockSessionStore.unlockNote(noteId)
            viewModelScope.launch {
                editorRepository.setNoteLocked(noteId, true)
                postStatusMessage("Note locked in-app (previews & search hidden; local backups stay unencrypted)")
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
                        editorRepository.setNoteLocked(noteId, false)
                        noteLockSessionStore.lockNote(noteId)
                        postStatusMessage("Note lock removed")
                    }
                    NoteAuthOutcome.Cancelled -> Unit
                    is NoteAuthOutcome.Unavailable -> postStatusMessage(outcome.reason)
                    is NoteAuthOutcome.Error -> postStatusMessage(outcome.message)
                }
            }
        }
    }

    fun lockNoteNow() {
        noteLockSessionStore.lockNote(noteId)
    }

    fun markExternalActivityTransition() {
        noteLockSessionStore.markExternalTransition()
    }

    fun startEraseGesture() {
        activeEraseGestureOriginalStrokes.clear()
        activeEraseGestureActive = true
    }

    fun onEraseSegment(
        pageId: String,
        startPagePt: Offset,
        endPagePt: Offset
    ) {
        if (!activeEraseGestureActive) {
            startEraseGesture()
        }
        val state = _uiState.value
        val currentStrokes = state.strokesByPage[pageId] ?: return
        if (currentStrokes.isEmpty()) return

        if (pageId !in activeEraseGestureOriginalStrokes) {
            activeEraseGestureOriginalStrokes[pageId] = currentStrokes
        }

        val radius = state.eraserRadiusPt
        val updatedList: List<PersistedStroke>? = when (state.activeEraserMode) {
            EraserMode.WHOLE_STROKE -> {
                val hits = StrokeEraserEngine.findWholeStrokeHits(
                    strokes = currentStrokes,
                    startPt = startPagePt,
                    endPt = endPagePt,
                    eraserRadiusPt = radius
                )
                if (hits.isEmpty()) {
                    null
                } else {
                    val hitIds = hits.map { it.id }.toHashSet()
                    currentStrokes.filterNot { it.id in hitIds }
                }
            }
            EraserMode.PARTIAL_AREA -> {
                val outcomes = StrokeEraserEngine.splitIntersectingStrokes(
                    strokes = currentStrokes,
                    startPt = startPagePt,
                    endPt = endPagePt,
                    eraserRadiusPt = radius
                )
                if (outcomes.isEmpty()) {
                    null
                } else {
                    val byReplacedId = outcomes.associateBy { it.replacedStroke.id }
                    buildList(currentStrokes.size + outcomes.size) {
                        for (stroke in currentStrokes) {
                            val outcome = byReplacedId[stroke.id]
                            if (outcome != null) {
                                addAll(outcome.replacementStrokes)
                            } else {
                                add(stroke)
                            }
                        }
                    }
                }
            }
        }

        if (updatedList != null) {
            _uiState.update { s ->
                s.copy(strokesByPage = s.strokesByPage + (pageId to updatedList))
            }
            editorRepository.updateCachedPageStrokes(pageId, updatedList)
            dirtyPageIds += pageId
        }
    }

    fun finishEraseGesture() {
        if (!activeEraseGestureActive) return
        activeEraseGestureActive = false

        val state = _uiState.value
        var recordedAny = false

        for ((pageId, originalList) in activeEraseGestureOriginalStrokes) {
            val finalList = state.strokesByPage[pageId] ?: originalList
            if (originalList == finalList) continue

            if (state.activeEraserMode == EraserMode.WHOLE_STROKE) {
                val finalIds = finalList.map { it.id }.toHashSet()
                val removed = originalList.mapIndexedNotNull { idx, stroke ->
                    if (stroke.id !in finalIds) IndexedStroke(idx, stroke) else null
                }
                if (removed.isNotEmpty()) {
                    historyManager.record(InkEditorCommand.RemoveStrokes(pageId, removed))
                    recordedAny = true
                }
            } else {
                val finalIds = finalList.map { it.id }.toHashSet()
                val originalIds = originalList.map { it.id }.toHashSet()
                val removedOriginals = originalList.mapIndexedNotNull { idx, stroke ->
                    if (stroke.id !in finalIds) IndexedStroke(idx, stroke) else null
                }
                val newlyCreated = finalList.filter { it.id !in originalIds }
                if (removedOriginals.isNotEmpty()) {
                    val replacements = removedOriginals.mapIndexed { idx, orig ->
                        StrokeReplacement(
                            original = orig,
                            replacements = if (idx == 0) newlyCreated else emptyList()
                        )
                    }
                    historyManager.record(InkEditorCommand.ReplaceStrokes(pageId, replacements))
                    recordedAny = true
                }
            }
        }

        activeEraseGestureOriginalStrokes.clear()
        if (recordedAny) {
            scheduleDebouncedSave()
        }
    }

    fun undo() {
        val cmd = historyManager.popUndo() ?: return
        applyCommandMutation(cmd, isUndo = true)
    }

    fun redo() {
        val cmd = historyManager.popRedo() ?: return
        applyCommandMutation(cmd, isUndo = false)
    }

    private fun applyCommandMutation(cmd: EditorCommand, isUndo: Boolean) {
        when (cmd) {
            is InkEditorCommand -> {
                viewModelScope.launch {
                    val current = _uiState.value.strokesByPage[cmd.pageId]
                        ?: editorRepository.loadPageStrokes(cmd.pageId, null)
                    val mutated = if (isUndo) cmd.revert(current) else cmd.apply(current)
                    editorRepository.updateCachedPageStrokes(cmd.pageId, mutated)
                    _uiState.update { s ->
                        s.copy(strokesByPage = s.strokesByPage + (cmd.pageId to mutated))
                    }
                    dirtyPageIds += cmd.pageId
                    scheduleDebouncedSave()
                }
            }
            is BlockEditorCommand -> {
                val current = _uiState.value.blocksByPage[cmd.pageId].orEmpty()
                val mutated = if (isUndo) cmd.revert(current) else cmd.apply(current)
                val beforeIds = current.map { it.id }.toHashSet()
                val afterById = mutated.associateBy { it.id }

                // Track dirty upserts & deletes accurately for Room sync
                beforeIds.forEach { oldId ->
                    if (oldId !in afterById) {
                        dirtyBlockUpserts.remove(oldId)
                        dirtyBlockDeletes += oldId
                    }
                }
                mutated.forEach { block ->
                    dirtyBlockDeletes.remove(block.id)
                    dirtyBlockUpserts[block.id] = block
                }

                _uiState.update { s ->
                    s.copy(
                        blocksByPage = s.blocksByPage + (cmd.pageId to mutated.sortedBy { it.zIndex }),
                        selectedBlockId = s.selectedBlockId?.takeIf { id -> id in afterById }
                    )
                }
                scheduleDebouncedSave()
            }
            is CrossPageBlockMoveCommand -> {
                val from = if (isUndo) cmd.targetPageId else cmd.pageId
                val to = if (isUndo) cmd.pageId else cmd.targetPageId
                val block = if (isUndo) cmd.before else cmd.after
                val state = _uiState.value
                val sourceBlocks = state.blocksByPage[from].orEmpty().filterNot { it.id == block.id }
                val targetBlocks = state.blocksByPage[to].orEmpty().filterNot { it.id == block.id } + block
                val normalized = block.copy(pageId = to, updatedAt = System.currentTimeMillis())
                dirtyBlockUpserts[block.id] = normalized
                dirtyBlockDeletes.remove(block.id)
                _uiState.update { current ->
                    current.copy(
                        blocksByPage = current.blocksByPage +
                            (from to sourceBlocks) +
                            (to to (targetBlocks.filterNot { it.id == block.id } + normalized).sortedBy { it.zIndex }),
                        selectedBlockId = block.id
                    )
                }
                scheduleDebouncedSave()
            }
        }
    }

    fun togglePageMode() {
        val currentNote = _uiState.value.note ?: return
        val nextMode = if (currentNote.pageMode == PageMode.PAGED) {
            PageMode.INFINITE
        } else {
            PageMode.PAGED
        }
        viewModelScope.launch {
            editorRepository.setPageMode(noteId, nextMode)
        }
    }

    fun updateNoteDefaults(
        pageSize: PageSize,
        template: PaperTemplate,
        paperTheme: PaperTheme
    ) {
        viewModelScope.launch {
            editorRepository.updateNoteDefaults(noteId, pageSize, template, paperTheme)
        }
    }

    fun updatePageOverrides(
        pageId: String,
        templateOverride: PaperTemplate?,
        paperThemeOverride: PaperTheme?
    ) {
        viewModelScope.launch {
            editorRepository.updatePageOverrides(pageId, templateOverride, paperThemeOverride)
        }
    }

    fun appendBlankPage(scrollToNewPage: Boolean = true) {
        val nextIndex = _uiState.value.pages.size
        insertPageAt(index = nextIndex, scrollToPage = scrollToNewPage)
    }

    fun insertPageAt(
        index: Int,
        templateOverride: PaperTemplate? = null,
        paperThemeOverride: PaperTheme? = null,
        scrollToPage: Boolean = false
    ) {
        viewModelScope.launch {
            val created = editorRepository.insertBlankPageAt(
                noteId = noteId,
                targetIndex = index,
                templateOverride = templateOverride,
                paperThemeOverride = paperThemeOverride
            ) ?: return@launch
            _uiState.update { state ->
                state.copy(strokesByPage = state.strokesByPage + (created.id to emptyList()))
            }
            if (scrollToPage) {
                _scrollToPageRequest.value = index
            }
        }
    }

    fun duplicatePage(sourcePageId: String) {
        viewModelScope.launch {
            flushDirtyStateNow()
            val cloned = editorRepository.duplicatePage(noteId, sourcePageId) ?: return@launch
            val clonedStrokes = _uiState.value.strokesByPage[sourcePageId]
                ?: editorRepository.loadPageStrokes(cloned.id, null)
            _uiState.update { state ->
                state.copy(strokesByPage = state.strokesByPage + (cloned.id to clonedStrokes))
            }
        }
    }

    fun reorderPages(orderedPageIds: List<String>) {
        viewModelScope.launch {
            editorRepository.reorderPages(noteId, orderedPageIds)
        }
    }

    fun deletePageOrClearLast(pageId: String) {
        viewModelScope.launch {
            val pages = _uiState.value.pages
            if (pages.size <= 1) {
                editorRepository.clearPageStrokes(noteId, pageId)
                historyManager.purgeForPage(pageId)
                _uiState.update { s ->
                    s.copy(
                        strokesByPage = s.strokesByPage + (pageId to emptyList()),
                        statusMessage = "Cleared the final page instead of deleting it"
                    )
                }
            } else {
                val deleted = editorRepository.deletePage(noteId, pageId)
                if (deleted) {
                    historyManager.purgeForPage(pageId)
                    dirtyPageIds.remove(pageId)
                    _uiState.update { s ->
                        s.copy(
                            strokesByPage = s.strokesByPage - pageId,
                            blocksByPage = s.blocksByPage - pageId
                        )
                    }
                }
            }
        }
    }

    fun jumpToPage(pageIndex: Int) {
        _uiState.update { it.copy(showPageSorter = false, currentPageIndex = pageIndex) }
        _scrollToPageRequest.value = pageIndex
    }

    fun consumeScrollToPageRequest() {
        _scrollToPageRequest.value = null
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    suspend fun renderPagePreviewBitmap(page: PageEntity): Bitmap = withContext(Dispatchers.Default) {
        val state = _uiState.value
        val strokes = state.strokesByPage[page.id]
            ?: editorRepository.loadPageStrokes(page.id, null)
        val pdfRelPath = state.note?.sourcePdfRelativePath
        val pdfBgBitmap = if (page.backgroundPdfPageIndex != null && !pdfRelPath.isNullOrBlank()) {
            editorRepository.loadPdfDisplayPage(pdfRelPath, page.backgroundPdfPageIndex, 480)
        } else {
            null
        }
        thumbnailGenerator.renderPageBitmap(
            page = page,
            strokes = strokes,
            template = state.effectiveTemplateFor(page),
            paperTheme = state.effectiveThemeFor(page),
            systemInDarkTheme = systemInDarkThemeSnapshot,
            amoledDarkPaper = state.amoledDarkPaper,
            targetWidthPx = 360,
            pdfBackgroundBitmap = pdfBgBitmap
        )
    }

    private fun scheduleDebouncedSave() {
        debounceSaveJob?.cancel()
        debounceSaveJob = viewModelScope.launch {
            delay(SAVE_DEBOUNCE_MS)
            flushDirtyStateNow()
        }
    }

    fun flushPendingSaves() {
        if (audioNoteRecorder.session.value != null) {
            stopAndSaveAudioRecording()
        }
        debounceSaveJob?.cancel()
        titleSaveJob?.cancel()
        viewModelScope.launch {
            withContext(NonCancellable) {
                flushDirtyStateNow()
            }
        }
    }

    private suspend fun flushDirtyStateNow() {
        val state = _uiState.value
        val pendingTitle = state.editableTitle.trim()
        if (pendingTitle.isNotEmpty() && state.note != null && pendingTitle != state.note.title) {
            editorRepository.renameNote(noteId, pendingTitle)
        }

        val upserts = dirtyBlockUpserts.values.map { block ->
            if (block.isEditingRaw) block.copy(isEditingRaw = false) else block
        }
        val deletes = dirtyBlockDeletes.toList()
        if (upserts.isNotEmpty() || deletes.isNotEmpty()) {
            dirtyBlockUpserts.clear()
            dirtyBlockDeletes.clear()
            editorRepository.persistBlockMutations(noteId, upserts, deletes)
            editorRepository.maybeCaptureTextRevision(noteId, force = false)
        }

        val toSave = dirtyPageIds.toList()
        if (toSave.isEmpty()) return
        dirtyPageIds.clear()

        var savedFirstPage = false
        val firstPage = state.pages.firstOrNull()
        for (pageId in toSave) {
            val strokes = state.strokesByPage[pageId] ?: continue
            editorRepository.savePageStrokes(noteId, pageId, strokes)
            if (firstPage != null && pageId == firstPage.id) {
                savedFirstPage = true
            }
        }

        if (savedFirstPage && firstPage != null) {
            val firstStrokes = state.strokesByPage[firstPage.id].orEmpty()
            editorRepository.generateAndSaveThumbnail(
                noteId = noteId,
                firstPage = firstPage,
                firstPageStrokes = firstStrokes,
                template = state.effectiveTemplateFor(firstPage),
                paperTheme = state.effectiveThemeFor(firstPage),
                systemInDarkTheme = systemInDarkThemeSnapshot,
                amoledDarkPaper = state.amoledDarkPaper
            )
        }
    }

    override fun onCleared() {
        val snapshotState = _uiState.value
        // Finalize any active audio recording synchronously before tearing down coroutine scopes
        val recordingFinalizedBlock = if (audioNoteRecorder.session.value != null) {
            val draft = activeRecordingBlockDraft
            activeRecordingBlockDraft = null
            val completed = audioNoteRecorder.stopAndSave()
            if (draft != null && completed != null) {
                val meta = AudioBookmarkMetadata.decodeOrDefault(draft.metadataJson).copy(
                    durationMs = completed.durationMs,
                    recordedAtEpochMs = completed.startedAtEpochMs,
                    title = completed.title
                )
                draft.copy(
                    assetRelativePath = completed.relativePath,
                    metadataJson = meta.encodeJson(),
                    updatedAt = System.currentTimeMillis()
                )
            } else null
        } else null

        if (recordingFinalizedBlock != null) {
            dirtyBlockDeletes.remove(recordingFinalizedBlock.id)
            dirtyBlockUpserts[recordingFinalizedBlock.id] = recordingFinalizedBlock
        }

        val toSave = dirtyPageIds.toList()
        val upserts = dirtyBlockUpserts.values.map { block ->
            if (block.isEditingRaw) block.copy(isEditingRaw = false) else block
        }
        val deletes = dirtyBlockDeletes.toList()
        val assetsToCheckOrphan = candidateOrphanAssets.toList()
        dirtyPageIds.clear()
        dirtyBlockUpserts.clear()
        dirtyBlockDeletes.clear()
        candidateOrphanAssets.clear()

        val referencedAssets = snapshotState.blocksByPage.values
            .flatten()
            .mapNotNull { it.assetRelativePath }
            .toHashSet()
        recordingFinalizedBlock?.assetRelativePath?.let { referencedAssets += it }

        val pendingTitle = snapshotState.editableTitle.trim()
        val hasTitleDelta = snapshotState.note != null && pendingTitle.isNotEmpty() && pendingTitle != snapshotState.note.title

        shutdownFlushScope.launch {
            try {
                if (hasTitleDelta) {
                    editorRepository.renameNote(noteId, pendingTitle)
                }
                if (upserts.isNotEmpty() || deletes.isNotEmpty()) {
                    editorRepository.persistBlockMutations(noteId, upserts, deletes)
                }
                editorRepository.maybeCaptureTextRevision(noteId, force = false)
                toSave.forEach { pageId ->
                    snapshotState.strokesByPage[pageId]?.let { strokes ->
                        editorRepository.savePageStrokes(noteId, pageId, strokes)
                    }
                }
                val firstPage = snapshotState.pages.firstOrNull()
                if (firstPage != null && firstPage.id in toSave) {
                    editorRepository.generateAndSaveThumbnail(
                        noteId = noteId,
                        firstPage = firstPage,
                        firstPageStrokes = snapshotState.strokesByPage[firstPage.id].orEmpty(),
                        template = snapshotState.effectiveTemplateFor(firstPage),
                        paperTheme = snapshotState.effectiveThemeFor(firstPage),
                        systemInDarkTheme = systemInDarkThemeSnapshot,
                        amoledDarkPaper = snapshotState.amoledDarkPaper
                    )
                }
                assetsToCheckOrphan.forEach { relPath ->
                    if (relPath !in referencedAssets) {
                        vaultStorageManager.deleteRelativeFileQuietly(relPath)
                    }
                }
            } finally {
                pdfBackgroundRenderer.releaseNoteDocuments(noteId)
            }
        }
        recordingTickerJob?.cancel()
        audioNotePlayer.stopAndRelease()
        exportJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val SAVE_DEBOUNCE_MS = 500L
        private const val INFINITE_APPEND_THRESHOLD_PT = 120f
    }
}
