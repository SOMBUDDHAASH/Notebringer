package com.notebringer.app.ui.editor

import androidx.compose.ui.geometry.Offset
import com.notebringer.app.data.audio.ActiveRecordingSession
import com.notebringer.app.data.audio.AudioBookmarkMetadata
import com.notebringer.app.data.audio.AudioPlaybackUiState
import com.notebringer.app.data.ink.ActiveToolMode
import com.notebringer.app.data.ink.Bounds2D
import com.notebringer.app.data.ink.BrushPreset
import com.notebringer.app.data.ink.EraserMode
import com.notebringer.app.data.ink.InkBrushFactory
import com.notebringer.app.data.ink.InkColorAdapter
import com.notebringer.app.data.ink.InkToolType
import com.notebringer.app.data.ink.PersistedStroke
import com.notebringer.app.data.ink.StylusButtonAction
import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteRevisionEntity
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.markdown.NormalizedClipboardResult
import com.notebringer.app.data.pdf.ExportProgress
import com.notebringer.app.data.pkm.ResolvedBacklink
import com.notebringer.app.data.pkm.ResolvedNoteAttributes
import com.notebringer.app.domain.model.BranchBreadcrumbItem
import com.notebringer.app.ui.editor.canvas.PaperTemplateRenderer
import com.notebringer.app.ui.editor.components.AudioRecordingItem

data class NavigateToNoteRequest(
    val noteId: String,
    val branchId: String? = null
)

data class PendingSlashLinkRequest(
    val pageId: String,
    val blockId: String,
    val startIndex: Int,
    val endIndex: Int,
    val query: String
)

data class PendingBlockTextReplacement(
    val blockId: String,
    val newText: String,
    val newCursorIndex: Int,
    val nonce: Long = System.nanoTime()
)

data class EditorUiState(
    val note: NoteEntity? = null,
    val pages: List<PageEntity> = emptyList(),
    val strokesByPage: Map<String, List<PersistedStroke>> = emptyMap(),
    val blocksByPage: Map<String, List<ContentBlockEntity>> = emptyMap(),
    val selectedBlockId: String? = null,
    val cropTargetBlock: ContentBlockEntity? = null,
    val pendingPasteResult: NormalizedClipboardResult? = null,
    val editableTitle: String = "",
    val activeToolMode: ActiveToolMode = ActiveToolMode.BRUSH,
    val tempStylusToolOverride: ActiveToolMode? = null,
    val activeInkTool: InkToolType = InkToolType.PEN,
    val activeColorArgb: Int = 0xFF111827.toInt(),
    val activeSizePt: Float = InkToolType.PEN.defaultSizePt,
    val activeOpacity: Float = InkToolType.PEN.defaultOpacity,
    val activeEraserMode: EraserMode = EraserMode.WHOLE_STROKE,
    val eraserRadiusPt: Float = 12f,
    val stylusOnlyMode: Boolean = false,
    val amoledDarkPaper: Boolean = false,
    val invertPdfInDarkPaper: Boolean = false,
    val shapeAutoSnapEnabled: Boolean = true,
    val stylusButtonAction: StylusButtonAction = StylusButtonAction.HOLD_TO_ERASE,
    val smartLinksEnabled: Boolean = true,
    val stylusQuickPaletteAnchorPx: Offset? = null,
    val presets: List<BrushPreset> = emptyList(),
    val activePresetId: String? = null,
    val lassoPageId: String? = null,
    val selectedStrokeIds: Set<String> = emptySet(),
    val selectionBoundsPt: Bounds2D? = null,
    val showAudioBar: Boolean = false,
    val selectedRecordingBlockId: String? = null,
    val recordingSession: ActiveRecordingSession? = null,
    val recordingElapsedMs: Long = 0L,
    val playbackState: AudioPlaybackUiState = AudioPlaybackUiState(),
    val jumpToStrokeEnabled: Boolean = false,
    val sessionUnlockedNoteIds: Set<String> = emptySet(),
    val currentPageIndex: Int = 0,
    val isToolbarCollapsed: Boolean = false,
    val showBrushPopover: Boolean = false,
    val showPageSettingsSheet: Boolean = false,
    val showPageSorter: Boolean = false,
    val showExportPdfDialog: Boolean = false,
    val exportProgress: ExportProgress? = null,
    val activeBranchId: String? = null,
    val parentBreadcrumb: List<NoteEntity> = emptyList(),
    val breadcrumbPaths: List<List<BranchBreadcrumbItem>> = emptyList(),
    val childNotes: List<NoteEntity> = emptyList(),
    val noteBranches: List<BranchEntity> = emptyList(),
    val allActiveBranches: List<BranchEntity> = emptyList(),
    val resolvedAttributes: ResolvedNoteAttributes? = null,
    val backlinks: List<ResolvedBacklink> = emptyList(),
    val allActiveNotes: List<NoteEntity> = emptyList(),
    val revisions: List<NoteRevisionEntity> = emptyList(),
    val attributes: List<AttributeEntity> = emptyList(),
    val effectiveVersioningLimit: Int = 15,
    val showAttributesSheet: Boolean = false,
    val showCloneNoteDialog: Boolean = false,
    val showRevisionHistoryDialog: Boolean = false,
    val pendingMissingWikiLinkTitle: String? = null,
    val pendingSlashLinkRequest: PendingSlashLinkRequest? = null,
    val pendingBlockTextReplacement: PendingBlockTextReplacement? = null,
    val navigateToNoteRequest: NavigateToNoteRequest? = null,
    val isLoading: Boolean = true,
    val statusMessage: String? = null
) {
    val activePage: PageEntity?
        get() = pages.getOrNull(currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)))

    val effectiveToolMode: ActiveToolMode
        get() = tempStylusToolOverride ?: activeToolMode

    val isNoteAccessBlocked: Boolean
        get() = note?.isLocked == true && note.id !in sessionUnlockedNoteIds

    val audioRecordings: List<AudioRecordingItem>
        get() = blocksByPage.values
            .flatten()
            .filter { it.type == ContentBlockType.AUDIO_MARKER && !it.assetRelativePath.isNullOrBlank() }
            .sortedBy { it.createdAt }
            .map { block ->
                AudioRecordingItem(
                    blockId = block.id,
                    pageId = block.pageId,
                    relativePath = block.assetRelativePath!!,
                    metadata = AudioBookmarkMetadata.decodeOrDefault(block.metadataJson)
                )
            }

    val highlightedAudioStrokeIds: Set<String>
        get() {
            if (!playbackState.isPlaying || playbackState.activeBlockId == null) return emptySet()
            val item = audioRecordings.firstOrNull { it.blockId == playbackState.activeBlockId } ?: return emptySet()
            return item.metadata.strokesNearPlayhead(playbackState.positionMs, windowMs = 1_000L)
        }

    fun effectiveTemplateFor(page: PageEntity): PaperTemplate =
        page.templateOverride ?: note?.defaultTemplate ?: PaperTemplate.BLANK

    fun effectiveThemeFor(page: PageEntity): PaperTheme =
        page.paperThemeOverride ?: note?.paperTheme ?: PaperTheme.SYSTEM

    fun activeAuthoredArgbWithOpacity(): Int =
        InkBrushFactory.applyOpacity(activeColorArgb, activeOpacity)

    fun resolvedIsDarkForActivePage(systemInDarkTheme: Boolean): Boolean {
        val currentPage = activePage
        val theme = currentPage?.let(::effectiveThemeFor) ?: note?.paperTheme ?: PaperTheme.SYSTEM
        return PaperTemplateRenderer.resolvePalette(
            theme = theme,
            systemInDarkTheme = systemInDarkTheme,
            amoledDarkPaper = amoledDarkPaper
        ).isDarkPaper
    }

    fun activeDisplayColorArgb(systemInDarkTheme: Boolean): Int {
        val isDarkPaper = resolvedIsDarkForActivePage(systemInDarkTheme)

        return InkColorAdapter.adaptForPaper(
            authoredColorArgb = activeAuthoredArgbWithOpacity(),
            isDarkPaper = isDarkPaper,
            isHighlighter = activeInkTool.isHighlighter
        )
    }
}
