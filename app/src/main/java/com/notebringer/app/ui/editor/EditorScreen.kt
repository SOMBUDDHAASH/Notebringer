package com.notebringer.app.ui.editor

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.notebringer.app.data.ink.ActiveToolMode
import com.notebringer.app.data.ink.BrushPreset
import com.notebringer.app.data.ink.EraserMode
import com.notebringer.app.data.ink.InkBrushFactory
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.media.ImageBlockMetadata
import com.notebringer.app.data.pdf.ExportPdfOptions
import com.notebringer.app.data.security.SecureWindowFlagController
import com.notebringer.app.ui.components.BranchTargetPickerDialog
import com.notebringer.app.ui.editor.blocks.PasteFromAiSheet
import com.notebringer.app.ui.editor.canvas.InkPageCanvas
import com.notebringer.app.ui.editor.components.AttributesBacklinksSheet
import com.notebringer.app.ui.editor.components.AudioBar
import com.notebringer.app.ui.editor.components.BrushSettingsPopover
import com.notebringer.app.ui.editor.components.BrushToolbar
import com.notebringer.app.ui.editor.components.EditorTopBar
import com.notebringer.app.ui.editor.components.FavoritesBar
import com.notebringer.app.ui.editor.components.ImageCropDialog
import com.notebringer.app.ui.editor.components.LockedNoteCover
import com.notebringer.app.ui.editor.components.PageSettingsSheet
import com.notebringer.app.ui.editor.components.RevisionHistoryDialog
import com.notebringer.app.ui.editor.components.SlashNotePickerDialog
import com.notebringer.app.ui.editor.components.StylusQuickPalette
import com.notebringer.app.ui.editor.sorter.PageSorterScreen
import com.notebringer.app.ui.pdf.ExportPdfDialog

@Composable
fun EditorScreen(
    onBack: () -> Unit,
    onOpenNote: (String, String?) -> Unit = { _, _ -> },
    viewModel: EditorViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
    val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()
    val scrollToPageRequest by viewModel.scrollToPageRequest.collectAsStateWithLifecycle()

    val systemDark = isSystemInDarkTheme()
    LaunchedEffect(systemDark) {
        viewModel.updateSystemDarkTheme(systemDark)
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusMessage()
    }
    LaunchedEffect(uiState.navigateToNoteRequest) {
        val navReq = uiState.navigateToNoteRequest ?: return@LaunchedEffect
        viewModel.consumeNavigateToNoteRequest()
        onOpenNote(navReq.noteId, navReq.branchId)
    }
    var showCreateSubNoteDialog by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    var pendingSafOptions by remember { mutableStateOf<ExportPdfOptions?>(null) }
    val createPdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val options = pendingSafOptions
        pendingSafOptions = null
        if (uri != null && options != null) {
            viewModel.exportToSafUri(uri, options)
        }
    }

    val pickImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.insertImagesFromUris(listOf(uri))
        }
    }

    val scanToPageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.handleScanToPageResult(result.resultCode, result.data)
    }

    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startAudioRecording()
        } else {
            viewModel.postStatusMessage("Microphone permission is required to record voice bookmarks.")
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

    val requestStartAudioRecording: () -> Unit = {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            viewModel.startAudioRecording()
        } else {
            viewModel.markExternalActivityTransition()
            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val secureWindowToken = remember { java.util.UUID.randomUUID().toString() }
    val isLockedNote = uiState.note?.isLocked == true
    DisposableEffect(isLockedNote, activity, lifecycleOwner) {
        val win = activity?.window
        if (win != null && isLockedNote) {
            SecureWindowFlagController.acquire(win, secureWindowToken)
        }
        val secureLifecycleObserver = LifecycleEventObserver { _, event ->
            if (win != null && isLockedNote && event == Lifecycle.Event.ON_RESUME) {
                SecureWindowFlagController.reapplyIfSecured(win)
            }
        }
        lifecycleOwner.lifecycle.addObserver(secureLifecycleObserver)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(secureLifecycleObserver)
            if (win != null) {
                SecureWindowFlagController.release(win, secureWindowToken)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.flushPendingSaves()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val navigateBackAndFlush: () -> Unit = {
        viewModel.flushPendingSaves()
        onBack()
    }

    val note = uiState.note
    if (note != null && uiState.isNoteAccessBlocked) {
        var autoPrompted by remember(note.id) { mutableStateOf(false) }
        LaunchedEffect(note.id) {
            if (!autoPrompted && activity != null) {
                autoPrompted = true
                viewModel.authenticateLockedNote(activity, launchLegacyCredentialIntent)
            }
        }
        BackHandler(onBack = onBack)
        LockedNoteCover(
            onUnlock = {
                activity?.let { act ->
                    viewModel.authenticateLockedNote(act, launchLegacyCredentialIntent)
                }
            },
            onBack = onBack
        )
        return
    }

    val readClipboardAndPreparePaste: () -> Unit = {
        runCatching {
            val cm = context.getSystemService(ClipboardManager::class.java)
            val clip = cm?.primaryClip
            val item = if (clip != null && clip.itemCount > 0) clip.getItemAt(0) else null
            val plain = item?.coerceToText(context)?.toString()?.take(100_000)
            val html = item?.htmlText?.take(250_000)
            viewModel.preparePasteFromClipboard(plain, html)
        }.onFailure { err ->
            viewModel.postStatusMessage(
                "Unable to read clipboard: ${err.localizedMessage ?: "Unsupported content"}"
            )
        }
    }

    BackHandler(
        enabled = uiState.cropTargetBlock != null ||
            uiState.stylusQuickPaletteAnchorPx != null ||
            uiState.showPageSorter ||
            uiState.showBrushPopover ||
            uiState.selectedStrokeIds.isNotEmpty() ||
            uiState.selectedBlockId != null
    ) {
        when {
            uiState.cropTargetBlock != null -> viewModel.dismissCropDialog()
            uiState.stylusQuickPaletteAnchorPx != null -> viewModel.dismissStylusQuickPalette()
            uiState.showPageSorter -> viewModel.setShowPageSorter(false)
            uiState.showBrushPopover -> viewModel.setShowBrushPopover(false)
            uiState.selectedStrokeIds.isNotEmpty() -> viewModel.clearLassoSelection()
            uiState.selectedBlockId != null -> viewModel.selectBlock(null)
        }
    }
    if (uiState.showPageSorter && note != null) {
        PageSorterScreen(
            pages = uiState.pages,
            currentPageIndex = uiState.currentPageIndex,
            defaultTemplate = note.defaultTemplate,
            defaultTheme = note.paperTheme,
            renderPreview = viewModel::renderPagePreviewBitmap,
            onJumpToPage = viewModel::jumpToPage,
            onInsertPageAt = { targetIndex, tpl, thm ->
                viewModel.insertPageAt(targetIndex, tpl, thm)
            },
            onDuplicatePage = viewModel::duplicatePage,
            onUpdatePageOverrides = viewModel::updatePageOverrides,
            onReorderPages = viewModel::reorderPages,
            onDeleteOrClearPage = viewModel::deletePageOrClearLast,
            onClose = { viewModel.setShowPageSorter(false) }
        )
        return
    }

    val displayColorArgb = uiState.activeDisplayColorArgb(systemDark)
    val displayBrush = remember(
        uiState.effectiveToolMode,
        uiState.activeInkTool,
        displayColorArgb,
        uiState.activeSizePt
    ) {
        if (uiState.effectiveToolMode == ActiveToolMode.BRUSH) {
            InkBrushFactory.createBrush(
                toolType = uiState.activeInkTool,
                colorArgb = displayColorArgb,
                sizePt = uiState.activeSizePt,
                opacity = 1.0f,
                epsilon = BrushPreset.DEFAULT_EPSILON
            )
        } else {
            null
        }
    }

    val triggerInsertImage: () -> Unit = {
        viewModel.markExternalActivityTransition()
        pickImageLauncher.launch(arrayOf("image/*"))
    }

    val triggerScanToPage: () -> Unit = {
        if (activity != null) {
            viewModel.launchScanToPage(activity) { request ->
                scanToPageLauncher.launch(request)
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            EditorTopBar(
                title = uiState.editableTitle,
                onTitleChange = viewModel::updateTitle,
                canUndo = canUndo,
                canRedo = canRedo,
                stylusOnlyMode = uiState.stylusOnlyMode,
                isLockedNote = note?.isLocked == true,
                hasAudioRecordings = uiState.audioRecordings.isNotEmpty(),
                isRecordingAudio = uiState.recordingSession != null,
                isAudioBarExpanded = uiState.showAudioBar,
                pageMode = note?.pageMode ?: PageMode.PAGED,
                currentPageIndex = uiState.currentPageIndex,
                pageCount = uiState.pages.size,
                onBack = navigateBackAndFlush,
                onUndo = viewModel::undo,
                onRedo = viewModel::redo,
                onToggleStylusOnly = viewModel::toggleStylusOnlyMode,
                onToggleAudioBar = viewModel::toggleAudioBar,
                onLockNowAndClose = {
                    viewModel.flushPendingSaves()
                    viewModel.lockNoteNow()
                    onBack()
                },
                onToggleNoteLock = {
                    if (activity != null) {
                        viewModel.toggleNoteLockFromEditor(activity, launchLegacyCredentialIntent)
                    }
                },
                onPasteFromAi = readClipboardAndPreparePaste,
                onAddTextBox = viewModel::addTextBoxOnActivePage,
                onInsertImage = triggerInsertImage,
                onScanToPage = triggerScanToPage,
                onOpenPageSorter = { viewModel.setShowPageSorter(true) },
                onTogglePageMode = viewModel::togglePageMode,
                onOpenPageSettings = { viewModel.setShowPageSettingsSheet(true) },
                onOpenAttributesSheet = { viewModel.setShowAttributesSheet(true) },
                onCloneNote = { viewModel.setShowCloneNoteDialog(true) },
                onOpenRevisionHistory = { viewModel.setShowRevisionHistoryDialog(true) },
                onCreateSubNote = { showCreateSubNoteDialog = true },
                onExportToPdf = { viewModel.setShowExportPdfDialog(true) },
                onToggleToolbarCollapsed = viewModel::toggleToolbarCollapsed
            )
        }
    ) { innerPadding ->
        if (uiState.isLoading || note == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                if (uiState.isLoading) {
                    CircularProgressIndicator()
                } else {
                    Text("Note not found")
                }
            }
        } else {
            var overlayRect by remember { mutableStateOf<Rect?>(null) }
            var toolbarOffsetX by rememberSaveable(viewModel.noteId) { mutableStateOf(0f) }
            var toolbarOffsetY by rememberSaveable(viewModel.noteId) { mutableStateOf(0f) }
            val maskPath = remember(overlayRect) {
                overlayRect?.let { rect -> Path().apply { addRect(rect) } }
            }

            val brushToolbar: @Composable () -> Unit = {
                BrushToolbar(
                    activeToolMode = uiState.effectiveToolMode,
                    activeInkTool = uiState.activeInkTool,
                    activeColorArgb = uiState.activeColorArgb,
                    activeSizePt = uiState.activeSizePt,
                    activeEraserMode = uiState.activeEraserMode,
                    isCollapsed = uiState.isToolbarCollapsed,
                    onSelectInkTool = viewModel::selectInkTool,
                    onOpenBrushSettings = {
                        viewModel.setShowBrushPopover(!uiState.showBrushPopover)
                    },
                    onSelectEraser = viewModel::selectEraserTool,
                    onToggleEraserMode = {
                        val next = if (uiState.activeEraserMode == EraserMode.WHOLE_STROKE) {
                            EraserMode.PARTIAL_AREA
                        } else {
                            EraserMode.WHOLE_STROKE
                        }
                        viewModel.setEraserMode(next)
                    },
                    onSelectLasso = viewModel::selectLassoTool,
                    onSelectInteract = viewModel::selectInteractTool,
                    onPasteFromAi = readClipboardAndPreparePaste,
                    onAddTextBox = viewModel::addTextBoxOnActivePage,
                    onInsertImage = triggerInsertImage,
                    onSaveFavorite = viewModel::saveCurrentAsPreset,
                    onToggleCollapsed = viewModel::toggleToolbarCollapsed,
                    onDrag = { dx, dy ->
                        toolbarOffsetX += dx
                        toolbarOffsetY += dy
                    }
                )
            }

            val favoritesBar: @Composable () -> Unit = {
                FavoritesBar(
                    presets = uiState.presets,
                    activePresetId = uiState.activePresetId,
                    onSelectPreset = viewModel::applyPreset,
                    onAddCurrentPreset = viewModel::saveCurrentAsPreset,
                    onDeletePreset = viewModel::deletePreset,
                    onMovePreset = viewModel::movePreset
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding()
            ) {
                if (uiState.parentBreadcrumb.isNotEmpty() || uiState.childNotes.isNotEmpty() || uiState.noteBranches.size > 1) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Root",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clickable { navigateBackAndFlush() }
                                        .padding(vertical = 4.dp, horizontal = 2.dp)
                                )
                                Text(
                                    text = ">",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                uiState.parentBreadcrumb.forEach { ancestor ->
                                    Text(
                                        text = ancestor.title.ifBlank { "Untitled" },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .clickable { viewModel.openNoteViaNavigation(ancestor.id) }
                                            .padding(vertical = 4.dp, horizontal = 2.dp)
                                    )
                                    Text(
                                        text = ">",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = uiState.editableTitle.ifBlank { note.title },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (uiState.noteBranches.size > 1) {
                                    AssistChip(
                                        onClick = viewModel::cycleBreadcrumbBranch,
                                        label = { Text("Cloned ×${uiState.noteBranches.size}") }
                                    )
                                }
                                uiState.childNotes.forEach { child ->
                                    AssistChip(
                                        onClick = { viewModel.openNoteViaNavigation(child.id) },
                                        label = {
                                            Text(
                                                text = child.title.ifBlank { "Untitled" },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    )
                                }
                                AssistChip(
                                    onClick = { showCreateSubNoteDialog = true },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Add,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    },
                                    label = { Text("Sub-note") }
                                )
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = uiState.showAudioBar || uiState.recordingSession != null) {
                    AudioBar(
                        recordingSession = uiState.recordingSession,
                        recordingElapsedMs = uiState.recordingElapsedMs,
                        recordings = uiState.audioRecordings,
                        selectedRecordingBlockId = uiState.selectedRecordingBlockId,
                        playbackState = uiState.playbackState,
                        jumpToStrokeEnabled = uiState.jumpToStrokeEnabled,
                        onStartRecording = requestStartAudioRecording,
                        onPauseRecording = viewModel::pauseAudioRecording,
                        onResumeRecording = viewModel::resumeAudioRecording,
                        onStopRecording = viewModel::stopAndSaveAudioRecording,
                        onSelectRecording = viewModel::selectRecording,
                        onTogglePlayPause = viewModel::toggleAudioPlayPause,
                        onSeekTo = viewModel::seekAudioTo,
                        onCycleSpeed = viewModel::cycleAudioPlaybackSpeed,
                        onToggleJumpToStroke = viewModel::toggleJumpToStrokeMode,
                        onDeleteRecording = viewModel::deleteAudioRecording
                    )
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    val isWideTablet = maxWidth >= 840.dp
                    val viewportWPx = constraints.maxWidth.toFloat()
                    val viewportHPx = constraints.maxHeight.toFloat()

                    InkPageCanvas(
                        pages = uiState.pages,
                        pageMode = note.pageMode,
                        defaultTemplate = note.defaultTemplate,
                        defaultPaperTheme = note.paperTheme,
                        amoledDarkPaper = uiState.amoledDarkPaper,
                        sourcePdfRelativePath = note.sourcePdfRelativePath,
                        invertPdfInDarkPaper = uiState.invertPdfInDarkPaper,
                        onLoadPdfPageBitmap = viewModel::loadPdfDisplayPage,
                        strokesByPage = uiState.strokesByPage,
                        blocksByPage = uiState.blocksByPage,
                        selectedBlockId = uiState.selectedBlockId,
                        activeToolMode = uiState.effectiveToolMode,
                        displayBrush = displayBrush,
                        stylusOnlyMode = uiState.stylusOnlyMode,
                        stylusButtonAction = uiState.stylusButtonAction,
                        smartLinksEnabled = uiState.smartLinksEnabled,
                        onSmartLinkError = viewModel::postStatusMessage,
                        pendingBlockTextReplacement = uiState.pendingBlockTextReplacement,
                        onConsumePendingTextReplacement = viewModel::consumeBlockTextReplacement,
                        currentNoteId = viewModel.noteId,
                        availableWikiLinkNotes = remember(uiState.allActiveNotes, viewModel.noteId) {
                            uiState.allActiveNotes.filter {
                                !it.isTrashed && !it.isLocked && !it.isFolder && it.id != viewModel.noteId
                            }
                        },
                        onOpenWikiLink = viewModel::onWikiLinkClicked,
                        onRequestSlashLinkPicker = viewModel::requestSlashLinkPicker,
                        lassoPageId = uiState.lassoPageId,
                        selectedStrokeIds = uiState.selectedStrokeIds,
                        selectionBoundsPt = uiState.selectionBoundsPt,
                        highlightedAudioStrokeIds = uiState.highlightedAudioStrokeIds,
                        tapToJumpToStrokeActive = uiState.jumpToStrokeEnabled || uiState.audioRecordings.isNotEmpty() && uiState.effectiveToolMode == ActiveToolMode.INTERACT,
                        eraserRadiusPt = uiState.eraserRadiusPt,
                        toolbarMaskPath = maskPath,
                        currentPageIndex = uiState.currentPageIndex,
                        scrollToPageRequest = scrollToPageRequest,
                        onConsumeScrollRequest = viewModel::consumeScrollToPageRequest,
                        onVisiblePagesChanged = viewModel::updateVisiblePages,
                        onViewportCenterChanged = viewModel::updateViewportCenter,
                        onStrokesFinished = viewModel::onDocumentStrokesFinished,
                        onStartEraseGesture = viewModel::startEraseGesture,
                        onEraseSegment = viewModel::onEraseSegment,
                        onFinishEraseGesture = viewModel::finishEraseGesture,
                        onLassoPolygonCompleted = viewModel::onLassoPolygonCompleted,
                        onLassoMoveCommitted = viewModel::commitLassoMove,
                        onLassoResizeCommitted = viewModel::commitLassoResize,
                        onLassoRecolor = viewModel::recolorLassoSelection,
                        onLassoDuplicate = viewModel::duplicateLassoSelection,
                        onLassoDelete = viewModel::deleteLassoSelection,
                        onClearLassoSelection = viewModel::clearLassoSelection,
                        onStylusTempToolOverride = viewModel::setStylusTempToolOverride,
                        onOpenStylusQuickPalette = viewModel::openStylusQuickPalette,
                        onTapStrokeAt = viewModel::onTapStrokeForAudioJump,
                        onSelectBlock = viewModel::selectBlock,
                        onToggleBlockEditRaw = viewModel::toggleBlockEditRaw,
                        onUpdateBlockRawContent = viewModel::updateBlockRawContent,
                        onToggleBlockTaskCheckbox = viewModel::toggleBlockTaskCheckbox,
                        onToggleBlockPlacement = viewModel::toggleBlockPlacement,
                        onBringBlockToFront = viewModel::bringBlockToFront,
                        onCropImageBlock = viewModel::openCropDialogForBlock,
                        onRotateImageBlock = viewModel::rotateImageBlock,
                        onDuplicateBlock = viewModel::duplicateBlock,
                        onDeleteBlock = viewModel::deleteBlock,
                        onCommitBlockTransform = viewModel::commitBlockTransform,
                        onMoveBlockToPage = viewModel::moveBlockToPage,
                        onOpenPageSorter = { viewModel.setShowPageSorter(true) },
                        onAddPageAtEnd = { viewModel.appendBlankPage(scrollToNewPage = true) },
                        modifier = Modifier.fillMaxSize()
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .offset { IntOffset(toolbarOffsetX.toInt(), toolbarOffsetY.toInt()) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .onGloballyPositioned { coords ->
                                overlayRect = coords.boundsInParent()
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isWideTablet && !uiState.isToolbarCollapsed) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.weight(1f, fill = false)) {
                                    brushToolbar()
                                }
                                Box(modifier = Modifier.weight(1f, fill = false)) {
                                    favoritesBar()
                                }
                            }
                        } else {
                            brushToolbar()
                            if (!uiState.isToolbarCollapsed) {
                                favoritesBar()
                            }
                        }

                        if (uiState.showBrushPopover) {
                            BrushSettingsPopover(
                                activeToolMode = uiState.effectiveToolMode,
                                activeInkTool = uiState.activeInkTool,
                                colorArgb = uiState.activeColorArgb,
                                sizePt = uiState.activeSizePt,
                                opacity = uiState.activeOpacity,
                                eraserMode = uiState.activeEraserMode,
                                eraserRadiusPt = uiState.eraserRadiusPt,
                                onSizeChange = viewModel::updateBrushSize,
                                onOpacityChange = viewModel::updateBrushOpacity,
                                onColorChange = viewModel::updateBrushColor,
                                onEraserModeChange = viewModel::setEraserMode,
                                onEraserRadiusChange = viewModel::setEraserRadius,
                                onDismiss = { viewModel.setShowBrushPopover(false) }
                            )
                        }
                    }

                    uiState.stylusQuickPaletteAnchorPx?.let { anchorPx ->
                        StylusQuickPalette(
                            anchorViewportPx = anchorPx,
                            viewportWidthPx = viewportWPx,
                            viewportHeightPx = viewportHPx,
                            activeToolMode = uiState.effectiveToolMode,
                            activeInkTool = uiState.activeInkTool,
                            activeColorArgb = uiState.activeColorArgb,
                            activeSizePt = uiState.activeSizePt,
                            presets = uiState.presets,
                            canUndo = canUndo,
                            canRedo = canRedo,
                            onSelectInkTool = viewModel::selectInkTool,
                            onSelectEraser = viewModel::selectEraserTool,
                            onSelectLasso = viewModel::selectLassoTool,
                            onSelectInteract = viewModel::selectInteractTool,
                            onSelectColor = viewModel::updateBrushColor,
                            onSelectSizePt = viewModel::updateBrushSize,
                            onApplyPreset = viewModel::applyPreset,
                            onUndo = viewModel::undo,
                            onRedo = viewModel::redo,
                            onDismiss = viewModel::dismissStylusQuickPalette
                        )
                    }
                }
            }
        }
    }

    uiState.pendingPasteResult?.let { pastePayload ->
        PasteFromAiSheet(
            normalized = pastePayload,
            onInsertInFlow = { viewModel.insertPastedAiContent(BlockPlacement.FLOW) },
            onInsertFloating = { viewModel.insertPastedAiContent(BlockPlacement.FLOATING) },
            onDismiss = viewModel::dismissPasteSheet
        )
    }

    uiState.cropTargetBlock?.let { imgBlock ->
        val relPath = imgBlock.assetRelativePath
        if (!relPath.isNullOrBlank()) {
            ImageCropDialog(
                imageFilePath = viewModel.resolveVaultFilePath(relPath),
                initialMetadata = ImageBlockMetadata.decodeOrDefault(imgBlock.metadataJson),
                onApply = { updatedMeta ->
                    viewModel.applyImageCrop(imgBlock.pageId, imgBlock.id, updatedMeta)
                },
                onDismiss = viewModel::dismissCropDialog
            )
        }
    }

    if (uiState.showPageSettingsSheet && note != null) {
        PageSettingsSheet(
            pageMode = note.pageMode,
            defaultPageSize = note.defaultPageSize,
            defaultTemplate = note.defaultTemplate,
            defaultPaperTheme = note.paperTheme,
            amoledDarkPaper = uiState.amoledDarkPaper,
            hasSourcePdf = !note.sourcePdfRelativePath.isNullOrBlank(),
            invertPdfInDarkPaper = uiState.invertPdfInDarkPaper,
            resolvedIsDarkPaper = uiState.resolvedIsDarkForActivePage(systemDark),
            shapeAutoSnapEnabled = uiState.shapeAutoSnapEnabled,
            smartLinksEnabled = uiState.smartLinksEnabled,
            stylusButtonAction = uiState.stylusButtonAction,
            activePage = uiState.activePage,
            resolvedAttributes = uiState.resolvedAttributes,
            backlinks = uiState.backlinks,
            onUpsertAttribute = viewModel::upsertCustomAttribute,
            onDeleteAttribute = viewModel::deleteCustomAttribute,
            onOpenAttributesSheet = {
                viewModel.setShowPageSettingsSheet(false)
                viewModel.setShowAttributesSheet(true)
            },
            onOpenBacklinkNote = { targetId -> viewModel.openNoteViaNavigation(targetId) },
            onTogglePageMode = viewModel::togglePageMode,
            onUpdateDefaults = viewModel::updateNoteDefaults,
            onUpdateCurrentPageOverrides = { tpl: PaperTemplate?, thm: PaperTheme? ->
                uiState.activePage?.let { active ->
                    viewModel.updatePageOverrides(active.id, tpl, thm)
                }
            },
            onToggleAmoledDarkPaper = viewModel::toggleAmoledDarkPaper,
            onToggleInvertPdfInDarkPaper = viewModel::toggleInvertPdfInDarkPaper,
            onToggleShapeAutoSnap = viewModel::toggleShapeAutoSnap,
            onToggleSmartLinks = viewModel::toggleSmartLinks,
            onSelectStylusButtonAction = viewModel::selectStylusButtonAction,
            onDismiss = { viewModel.setShowPageSettingsSheet(false) }
        )
    }

    if (uiState.showExportPdfDialog && note != null) {
        ExportPdfDialog(
            noteTitle = uiState.editableTitle.ifBlank { note.title },
            totalPages = uiState.pages.size,
            currentPageIndex = uiState.currentPageIndex,
            pageIsPdfList = uiState.pages.map { it.backgroundPdfPageIndex != null },
            defaultDarkPaper = uiState.resolvedIsDarkForActivePage(systemDark),
            exportProgress = uiState.exportProgress,
            onStartSaveSaf = { options, sanitizedName ->
                pendingSafOptions = options
                viewModel.markExternalActivityTransition()
                createPdfLauncher.launch(sanitizedName)
            },
            onStartShare = { options, _ ->
                viewModel.markExternalActivityTransition()
                viewModel.exportForShare(options) { intent ->
                    runCatching { context.startActivity(intent) }
                }
            },
            onCancelExport = viewModel::cancelPdfExport,
            onDismiss = { viewModel.setShowExportPdfDialog(false) }
        )
    }

    uiState.pendingSlashLinkRequest?.let {
        val unlockedLinkNotes = remember(uiState.allActiveNotes, viewModel.noteId) {
            uiState.allActiveNotes.filter {
                !it.isTrashed && !it.isLocked && !it.isFolder && it.id != viewModel.noteId
            }
        }
        SlashNotePickerDialog(
            currentNoteId = viewModel.noteId,
            availableNotes = unlockedLinkNotes,
            onSelectTitle = viewModel::completeSlashLinkSelection,
            onDismiss = viewModel::dismissSlashLinkPicker
        )
    }

    uiState.pendingMissingWikiLinkTitle?.let { missingTitle ->
        AlertDialog(
            onDismissRequest = viewModel::dismissMissingWikiLinkDialog,
            title = { Text("Create linked note?") },
            text = {
                Text("\"$missingTitle\" does not exist yet. Would you like to create and open it now?")
            },
            confirmButton = {
                TextButton(onClick = viewModel::confirmCreateAndOpenMissingWikiLink) {
                    Text("Create & Open")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissMissingWikiLinkDialog) {
                    Text("Cancel")
                }
            }
        )
    }

    if (uiState.showAttributesSheet && note != null) {
        AttributesBacklinksSheet(
            noteId = note.id,
            resolvedAttributes = uiState.resolvedAttributes,
            backlinks = uiState.backlinks,
            noteBranches = uiState.noteBranches,
            breadcrumbPaths = uiState.breadcrumbPaths,
            allActiveNotes = uiState.allActiveNotes,
            effectiveVersioningLimit = uiState.effectiveVersioningLimit,
            onUpsertLabel = viewModel::upsertLabelAttribute,
            onAddRelation = viewModel::addRelationAttribute,
            onToggleInheritable = viewModel::setAttributeInheritable,
            onDeleteAttribute = viewModel::deleteCustomAttribute,
            onRequestCloneNote = {
                viewModel.setShowAttributesSheet(false)
                viewModel.setShowCloneNoteDialog(true)
            },
            onRemoveBranch = viewModel::removeBranchFromCurrentNote,
            onOpenNote = { targetId, targetBranchId ->
                viewModel.openNoteViaNavigation(targetId, targetBranchId)
            },
            onDismiss = { viewModel.setShowAttributesSheet(false) }
        )
    }

    if (uiState.showCloneNoteDialog && note != null) {
        BranchTargetPickerDialog(
            title = "Clone \"${uiState.editableTitle.ifBlank { note.title }}\" To...",
            sourceNoteId = note.id,
            allNotes = uiState.allActiveNotes,
            allBranches = uiState.allActiveBranches,
            allowRootSelection = true,
            allowPrefixInput = true,
            onSelectTarget = { targetParentId, prefix ->
                viewModel.cloneCurrentNoteTo(targetParentId, prefix)
            },
            onDismiss = { viewModel.setShowCloneNoteDialog(false) }
        )
    }

    if (uiState.showRevisionHistoryDialog) {
        RevisionHistoryDialog(
            revisions = uiState.revisions,
            onRestore = viewModel::restoreRevision,
            onDismiss = { viewModel.setShowRevisionHistoryDialog(false) }
        )
    }

    if (showCreateSubNoteDialog) {
        var subTitle by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateSubNoteDialog = false },
            title = { Text("New Sub-Note") },
            text = {
                OutlinedTextField(
                    value = subTitle,
                    onValueChange = { subTitle = it },
                    label = { Text("Sub-note title") },
                    placeholder = { Text("Lecture 1") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCreateSubNoteDialog = false
                        viewModel.createChildSubNote(subTitle)
                    }
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateSubNoteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
