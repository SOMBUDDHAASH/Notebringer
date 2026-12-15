package com.notebringer.app.ui.library

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.FolderEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteSortOption
import com.notebringer.app.data.local.entity.NoteWithTags
import com.notebringer.app.data.pdf.ExportPdfOptions
import com.notebringer.app.data.pkm.CollectionViewType
import com.notebringer.app.domain.model.LibraryFilter
import com.notebringer.app.ui.backup.BackupSettingsSheet
import com.notebringer.app.ui.components.BranchTargetPickerDialog
import com.notebringer.app.ui.library.components.CalendarJumpDialog
import com.notebringer.app.ui.library.components.CollectionKanbanBoard
import com.notebringer.app.ui.library.components.CollectionTableView
import com.notebringer.app.ui.library.components.CollectionViewSwitcherBar
import com.notebringer.app.ui.library.components.CreateNoteDialog
import com.notebringer.app.ui.library.components.CreateTagDialog
import com.notebringer.app.ui.library.components.FolderEditorDialog
import com.notebringer.app.ui.library.components.FolderPickerDialog
import com.notebringer.app.ui.library.components.FolderSidebar
import com.notebringer.app.ui.library.components.ManageNoteTagsDialog
import com.notebringer.app.ui.library.components.NoteCard
import com.notebringer.app.ui.library.components.RenameDialog
import com.notebringer.app.ui.library.components.TagFilterBar
import com.notebringer.app.ui.pdf.ExportPdfDialog
import com.notebringer.app.ui.theme.AccentSwatchColors
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun LibraryScreen(
    onOpenNote: (String, String?) -> Unit,
    onOpenTrash: () -> Unit,
    viewModel: LibraryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val systemDark = isSystemInDarkTheme()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearStatusMessage()
    }

    val importPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importPdf(uri) { importedNote ->
                onOpenNote(importedNote.id, null)
            }
        }
    }

    val scanDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.handleDocumentScanResult(result.resultCode, result.data) { importedNote ->
            onOpenNote(importedNote.id, null)
        }
    }

    var pendingLegacyAuthCallback by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val legacyCredentialLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = pendingLegacyAuthCallback
        pendingLegacyAuthCallback = null
        cb?.invoke(result.resultCode == Activity.RESULT_OK)
    }
    val launchLegacyCredentialIntent: (Intent, (Boolean) -> Unit) -> Unit = { intent, onRes ->
        pendingLegacyAuthCallback = onRes
        legacyCredentialLauncher.launch(intent)
    }

    var pendingSafExportOptions by remember { mutableStateOf<ExportPdfOptions?>(null) }
    val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val options = pendingSafExportOptions
        pendingSafExportOptions = null
        if (uri != null && options != null) {
            viewModel.exportToSafUri(uri, options, systemDark)
        }
    }

    val createBackupZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackupToZipUri(uri)
        }
    }

    val restoreBackupZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.restoreBackupFromZipUri(uri)
        }
    }

    val chooseSyncFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.onSyncFolderPicked(treeUri)
        }
    }

    var showCreateNoteDialog by remember { mutableStateOf(false) }
    var createSubNoteParent by remember { mutableStateOf<NoteEntity?>(null) }
    var createFolderParentId by remember { mutableStateOf<String?>(null) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var editingFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var movingFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var renamingNote by remember { mutableStateOf<NoteWithTags?>(null) }
    var movingNote by remember { mutableStateOf<NoteWithTags?>(null) }
    var cloningNote by remember { mutableStateOf<NoteEntity?>(null) }
    var movingBranch by remember { mutableStateOf<BranchEntity?>(null) }
    var renamingTreeNote by remember { mutableStateOf<NoteEntity?>(null) }
    var taggingNoteId by remember { mutableStateOf<String?>(null) }
    var showCreateTagDialog by remember { mutableStateOf(false) }
    var showSaveSearchDialog by remember { mutableStateOf(false) }
    var showCalendarJumpDialog by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val usePersistentSidebar = maxWidth >= 840.dp
        val isCompactToolbar = maxWidth < 600.dp

        val sidebarContent: @Composable (Modifier) -> Unit = { sidebarModifier ->
            FolderSidebar(
                activeFilter = uiState.filter,
                folderTree = uiState.folderTree,
                expandedFolderIds = uiState.expandedFolderIds,
                flatFolders = uiState.flatFolders,
                branchTree = uiState.branchTree,
                savedSearchNoteIds = uiState.savedSearchNoteIds,
                noteHierarchyTree = uiState.noteHierarchyTree,
                expandedNoteIds = uiState.expandedNoteIds,
                trashCount = uiState.trashCount,
                onSelectFilter = { filter ->
                    viewModel.selectFilter(filter)
                    if (!usePersistentSidebar) {
                        coroutineScope.launch { drawerState.close() }
                    }
                },
                onToggleFolderExpanded = viewModel::toggleFolderExpanded,
                onToggleBranchExpanded = viewModel::toggleBranchExpanded,
                onToggleNoteExpanded = viewModel::toggleNoteTreeExpanded,
                onOpenNoteFromTree = { noteId, branchId ->
                    if (!usePersistentSidebar) {
                        coroutineScope.launch { drawerState.close() }
                    }
                    onOpenNote(noteId, branchId)
                },
                onCreateSubNoteFromTree = { parentNote ->
                    if (!usePersistentSidebar) {
                        coroutineScope.launch { drawerState.close() }
                    }
                    createSubNoteParent = parentNote
                },
                onCloneNoteFromTree = { noteToClone -> cloningNote = noteToClone },
                onMoveBranchFromTree = { branchToMove -> movingBranch = branchToMove },
                onRenameNoteFromTree = { noteToRename -> renamingTreeNote = noteToRename },
                onRemoveBranchOrTrashFromTree = { node ->
                    viewModel.removeBranchOrTrashNote(node.branch.branchId)
                },
                onCreateFolder = { parentId ->
                    createFolderParentId = parentId
                    showCreateFolderDialog = true
                },
                onRenameFolder = { editingFolder = it },
                onMoveFolder = { movingFolder = it },
                onTrashFolder = { viewModel.moveFolderToTrash(it.id) },
                onOpenTrash = {
                    if (!usePersistentSidebar) {
                        coroutineScope.launch { drawerState.close() }
                    }
                    onOpenTrash()
                },
                modifier = sidebarModifier
            )
        }

        val mainContent: @Composable (Boolean) -> Unit = { showMenuButton ->
            LibraryMainPane(
                uiState = uiState,
                showMenuButton = showMenuButton,
                isCompactToolbar = isCompactToolbar,
                onOpenDrawer = { coroutineScope.launch { drawerState.open() } },
                onOpenTrash = onOpenTrash,
                onOpenTodayNote = {
                    viewModel.openTodayDayNote { todayId ->
                        onOpenNote(todayId, null)
                    }
                },
                onOpenCalendarJump = { showCalendarJumpDialog = true },
                onSearchQueryChange = viewModel::updateSearchQuery,
                onSaveCurrentSearchClick = { showSaveSearchDialog = true },
                onUpdateSavedSearchQuery = viewModel::updateSavedSearchQuery,
                onSelectSort = viewModel::selectSortOption,
                onToggleGridView = viewModel::toggleGridView,
                onSelectFilter = viewModel::selectFilter,
                onSelectCollectionViewType = viewModel::setCollectionViewType,
                onSelectKanbanGroupBy = viewModel::setCollectionKanbanGroupBy,
                onUpdateCollectionCellLabel = viewModel::updateCollectionCellLabel,
                onMoveKanbanCard = viewModel::moveCollectionKanbanCard,
                onCreateNoteClick = { showCreateNoteDialog = true },
                onImportPdfClick = {
                    viewModel.markExternalActivityTransition()
                    importPdfLauncher.launch(arrayOf("application/pdf"))
                },
                onScanDocumentClick = {
                    if (activity != null) {
                        viewModel.launchDocumentScanner(activity) { req ->
                            scanDocumentLauncher.launch(req)
                        }
                    }
                },
                onToggleSmartLinks = viewModel::toggleSmartLinksSetting,
                onOpenBackupClick = viewModel::openBackupSheet,
                onCreateTagClick = { showCreateTagDialog = true },
                onOpenNote = { noteId -> onOpenNote(noteId, null) },
                onRenameNote = { renamingNote = it },
                onTogglePin = { viewModel.togglePinned(it.note.id, it.note.isPinned) },
                onToggleFavorite = { viewModel.toggleFavorite(it.note.id, it.note.isFavorite) },
                onToggleLock = { item ->
                    if (activity != null) {
                        viewModel.toggleLocked(
                            activity = activity,
                            noteId = item.note.id,
                            currentlyLocked = item.note.isLocked,
                            launchLegacyIntent = launchLegacyCredentialIntent
                        )
                    }
                },
                onCreateSubNote = { item -> createSubNoteParent = item.note },
                onCloneNote = { item -> cloningNote = item.note },
                onMoveNote = { movingNote = it },
                onManageNoteTags = { taggingNoteId = it.note.id },
                onExportNote = { item -> viewModel.requestExportPdf(item.note.id, systemDark) },
                onTrashNote = { viewModel.moveNoteToTrash(it.note.id) },
                snackbarHostState = snackbarHostState
            )
        }

        if (usePersistentSidebar) {
            Row(modifier = Modifier.fillMaxSize()) {
                sidebarContent(Modifier.width(292.dp))
                VerticalDivider()
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    mainContent(false)
                }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
                        sidebarContent(Modifier.fillMaxWidth())
                    }
                }
            ) {
                mainContent(true)
            }
        }
    }

    if (showCreateNoteDialog || createSubNoteParent != null) {
        val subNoteParent = createSubNoteParent
        val currentFolderId = subNoteParent?.let { parent ->
            uiState.allActiveBranches.firstOrNull { it.noteId == parent.id }?.parentNoteId
        }
            ?: (uiState.filter as? LibraryFilter.Folder)?.folderId
            ?: (uiState.filter as? LibraryFilter.Branch)?.parentNoteId
        CreateNoteDialog(
            initialFolderId = currentFolderId,
            dialogTitle = if (subNoteParent != null) {
                "New Sub-Note in ${subNoteParent.title}"
            } else {
                "New Note"
            },
            onDismiss = {
                showCreateNoteDialog = false
                createSubNoteParent = null
            },
            onConfirm = { title, folderId, mode, size, template, theme ->
                showCreateNoteDialog = false
                createSubNoteParent = null
                viewModel.createNote(
                    title = title,
                    folderId = folderId,
                    pageMode = mode,
                    pageSize = size,
                    template = template,
                    paperTheme = theme,
                    parentNoteId = subNoteParent?.id
                ) { created ->
                    onOpenNote(created.id, null)
                }
            }
        )
    }

    if (showCreateFolderDialog) {
        FolderEditorDialog(
            title = if (createFolderParentId == null) "New Folder" else "New Subfolder",
            initialName = "",
            initialColorArgb = AccentSwatchColors.first(),
            onDismiss = { showCreateFolderDialog = false },
            onConfirm = { name, colorArgb ->
                showCreateFolderDialog = false
                viewModel.createFolder(name, createFolderParentId, colorArgb)
            }
        )
    }

    editingFolder?.let { folder ->
        FolderEditorDialog(
            title = "Edit Folder",
            initialName = folder.name,
            initialColorArgb = folder.colorArgb,
            onDismiss = { editingFolder = null },
            onConfirm = { name, colorArgb ->
                editingFolder = null
                viewModel.renameFolder(folder.id, name, colorArgb)
            }
        )
    }

    movingFolder?.let { folder ->
        FolderPickerDialog(
            title = "Move Folder",
            folderTree = uiState.folderTree,
            excludedFolderId = folder.id,
            currentFolderId = folder.parentId,
            onDismiss = { movingFolder = null },
            onSelectFolder = { targetParentId ->
                movingFolder = null
                viewModel.moveFolder(folder.id, targetParentId)
            }
        )
    }

    renamingNote?.let { item ->
        RenameDialog(
            title = "Rename Note",
            label = "Note title",
            initialValue = item.note.title,
            onDismiss = { renamingNote = null },
            onConfirm = { newTitle ->
                renamingNote = null
                viewModel.renameNote(item.note.id, newTitle)
            }
        )
    }

    movingNote?.let { item ->
        BranchTargetPickerDialog(
            title = "Move \"${item.note.title}\" To...",
            sourceNoteId = item.note.id,
            allNotes = uiState.allActiveHierarchyNotes,
            allBranches = uiState.allActiveBranches,
            allowRootSelection = true,
            allowPrefixInput = false,
            onSelectTarget = { targetParentId, _ ->
                movingNote = null
                viewModel.moveNoteToFolder(item.note.id, targetParentId)
            },
            onDismiss = { movingNote = null }
        )
    }

    cloningNote?.let { note ->
        BranchTargetPickerDialog(
            title = "Clone \"${note.title}\" To...",
            sourceNoteId = note.id,
            allNotes = uiState.allActiveHierarchyNotes,
            allBranches = uiState.allActiveBranches,
            allowRootSelection = true,
            allowPrefixInput = true,
            onSelectTarget = { targetParentId, prefix ->
                cloningNote = null
                viewModel.cloneNoteToParent(note.id, targetParentId, prefix)
            },
            onDismiss = { cloningNote = null }
        )
    }

    movingBranch?.let { branch ->
        BranchTargetPickerDialog(
            title = "Move Branch To...",
            sourceNoteId = branch.noteId,
            allNotes = uiState.allActiveHierarchyNotes,
            allBranches = uiState.allActiveBranches,
            allowRootSelection = true,
            allowPrefixInput = false,
            onSelectTarget = { targetParentId, _ ->
                movingBranch = null
                viewModel.moveBranch(branch.branchId, targetParentId)
            },
            onDismiss = { movingBranch = null }
        )
    }

    renamingTreeNote?.let { note ->
        RenameDialog(
            title = if (note.isFolder) "Rename Folder" else "Rename Note",
            label = "Title",
            initialValue = note.title,
            onDismiss = { renamingTreeNote = null },
            onConfirm = { newTitle ->
                renamingTreeNote = null
                viewModel.renameNote(note.id, newTitle)
            }
        )
    }

    taggingNoteId?.let { noteId ->
        val latestNote = uiState.notes.firstOrNull { it.note.id == noteId }
        if (latestNote != null) {
            ManageNoteTagsDialog(
                noteWithTags = latestNote,
                allTags = uiState.allTags,
                onToggleTag = { tagId, attached ->
                    viewModel.toggleTagForNote(noteId, tagId, attached)
                },
                onCreateAndAttachTag = { name, color ->
                    viewModel.createTag(name, color, attachToNoteId = noteId)
                },
                onDismiss = { taggingNoteId = null }
            )
        }
    }

    if (showCreateTagDialog) {
        CreateTagDialog(
            onDismiss = { showCreateTagDialog = false },
            onConfirm = { name, color ->
                showCreateTagDialog = false
                viewModel.createTag(name, color)
            }
        )
    }

    if (showSaveSearchDialog) {
        SaveSearchDialog(
            initialTitle = uiState.searchQuery.trim().take(36),
            initialQuery = uiState.searchQuery.trim(),
            onDismiss = { showSaveSearchDialog = false },
            onConfirm = { title, query ->
                showSaveSearchDialog = false
                viewModel.saveCurrentSearch(title = title, queryOverride = query)
            }
        )
    }

    uiState.pdfImportProgress?.let { importProgress ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Importing PDF") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val text = if (importProgress.currentPage > 0) {
                        "Importing page ${importProgress.currentPage} of ${importProgress.totalPages}..."
                    } else {
                        "Copying PDF into vault..."
                    }
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                    val fraction = if (importProgress.totalPages > 0) {
                        (importProgress.currentPage.toFloat() / importProgress.totalPages.toFloat())
                            .coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = viewModel::cancelPdfImport) {
                    Text("Cancel")
                }
            }
        )
    }

    uiState.exportTarget?.let { target ->
        ExportPdfDialog(
            noteTitle = target.noteTitle,
            totalPages = target.totalPages,
            currentPageIndex = null,
            pageIsPdfList = target.pageIsPdfList,
            defaultDarkPaper = target.defaultDarkPaper,
            exportProgress = uiState.exportProgress,
            onStartSaveSaf = { options, sanitizedName ->
                pendingSafExportOptions = options
                viewModel.markExternalActivityTransition()
                createPdfLauncher.launch(sanitizedName)
            },
            onStartShare = { options, _ ->
                viewModel.markExternalActivityTransition()
                viewModel.exportForShare(options, systemDark) { shareIntent ->
                    runCatching { context.startActivity(shareIntent) }
                }
            },
            onCancelExport = viewModel::cancelPdfExport,
            onDismiss = viewModel::dismissExportDialog
        )
    }

    if (showCalendarJumpDialog) {
        CalendarJumpDialog(
            existingDayDates = uiState.existingDayNoteDates,
            onSelectDate = { pickedDate ->
                showCalendarJumpDialog = false
                viewModel.openDayNoteForDate(pickedDate) { noteId ->
                    onOpenNote(noteId, null)
                }
            },
            onDismiss = { showCalendarJumpDialog = false }
        )
    }

    if (uiState.showBackupSheet) {
        BackupSettingsSheet(
            breakdown = uiState.vaultBreakdown,
            syncFolderLabel = uiState.syncFolderLabel,
            lastSyncEpochMs = uiState.lastSyncEpochMs,
            progress = uiState.backupProgress,
            onCreateZipBackup = {
                viewModel.markExternalActivityTransition()
                val suggestedName = "notebringer-backup-${LocalDate.now()}.zip"
                createBackupZipLauncher.launch(suggestedName)
            },
            onRestoreZipBackup = {
                viewModel.markExternalActivityTransition()
                restoreBackupZipLauncher.launch(
                    arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                )
            },
            onChooseSyncFolder = {
                viewModel.markExternalActivityTransition()
                chooseSyncFolderLauncher.launch(null)
            },
            onRunFolderSync = viewModel::runFolderSyncNow,
            onClearSyncFolder = viewModel::clearSyncFolder,
            onDismiss = viewModel::dismissBackupSheet
        )
    }

    if (uiState.pendingRestoreRestart) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Backup Restored") },
            text = {
                Text(
                    "Your database and vault files were restored and verified. Restart Notebringer now to load the restored vault."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val component = context.packageManager
                            .getLaunchIntentForPackage(context.packageName)
                            ?.component
                        if (component != null) {
                            val restartIntent = Intent.makeRestartActivityTask(component)
                            context.startActivity(restartIntent)
                            (context as? Activity)?.finishAffinity()
                            Runtime.getRuntime().exit(0)
                        } else {
                            viewModel.acknowledgeRestoreRestart()
                        }
                    }
                ) {
                    Text("Restart App")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryMainPane(
    uiState: LibraryUiState,
    showMenuButton: Boolean,
    isCompactToolbar: Boolean,
    onOpenDrawer: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenTodayNote: () -> Unit,
    onOpenCalendarJump: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSaveCurrentSearchClick: () -> Unit,
    onUpdateSavedSearchQuery: (noteId: String, newQuery: String) -> Unit,
    onSelectSort: (NoteSortOption) -> Unit,
    onToggleGridView: () -> Unit,
    onSelectFilter: (LibraryFilter) -> Unit,
    onSelectCollectionViewType: (CollectionViewType) -> Unit,
    onSelectKanbanGroupBy: (String) -> Unit,
    onUpdateCollectionCellLabel: (noteId: String, key: String, value: String) -> Unit,
    onMoveKanbanCard: (noteId: String, targetValue: String?) -> Unit,
    onCreateNoteClick: () -> Unit,
    onImportPdfClick: () -> Unit,
    onScanDocumentClick: () -> Unit,
    onToggleSmartLinks: () -> Unit,
    onOpenBackupClick: () -> Unit,
    onCreateTagClick: () -> Unit,
    onOpenNote: (String) -> Unit,
    onRenameNote: (NoteWithTags) -> Unit,
    onTogglePin: (NoteWithTags) -> Unit,
    onToggleFavorite: (NoteWithTags) -> Unit,
    onToggleLock: (NoteWithTags) -> Unit,
    onCreateSubNote: (NoteWithTags) -> Unit,
    onCloneNote: (NoteWithTags) -> Unit,
    onMoveNote: (NoteWithTags) -> Unit,
    onManageNoteTags: (NoteWithTags) -> Unit,
    onExportNote: (NoteWithTags) -> Unit,
    onTrashNote: (NoteWithTags) -> Unit,
    snackbarHostState: SnackbarHostState
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var settingsMenuExpanded by remember { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(uiState.activeHeaderTitle) },
                navigationIcon = {
                    if (showMenuButton) {
                        IconButton(onClick = onOpenDrawer) {
                            Icon(Icons.Outlined.Menu, contentDescription = "Open navigation")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenTodayNote) {
                        Icon(
                            imageVector = Icons.Outlined.Today,
                            contentDescription = "Today's Day Note"
                        )
                    }
                    if (!isCompactToolbar) {
                        IconButton(onClick = onOpenCalendarJump) {
                            Icon(
                                imageVector = Icons.Outlined.CalendarMonth,
                                contentDescription = "Calendar Jump"
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { sortMenuExpanded = true }) {
                            Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "Sort notes")
                        }
                        DropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false }
                        ) {
                            NoteSortOption.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.displayName) },
                                    trailingIcon = {
                                        if (uiState.sortOption == option) {
                                            Icon(Icons.Outlined.Check, contentDescription = null)
                                        }
                                    },
                                    onClick = {
                                        sortMenuExpanded = false
                                        onSelectSort(option)
                                    }
                                )
                            }
                        }
                    }
                    if (!isCompactToolbar) {
                        IconButton(onClick = onScanDocumentClick) {
                            Icon(
                                imageVector = Icons.Outlined.DocumentScanner,
                                contentDescription = "Scan document"
                            )
                        }
                        IconButton(onClick = onImportPdfClick) {
                            Icon(
                                imageVector = Icons.Outlined.PictureAsPdf,
                                contentDescription = "Import PDF"
                            )
                        }
                    }
                    IconButton(onClick = onToggleGridView) {
                        Icon(
                            imageVector = if (uiState.isGridView) {
                                Icons.AutoMirrored.Outlined.ViewList
                            } else {
                                Icons.Outlined.GridView
                            },
                            contentDescription = "Toggle grid or list layout"
                        )
                    }
                    IconButton(onClick = onOpenTrash) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Open trash")
                    }
                    Box {
                        IconButton(onClick = { settingsMenuExpanded = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "Library settings")
                        }
                        DropdownMenu(
                            expanded = settingsMenuExpanded,
                            onDismissRequest = { settingsMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Calendar Jump") },
                                leadingIcon = {
                                    Icon(Icons.Outlined.CalendarMonth, contentDescription = null)
                                },
                                onClick = {
                                    settingsMenuExpanded = false
                                    onOpenCalendarJump()
                                }
                            )
                            if (isCompactToolbar) {
                                DropdownMenuItem(
                                    text = { Text("Scan Document") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.DocumentScanner, contentDescription = null)
                                    },
                                    onClick = {
                                        settingsMenuExpanded = false
                                        onScanDocumentClick()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Import PDF") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.PictureAsPdf, contentDescription = null)
                                    },
                                    onClick = {
                                        settingsMenuExpanded = false
                                        onImportPdfClick()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Backup & Sync") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Backup, contentDescription = null)
                                },
                                onClick = {
                                    settingsMenuExpanded = false
                                    onOpenBackupClick()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Smart Links (URLs, Phones, Dates)") },
                                trailingIcon = {
                                    if (uiState.smartLinksEnabled) {
                                        Icon(Icons.Outlined.Check, contentDescription = null)
                                    }
                                },
                                onClick = {
                                    settingsMenuExpanded = false
                                    onToggleSmartLinks()
                                }
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onCreateNoteClick) {
                Icon(Icons.Outlined.Add, contentDescription = "New note")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text("Search text, #label, ~relation, dateModified>=TODAY-7…") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onSaveCurrentSearchClick) {
                                Icon(
                                    imageVector = Icons.Outlined.BookmarkAdd,
                                    contentDescription = "Save search"
                                )
                            }
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                            }
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )

            uiState.searchParseHint?.takeIf { uiState.searchQuery.isNotBlank() }?.let { hint ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.width(15.dp)
                    )
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }

            if (uiState.filter is LibraryFilter.SavedSearch && uiState.searchQuery.isBlank()) {
                SavedSearchBanner(
                    savedSearchNoteId = uiState.filter.savedSearchNoteId,
                    title = uiState.activeSavedSearchTitle ?: "Saved Search",
                    currentQuery = uiState.activeSavedSearchQuery.orEmpty(),
                    parseHint = uiState.searchParseHint,
                    matchCount = uiState.notes.size,
                    onUpdateQuery = { newQuery ->
                        onUpdateSavedSearchQuery(uiState.filter.savedSearchNoteId, newQuery)
                    },
                    onOpenSearchNote = { onOpenNote(uiState.filter.savedSearchNoteId) },
                    onClearFilter = { onSelectFilter(LibraryFilter.AllNotes) },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            if (uiState.filter is LibraryFilter.Branch && uiState.activeBranchBreadcrumb.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item(key = "branch_root") {
                        Text(
                            text = "Root /",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable {
                                onSelectFilter(LibraryFilter.AllNotes)
                            }
                        )
                    }
                    items(uiState.activeBranchBreadcrumb, key = { it.id }) { seg ->
                        Text(
                            text = "${seg.title.ifBlank { "Untitled" }} /",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable {
                                onSelectFilter(LibraryFilter.Branch(seg.id))
                            }
                        )
                    }
                    item(key = "open_container_note") {
                        TextButton(
                            onClick = { onOpenNote(uiState.filter.parentNoteId) }
                        ) {
                            Text("Open Note")
                        }
                    }
                }
            } else if (uiState.activeBreadcrumb.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(uiState.activeBreadcrumb, key = { it.id }) { folder ->
                        Text(
                            text = "${folder.name} /",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable {
                                onSelectFilter(LibraryFilter.Folder(folder.id))
                            }
                        )
                    }
                }
            }

            TagFilterBar(
                tags = uiState.allTags,
                activeFilter = uiState.filter,
                onSelectTag = { onSelectFilter(LibraryFilter.Tag(it.id)) },
                onClearTagFilter = { onSelectFilter(LibraryFilter.AllNotes) },
                onCreateTagClick = onCreateTagClick,
                modifier = Modifier.padding(vertical = 4.dp)
            )

            if (uiState.activeCollectionParentNoteId != null && uiState.searchQuery.isBlank()) {
                CollectionViewSwitcherBar(
                    viewType = uiState.collectionViewType,
                    kanbanGroupBy = uiState.collectionKanbanGroupBy,
                    availableGroupKeys = uiState.collectionKanbanModel?.availableGroupKeys
                        ?: listOf(uiState.collectionKanbanGroupBy),
                    onSelectViewType = onSelectCollectionViewType,
                    onSelectKanbanGroupBy = onSelectKanbanGroupBy
                )
            }

            val renderNoteItem: @Composable (NoteWithTags, Boolean) -> Unit = { item, gridMode ->
                val isSavedSearch = item.note.id in uiState.savedSearchNoteIds
                NoteCard(
                    item = item,
                    isGridView = gridMode,
                    cloneCount = uiState.cloneCountByNoteId[item.note.id] ?: 1,
                    isSavedSearch = isSavedSearch,
                    onOpen = {
                        if (isSavedSearch) {
                            onSelectFilter(LibraryFilter.SavedSearch(item.note.id))
                        } else {
                            onOpenNote(item.note.id)
                        }
                    },
                    onOpenInEditor = { onOpenNote(item.note.id) },
                    onRename = { onRenameNote(item) },
                    onTogglePin = { onTogglePin(item) },
                    onToggleFavorite = { onToggleFavorite(item) },
                    onToggleLock = { onToggleLock(item) },
                    onCreateSubNote = { onCreateSubNote(item) },
                    onCloneNote = { onCloneNote(item) },
                    onMoveToFolder = { onMoveNote(item) },
                    onManageTags = { onManageNoteTags(item) },
                    onExportToPdf = { onExportNote(item) },
                    onMoveToTrash = { onTrashNote(item) }
                )
            }

            if (
                uiState.activeCollectionParentNoteId != null &&
                uiState.searchQuery.isBlank() &&
                uiState.collectionViewType == CollectionViewType.TABLE &&
                uiState.collectionTableModel != null
            ) {
                CollectionTableView(
                    model = uiState.collectionTableModel,
                    onOpenNote = onOpenNote,
                    onUpdateCellLabel = onUpdateCollectionCellLabel,
                    modifier = Modifier.weight(1f)
                )
            } else if (
                uiState.activeCollectionParentNoteId != null &&
                uiState.searchQuery.isBlank() &&
                uiState.collectionViewType == CollectionViewType.KANBAN &&
                uiState.collectionKanbanModel != null
            ) {
                CollectionKanbanBoard(
                    model = uiState.collectionKanbanModel,
                    onOpenNote = onOpenNote,
                    onMoveCard = onMoveKanbanCard,
                    modifier = Modifier.weight(1f)
                )
            } else if (uiState.notes.isEmpty() && !uiState.isLoading) {
                EmptyLibraryPlaceholder(
                    isSearching = uiState.searchQuery.isNotBlank() || uiState.filter is LibraryFilter.SavedSearch,
                    modifier = Modifier.weight(1f)
                )
            } else if (uiState.isGridView) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 200.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (uiState.sortOption == NoteSortOption.GROUP_BY_DATE) {
                        uiState.dateSections.forEach { section ->
                            item(
                                key = "header_${section.bucket.label}",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                SectionHeader(label = section.bucket.label)
                            }
                            items(section.notes, key = { it.note.id }) { item ->
                                renderNoteItem(item, true)
                            }
                        }
                    } else {
                        items(uiState.notes, key = { it.note.id }) { item ->
                            renderNoteItem(item, true)
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (uiState.sortOption == NoteSortOption.GROUP_BY_DATE) {
                        uiState.dateSections.forEach { section ->
                            item(key = "header_${section.bucket.label}") {
                                SectionHeader(label = section.bucket.label)
                            }
                            items(section.notes, key = { it.note.id }) { item ->
                                renderNoteItem(item, false)
                            }
                        }
                    } else {
                        items(uiState.notes, key = { it.note.id }) { item ->
                            renderNoteItem(item, false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
    )
}

@Composable
private fun EmptyLibraryPlaceholder(
    isSearching: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (isSearching) "No matching notes" else "No notes here yet",
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (isSearching) {
                "Locked notes are excluded from search results."
            } else {
                "Tap + to create a note with paged or infinite canvas layout."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SavedSearchBanner(
    savedSearchNoteId: String,
    title: String,
    currentQuery: String,
    parseHint: String?,
    matchCount: Int,
    onUpdateQuery: (String) -> Unit,
    onOpenSearchNote: () -> Unit,
    onClearFilter: () -> Unit,
    modifier: Modifier = Modifier
) {
    var editing by remember(savedSearchNoteId) { mutableStateOf(false) }
    var draftQuery by remember(savedSearchNoteId, currentQuery) { mutableStateOf(currentQuery) }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ManageSearch,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "$matchCount matching note${if (matchCount == 1) "" else "s"} • #searchString",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = { editing = !editing }) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = null,
                            modifier = Modifier.width(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (editing) "Hide" else "Edit Query")
                    }
                    TextButton(onClick = onOpenSearchNote) {
                        Text("Note")
                    }
                    TextButton(onClick = onClearFilter) {
                        Text("All Notes")
                    }
                }
            }

            if (editing) {
                OutlinedTextField(
                    value = draftQuery,
                    onValueChange = { draftQuery = it },
                    label = { Text("Saved search query") },
                    placeholder = { Text("#course=DSP dateModified>=TODAY-7") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            draftQuery = currentQuery
                            editing = false
                        }
                    ) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Button(
                        onClick = {
                            onUpdateQuery(draftQuery)
                            editing = false
                        },
                        enabled = draftQuery.isNotBlank()
                    ) {
                        Text("Apply Query")
                    }
                }
            } else {
                Text(
                    text = if (currentQuery.isBlank()) "Empty query" else "Query: $currentQuery",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            if (!parseHint.isNullOrBlank()) {
                Text(
                    text = parseHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
    }
}

@Composable
private fun SaveSearchDialog(
    initialTitle: String,
    initialQuery: String,
    onDismiss: () -> Unit,
    onConfirm: (title: String, query: String) -> Unit
) {
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save Search Note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Creates a dynamic note with #savedSearch=true and #searchString in the current branch.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Saved search title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Query") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title, query) },
                enabled = query.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
