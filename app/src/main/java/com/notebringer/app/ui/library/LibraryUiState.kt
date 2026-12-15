package com.notebringer.app.ui.library

import com.notebringer.app.data.backup.VaultBackupProgress
import com.notebringer.app.data.backup.VaultStorageBreakdown
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.FolderEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteSortOption
import com.notebringer.app.data.local.entity.NoteWithTags
import com.notebringer.app.data.local.entity.TagEntity
import com.notebringer.app.data.pdf.ExportProgress
import com.notebringer.app.data.pdf.PdfImportProgress
import com.notebringer.app.data.pkm.CollectionKanbanModel
import com.notebringer.app.data.pkm.CollectionTableModel
import com.notebringer.app.data.pkm.CollectionViewMapper
import com.notebringer.app.data.pkm.CollectionViewType
import com.notebringer.app.domain.model.BranchTreeNode
import com.notebringer.app.domain.model.FolderTreeNode
import com.notebringer.app.domain.model.LibraryFilter
import com.notebringer.app.domain.model.NoteDateSection
import com.notebringer.app.domain.model.NoteTreeNode
import java.time.LocalDate

data class LibraryPdfExportTarget(
    val noteId: String,
    val noteTitle: String,
    val totalPages: Int,
    val pageIsPdfList: List<Boolean>,
    val defaultDarkPaper: Boolean
)

data class LibraryUiState(
    val filter: LibraryFilter = LibraryFilter.AllNotes,
    val searchQuery: String = "",
    val sortOption: NoteSortOption = NoteSortOption.GROUP_BY_DATE,
    val isGridView: Boolean = true,
    val folderTree: List<FolderTreeNode> = emptyList(),
    val flatFolders: List<FolderEntity> = emptyList(),
    val expandedFolderIds: Set<String> = emptySet(),
    val noteHierarchyTree: List<NoteTreeNode> = emptyList(),
    val branchTree: List<BranchTreeNode> = emptyList(),
    val allActiveHierarchyNotes: List<NoteEntity> = emptyList(),
    val allActiveBranches: List<BranchEntity> = emptyList(),
    val cloneCountByNoteId: Map<String, Int> = emptyMap(),
    val savedSearchNoteIds: Set<String> = emptySet(),
    val searchParseHint: String? = null,
    val activeSavedSearchQuery: String? = null,
    val activeSavedSearchTitle: String? = null,
    val expandedNoteIds: Set<String> = emptySet(),
    val activeBreadcrumb: List<FolderEntity> = emptyList(),
    val activeBranchBreadcrumb: List<NoteEntity> = emptyList(),
    val existingDayNoteDates: Set<LocalDate> = emptySet(),
    val activeCollectionParentNoteId: String? = null,
    val collectionViewType: CollectionViewType = CollectionViewType.LIST,
    val collectionKanbanGroupBy: String = CollectionViewMapper.DEFAULT_KANBAN_GROUP_BY,
    val collectionTableModel: CollectionTableModel? = null,
    val collectionKanbanModel: CollectionKanbanModel? = null,
    val allTags: List<TagEntity> = emptyList(),
    val notes: List<NoteWithTags> = emptyList(),
    val dateSections: List<NoteDateSection> = emptyList(),
    val trashedNotes: List<NoteWithTags> = emptyList(),
    val trashedFolders: List<FolderEntity> = emptyList(),
    val pdfImportProgress: PdfImportProgress? = null,
    val exportTarget: LibraryPdfExportTarget? = null,
    val exportProgress: ExportProgress? = null,
    val smartLinksEnabled: Boolean = true,
    val showBackupSheet: Boolean = false,
    val vaultBreakdown: VaultStorageBreakdown? = null,
    val backupProgress: VaultBackupProgress? = null,
    val syncFolderUri: String? = null,
    val syncFolderLabel: String? = null,
    val lastSyncEpochMs: Long? = null,
    val pendingRestoreRestart: Boolean = false,
    val statusMessage: String? = null,
    val isLoading: Boolean = true
) {
    val activeHeaderTitle: String
        get() = when {
            searchQuery.isNotBlank() -> "Search: $searchQuery"
            filter is LibraryFilter.AllNotes -> "All Notes"
            filter is LibraryFilter.Favorites -> "Favorites"
            filter is LibraryFilter.Uncategorized -> "Uncategorized"
            filter is LibraryFilter.Branch -> {
                allActiveHierarchyNotes.firstOrNull { it.id == filter.parentNoteId }
                    ?.title?.ifBlank { "Untitled" }
                    ?: "Subtree"
            }
            filter is LibraryFilter.Folder -> activeBreadcrumb.lastOrNull()?.name ?: "Folder"
            filter is LibraryFilter.Tag -> {
                val tag = allTags.firstOrNull { it.id == filter.tagId }
                if (tag != null) "#${tag.name}" else "Tagged Notes"
            }
            filter is LibraryFilter.SavedSearch -> {
                activeSavedSearchTitle
                    ?: allActiveHierarchyNotes.firstOrNull { it.id == filter.savedSearchNoteId }
                        ?.title?.ifBlank { "Saved Search" }
                    ?: "Saved Search"
            }
            else -> "Library"
        }

    val trashCount: Int
        get() = trashedNotes.size + trashedFolders.size
}
