package com.notebringer.app.ui.editor.canvas

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke as ComposeStrokeStyle
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.graphics.withSave
import androidx.ink.authoring.compose.InProgressStrokes
import androidx.ink.brush.Brush
import androidx.ink.brush.TextureBitmapStore
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import androidx.compose.ui.graphics.toArgb
import com.notebringer.app.data.ink.ActiveToolMode
import com.notebringer.app.data.ink.Bounds2D
import com.notebringer.app.data.ink.InkBrushFactory
import com.notebringer.app.data.ink.PersistedStroke
import com.notebringer.app.data.ink.Point2D
import com.notebringer.app.data.ink.StylusButtonAction
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.markdown.ActiveSlashQuery
import com.notebringer.app.data.markdown.AiClipboardNormalizer
import com.notebringer.app.data.pdf.PdfBackgroundRenderer
import com.notebringer.app.ui.editor.PendingBlockTextReplacement
import com.notebringer.app.ui.editor.blocks.RichContentBlockOverlay
import com.notebringer.app.ui.editor.viewport.ViewportTransform
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun InkPageCanvas(
    pages: List<PageEntity>,
    pageMode: PageMode,
    defaultTemplate: PaperTemplate,
    defaultPaperTheme: PaperTheme,
    amoledDarkPaper: Boolean,
    sourcePdfRelativePath: String? = null,
    invertPdfInDarkPaper: Boolean = false,
    onLoadPdfPageBitmap: (suspend (pdfPageIndex: Int, longestEdgePx: Int) -> Bitmap?)? = null,
    strokesByPage: Map<String, List<PersistedStroke>>,
    blocksByPage: Map<String, List<ContentBlockEntity>>,
    selectedBlockId: String?,
    activeToolMode: ActiveToolMode,
    displayBrush: Brush?,
    stylusOnlyMode: Boolean,
    stylusButtonAction: StylusButtonAction = StylusButtonAction.HOLD_TO_ERASE,
    smartLinksEnabled: Boolean = true,
    onSmartLinkError: (String) -> Unit = {},
    pendingBlockTextReplacement: PendingBlockTextReplacement? = null,
    onConsumePendingTextReplacement: (String) -> Unit = {},
    currentNoteId: String = "",
    availableWikiLinkNotes: List<NoteEntity> = emptyList(),
    onOpenWikiLink: (String) -> Unit = {},
    onRequestSlashLinkPicker: (pageId: String, blockId: String, query: ActiveSlashQuery) -> Unit = { _, _, _ -> },
    lassoPageId: String? = null,
    selectedStrokeIds: Set<String> = emptySet(),
    selectionBoundsPt: Bounds2D? = null,
    highlightedAudioStrokeIds: Set<String> = emptySet(),
    tapToJumpToStrokeActive: Boolean = false,
    eraserRadiusPt: Float,
    toolbarMaskPath: Path? = null,
    currentPageIndex: Int,
    scrollToPageRequest: Int?,
    onConsumeScrollRequest: () -> Unit,
    onVisiblePagesChanged: (firstVisibleIndex: Int, lastVisibleIndex: Int) -> Unit,
    onViewportCenterChanged: (pageId: String, pageCenterPt: Offset) -> Unit = { _, _ -> },
    onStrokesFinished: (List<Stroke>, DocumentLayoutSnapshot) -> Unit,
    onStartEraseGesture: () -> Unit,
    onEraseSegment: (pageId: String, startPagePt: Offset, endPagePt: Offset) -> Unit,
    onFinishEraseGesture: () -> Unit,
    onLassoPolygonCompleted: (pageId: String, polygonPt: List<Point2D>) -> Unit = { _, _ -> },
    onLassoMoveCommitted: (dxPt: Float, dyPt: Float) -> Unit = { _, _ -> },
    onLassoResizeCommitted: (beforeBounds: Bounds2D, afterBounds: Bounds2D) -> Unit = { _, _ -> },
    onLassoRecolor: (Int) -> Unit = {},
    onLassoDuplicate: () -> Unit = {},
    onLassoDelete: () -> Unit = {},
    onClearLassoSelection: () -> Unit = {},
    onStylusTempToolOverride: (ActiveToolMode?) -> Unit = {},
    onOpenStylusQuickPalette: (Offset) -> Unit = {},
    onTapStrokeAt: (pageId: String, pointPt: Offset) -> Unit = { _, _ -> },
    onSelectBlock: (String?) -> Unit,
    onToggleBlockEditRaw: (pageId: String, blockId: String) -> Unit,
    onUpdateBlockRawContent: (pageId: String, blockId: String, newRaw: String) -> Unit,
    onToggleBlockTaskCheckbox: (pageId: String, blockId: String, sourceLineIndex: Int) -> Unit,
    onToggleBlockPlacement: (pageId: String, blockId: String) -> Unit,
    onBringBlockToFront: (pageId: String, blockId: String) -> Unit,
    onCropImageBlock: (pageId: String, blockId: String) -> Unit = { _, _ -> },
    onRotateImageBlock: (pageId: String, blockId: String) -> Unit = { _, _ -> },
    onDuplicateBlock: (pageId: String, blockId: String) -> Unit,
    onDeleteBlock: (pageId: String, blockId: String) -> Unit,
    onCommitBlockTransform: (pageId: String, blockId: String, targetPageId: String, xPt: Float, yPt: Float, widthPt: Float, heightPt: Float) -> Unit,
    onMoveBlockToPage: (pageId: String, blockId: String, targetPageId: String) -> Unit = { _, _, _ -> },
    onOpenPageSorter: () -> Unit,
    onAddPageAtEnd: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val horizontalPaddingPx = with(density) { 12.dp.toPx() }
    val pageGapPx = with(density) { 18.dp.toPx() }
    val systemDark = isSystemInDarkTheme()

    var userZoom by rememberSaveable { mutableFloatStateOf(1.0f) }
    var panXPx by rememberSaveable { mutableFloatStateOf(0f) }
    var scrollYPt by rememberSaveable { mutableFloatStateOf(0f) }

    var wetInkTemporarilyBlocked by remember { mutableStateOf(false) }
    var touchInteractingWithBlock by remember { mutableStateOf(false) }
    var eraserCursorViewportPx by remember { mutableStateOf<Offset?>(null) }

    var activeLassoPolygonViewportPx by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var lassoDragOffsetPt by remember { mutableStateOf(Offset.Zero) }
    var lassoPreviewResizeBoundsPt by remember { mutableStateOf<Bounds2D?>(null) }
    var stylusSideButtonDown by remember { mutableStateOf(false) }
    var rawStylusButtonDown by remember { mutableStateOf(false) }
    var overlayOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var lassoActionBarBoundsRoot by remember { mutableStateOf<Rect?>(null) }
    var canvasWindowTopLeft by remember { mutableStateOf(Offset.Zero) }
    var canvasWindowSize by remember { mutableStateOf(IntSize.Zero) }

    val hostActivity = LocalContext.current as? android.app.Activity

    val audioHighlightColorArgb = MaterialTheme.colorScheme.primary.toArgb()
    val lassoHandleHitRadiusPx = with(density) { 24.dp.toPx() }
    val tapSlopPx = with(density) { 10.dp.toPx() }

    // Tracks root-space bounds of rendered blocks for stylus-only finger hit-testing
    val blockRootBounds = remember { mutableMapOf<String, Rect>() }

    val canvasStrokeRenderer = remember {
        CanvasStrokeRenderer.create(TextureBitmapStore { null })
    }

    val pdfPageBitmaps = remember(sourcePdfRelativePath) { mutableStateMapOf<Int, Bitmap>() }
    val pdfPageBuckets = remember(sourcePdfRelativePath) { mutableStateMapOf<Int, Int>() }

    val adaptedStrokeCache = remember {
        object : LinkedHashMap<Pair<String, Boolean>, Stroke>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Boolean>, Stroke>?): Boolean =
                size > 2048
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(
                if (pageMode == PageMode.PAGED) {
                    MaterialTheme.colorScheme.surfaceContainerLowest
                } else {
                    Color(
                        PaperTemplateRenderer.resolvePalette(
                            theme = defaultPaperTheme,
                            systemInDarkTheme = systemDark,
                            amoledDarkPaper = amoledDarkPaper
                        ).backgroundColorArgb
                    )
                }
            )
            .clipToBounds()
    ) {
        val viewportWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val viewportHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        val approxRefWidthPt = (pages.maxOfOrNull { it.widthPt } ?: 595.28f).coerceAtLeast(1f)
        val fitScale = ((viewportWidthPx - 2f * horizontalPaddingPx).coerceAtLeast(1f)) / approxRefWidthPt
        val effectiveScale = fitScale * userZoom

        val layout = remember(
            pages,
            pageMode,
            viewportWidthPx,
            horizontalPaddingPx,
            pageGapPx,
            userZoom,
            panXPx,
            scrollYPt
        ) {
            val scrollPx = scrollYPt * effectiveScale
            InkCanvasGeometry.computeLayout(
                pages = pages,
                pageMode = pageMode,
                viewportWidthPx = viewportWidthPx,
                horizontalPaddingPx = horizontalPaddingPx,
                pageGapPx = pageGapPx,
                userZoom = userZoom,
                panXPx = panXPx,
                scrollYPx = scrollPx
            )
        }

        val maxScrollYPt = remember(layout, viewportHeightPx) {
            InkCanvasGeometry.computePanAndScrollBounds(
                pages = pages,
                pageMode = pageMode,
                viewportWidthPx = viewportWidthPx,
                viewportHeightPx = viewportHeightPx,
                horizontalPaddingPx = horizontalPaddingPx,
                pageGapPx = pageGapPx,
                scalePxPerPt = layout.effectiveScalePxPerPt
            ).maxScrollYPt
        }

        LaunchedEffect(pages.size, pageMode, viewportWidthPx, viewportHeightPx) {
            val bounds = InkCanvasGeometry.computePanAndScrollBounds(
                pages = pages,
                pageMode = pageMode,
                viewportWidthPx = viewportWidthPx,
                viewportHeightPx = viewportHeightPx,
                horizontalPaddingPx = horizontalPaddingPx,
                pageGapPx = pageGapPx,
                scalePxPerPt = effectiveScale
            )
            panXPx = panXPx.coerceIn(-bounds.maxPanXPx, bounds.maxPanXPx)
            scrollYPt = scrollYPt.coerceIn(0f, bounds.maxScrollYPt)
        }

        LaunchedEffect(
            layout.pages.size,
            layout.docOriginXPx,
            layout.docOriginYPx,
            layout.effectiveScalePxPerPt,
            viewportWidthPx,
            viewportHeightPx
        ) {
            val centerOverlay = Offset(viewportWidthPx * 0.5f, viewportHeightPx * 0.5f)
            val centerMetric = InkCanvasGeometry.findPageMetricForScreenPoint(layout, centerOverlay)
            if (centerMetric != null) {
                val centerPt = InkCanvasGeometry.overlayPxToPagePt(centerOverlay, centerMetric, layout)
                onViewportCenterChanged(centerMetric.page.id, centerPt)
            }
        }

        LaunchedEffect(scrollToPageRequest, layout.pages.size) {
            val targetIndex = scrollToPageRequest ?: return@LaunchedEffect
            val targetMetric = layout.pages.getOrNull(targetIndex)
            if (targetMetric != null) {
                val targetYPx = (targetMetric.originYPx + scrollYPt * layout.effectiveScalePxPerPt) -
                    (if (pageMode == PageMode.PAGED) pageGapPx * 0.5f else 0f)
                scrollYPt = (targetYPx / layout.effectiveScalePxPerPt).coerceIn(0f, maxScrollYPt)
                onConsumeScrollRequest()
            }
        }

        val visibleMetrics = remember(layout, viewportHeightPx) {
            layout.pages.filter { metric ->
                metric.bottomPx >= -viewportHeightPx * 0.5f &&
                    metric.originYPx <= viewportHeightPx * 1.5f
            }
        }

        val strictlyVisibleIndices = remember(layout, viewportHeightPx) {
            val onScreen = layout.pages.filter { metric ->
                metric.bottomPx > 0f && metric.originYPx < viewportHeightPx
            }
            if (onScreen.isEmpty()) {
                0 to (layout.pages.size - 1).coerceAtLeast(0)
            } else {
                onScreen.first().index to onScreen.last().index
            }
        }

        LaunchedEffect(strictlyVisibleIndices) {
            onVisiblePagesChanged(strictlyVisibleIndices.first, strictlyVisibleIndices.second)
        }

        val requestedPdfTiles = if (sourcePdfRelativePath != null && onLoadPdfPageBitmap != null) {
            visibleMetrics.mapNotNull { metric ->
                val pdfIdx = metric.page.backgroundPdfPageIndex ?: return@mapNotNull null
                val bucket = PdfBackgroundRenderer.bucketLongestEdgePx(
                    maxOf(metric.widthPx, metric.heightPx).roundToInt()
                )
                pdfIdx to bucket
            }
        } else {
            emptyList()
        }

        LaunchedEffect(sourcePdfRelativePath, requestedPdfTiles, onLoadPdfPageBitmap) {
            val loader = onLoadPdfPageBitmap ?: return@LaunchedEffect
            if (sourcePdfRelativePath.isNullOrBlank()) return@LaunchedEffect
            requestedPdfTiles.forEach { (pdfIdx, bucket) ->
                val existing = pdfPageBitmaps[pdfIdx]
                val loadedBucket = pdfPageBuckets[pdfIdx]
                if (existing == null || existing.isRecycled || loadedBucket != bucket) {
                    launch {
                        val rendered = loader(pdfIdx, bucket)
                        if (rendered != null && !rendered.isRecycled) {
                            pdfPageBitmaps[pdfIdx] = rendered
                            pdfPageBuckets[pdfIdx] = bucket
                        }
                    }
                }
            }
        }

        val latestLayout by rememberUpdatedState(layout)
        val latestStylusOnly by rememberUpdatedState(stylusOnlyMode)
        val latestToolMode by rememberUpdatedState(activeToolMode)
        val latestBrush by rememberUpdatedState(displayBrush)
        val latestOnStartErase by rememberUpdatedState(onStartEraseGesture)
        val latestOnEraseSegment by rememberUpdatedState(onEraseSegment)
        val latestOnFinishErase by rememberUpdatedState(onFinishEraseGesture)
        val latestOnStrokesFinished by rememberUpdatedState(onStrokesFinished)
        val latestOnSelectBlock by rememberUpdatedState(onSelectBlock)
        val latestStylusButtonAction by rememberUpdatedState(stylusButtonAction)
        val latestLassoPageId by rememberUpdatedState(lassoPageId)
        val latestSelectedStrokeIds by rememberUpdatedState(selectedStrokeIds)
        val latestSelectionBoundsPt by rememberUpdatedState(selectionBoundsPt)
        val latestTapJumpAudio by rememberUpdatedState(tapToJumpToStrokeActive)
        val latestOnLassoPolygon by rememberUpdatedState(onLassoPolygonCompleted)
        val latestOnLassoMove by rememberUpdatedState(onLassoMoveCommitted)
        val latestOnLassoResize by rememberUpdatedState(onLassoResizeCommitted)
        val latestOnClearLasso by rememberUpdatedState(onClearLassoSelection)
        val latestOnStylusTempOverride by rememberUpdatedState(onStylusTempToolOverride)
        val latestOnQuickPalette by rememberUpdatedState(onOpenStylusQuickPalette)
        val latestOnTapStroke by rememberUpdatedState(onTapStrokeAt)

        fun handleStylusSideButtonEdge(isStylusPresent: Boolean, isButtonPressed: Boolean, anchorPos: Offset?) {
            if (!isStylusPresent && !stylusSideButtonDown) return
            val nextDown = isStylusPresent && isButtonPressed
            if (nextDown && !stylusSideButtonDown) {
                stylusSideButtonDown = true
                when (latestStylusButtonAction) {
                    StylusButtonAction.HOLD_TO_ERASE -> latestOnStylusTempOverride(ActiveToolMode.ERASER)
                    StylusButtonAction.LASSO_SELECT -> latestOnStylusTempOverride(ActiveToolMode.LASSO)
                    StylusButtonAction.FLOATING_PALETTE -> {
                        if (anchorPos != null) latestOnQuickPalette(anchorPos)
                    }
                }
            } else if (!nextDown && stylusSideButtonDown) {
                stylusSideButtonDown = false
                if (latestStylusButtonAction == StylusButtonAction.HOLD_TO_ERASE ||
                    latestStylusButtonAction == StylusButtonAction.LASSO_SELECT
                ) {
                    latestOnStylusTempOverride(null)
                }
            }
        }

        // Passive Window.Callback observer inspects raw MotionEvent.BUTTON_STYLUS_PRIMARY during
        // both hover and contact across S Pen and USI firmware without intercepting InProgressStrokes.
        DisposableEffect(hostActivity) {
            val window = hostActivity?.window
            val original = window?.callback
            if (window == null || original == null) {
                onDispose {}
            } else {
                val proxy = object : android.view.Window.Callback by original {
                    private fun inspectMotionEvent(ev: android.view.MotionEvent?) {
                        if (ev == null || ev.pointerCount <= 0) return
                        val tool = ev.getToolType(0)
                        val isStylus = tool == android.view.MotionEvent.TOOL_TYPE_STYLUS ||
                            tool == android.view.MotionEvent.TOOL_TYPE_ERASER
                        if (!isStylus) return
                        val btnPrimary = (ev.buttonState and android.view.MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
                        rawStylusButtonDown = btnPrimary
                        val localX = ev.x - canvasWindowTopLeft.x
                        val localY = ev.y - canvasWindowTopLeft.y
                        val inside = localX in 0f..canvasWindowSize.width.toFloat() &&
                            localY in 0f..canvasWindowSize.height.toFloat()
                        if (inside || !btnPrimary) {
                            handleStylusSideButtonEdge(
                                isStylusPresent = true,
                                isButtonPressed = btnPrimary,
                                anchorPos = Offset(
                                    localX.coerceIn(0f, canvasWindowSize.width.toFloat().coerceAtLeast(1f)),
                                    localY.coerceIn(0f, canvasWindowSize.height.toFloat().coerceAtLeast(1f))
                                )
                            )
                        }
                    }

                    override fun dispatchTouchEvent(event: android.view.MotionEvent?): Boolean {
                        inspectMotionEvent(event)
                        return original.dispatchTouchEvent(event)
                    }

                    override fun dispatchGenericMotionEvent(event: android.view.MotionEvent?): Boolean {
                        inspectMotionEvent(event)
                        return original.dispatchGenericMotionEvent(event)
                    }
                }
                window.callback = proxy
                onDispose {
                    if (window.callback === proxy) {
                        window.callback = original
                    }
                }
            }
        }

        val isAnyBlockEditing = blocksByPage.values.any { list ->
            list.any { block ->
                block.isEditingRaw || (block.id == selectedBlockId && block.type == ContentBlockType.TEXT_BOX)
            }
        }
        val latestIsAnyBlockEditing by rememberUpdatedState(isAnyBlockEditing)
        val latestPages by rememberUpdatedState(pages)
        val latestPageMode by rememberUpdatedState(pageMode)

        val blocksTakePriority = (activeToolMode == ActiveToolMode.INTERACT) ||
            isAnyBlockEditing ||
            (stylusOnlyMode && touchInteractingWithBlock)
        val allowWetInk = activeToolMode == ActiveToolMode.BRUSH &&
            !wetInkTemporarilyBlocked &&
            !blocksTakePriority
        val latestAllowWetInk by rememberUpdatedState(allowWetInk)

        val pointerToDocMatrix = remember(
            layout.docOriginXPx,
            layout.docOriginYPx,
            layout.effectiveScalePxPerPt
        ) {
            ViewportTransform.buildComposeOverlayToDocMatrix(
                docOriginXPx = layout.docOriginXPx,
                docOriginYPx = layout.docOriginYPx,
                scalePxPerPt = layout.effectiveScalePxPerPt
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    overlayOriginInRoot = coords.boundsInRoot().topLeft
                    canvasWindowTopLeft = coords.boundsInWindow().topLeft
                    canvasWindowSize = coords.size
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val firstEvent = awaitPointerEvent(PointerEventPass.Initial)

                        // Stylus hover/enter immediately exits finger-block mode and updates side-button state
                        val anyStylusPointer = firstEvent.changes.any { it.type == PointerType.Stylus }
                        if (anyStylusPointer && touchInteractingWithBlock) {
                            touchInteractingWithBlock = false
                        }
                        handleStylusSideButtonEdge(
                            isStylusPresent = anyStylusPointer,
                            isButtonPressed = rawStylusButtonDown || firstEvent.buttons.isSecondaryPressed,
                            anchorPos = firstEvent.changes.firstOrNull { it.type == PointerType.Stylus }?.position
                        )

                        if (firstEvent.type != PointerEventType.Press) {
                            return@awaitEachGesture
                        }

                        val firstChanges = firstEvent.changes.filter { it.pressed }
                        if (firstChanges.isEmpty()) return@awaitEachGesture

                        val firstPointer = firstChanges.first()
                        if (firstPointer.type == PointerType.Stylus) {
                            touchInteractingWithBlock = false
                            wetInkTemporarilyBlocked = false
                        }

                        val tapInRoot = firstPointer.position + overlayOriginInRoot
                        // Leave taps on the floating lasso controls to their own clickable nodes.
                        if (lassoActionBarBoundsRoot?.contains(tapInRoot) == true) {
                            return@awaitEachGesture
                        }
                        val hitBlockEntry = if (firstChanges.size == 1) {
                            blockRootBounds.entries.firstOrNull { (_, rect) ->
                                rect.contains(tapInRoot)
                            }
                        } else null

                        // In Stylus-Only Mode, a finger touching inside a block enables direct interaction
                        if (latestStylusOnly &&
                            firstChanges.size == 1 &&
                            firstPointer.type == PointerType.Touch &&
                            hitBlockEntry != null &&
                            latestToolMode != ActiveToolMode.INTERACT &&
                            !latestIsAnyBlockEditing
                        ) {
                            touchInteractingWithBlock = true
                            latestOnSelectBlock(hitBlockEntry.key)
                            return@awaitEachGesture
                        }

                        // Bypass canvas interceptors when in INTERACT mode, editing a text/markdown block,
                        // or interacting with a block via touch in Stylus-Only mode. Wait on Final pass
                        // so TextField / buttons / handles receive and consume events unimpeded.
                        if (firstChanges.size == 1 &&
                            (latestToolMode == ActiveToolMode.INTERACT ||
                                latestIsAnyBlockEditing ||
                                (latestStylusOnly && touchInteractingWithBlock && firstPointer.type == PointerType.Touch))
                        ) {
                            val finalPress = awaitPointerEvent(PointerEventPass.Final)
                            val childConsumed = finalPress.changes.any { it.isConsumed }
                            if (childConsumed || hitBlockEntry != null) {
                                return@awaitEachGesture
                            }
                            if (latestStylusOnly && firstPointer.type == PointerType.Touch) {
                                touchInteractingWithBlock = false
                            }
                        }

                        // Check Lasso transform hits when selection is active
                        val curLassoPageId = latestLassoPageId
                        val curSelBounds = latestSelectionBoundsPt
                        val selMetric = curLassoPageId?.let { pid ->
                            latestLayout.pages.firstOrNull { it.page.id == pid }
                        }
                        var hitLassoCorner: LassoResizeCorner? = null
                        var hitInsideLassoBounds = false

                        if (firstChanges.size == 1 &&
                            curSelBounds != null &&
                            selMetric != null &&
                            latestSelectedStrokeIds.isNotEmpty()
                        ) {
                            hitLassoCorner = LassoHitTester.hitCornerHandle(
                                tapViewportPx = firstPointer.position,
                                metric = selMetric,
                                boundsPt = curSelBounds,
                                scalePxPerPt = latestLayout.effectiveScalePxPerPt,
                                hitRadiusPx = lassoHandleHitRadiusPx
                            )
                            val tapPageOffset = InkCanvasGeometry.overlayPxToPagePt(
                                overlayPx = firstPointer.position,
                                metric = selMetric,
                                layout = latestLayout
                            )
                            val tapLocalPt = Point2D(tapPageOffset.x, tapPageOffset.y)
                            hitInsideLassoBounds = hitLassoCorner == null &&
                                LassoHitTester.isInsideBounds(tapLocalPt, curSelBounds)

                            // Tapping outside an active Lasso selection clears it immediately unless starting another tool directly
                            if (!hitInsideLassoBounds && hitLassoCorner == null && latestToolMode != ActiveToolMode.LASSO) {
                                latestOnClearLasso()
                            }
                        }

                        val sideBtnEraser = firstPointer.type == PointerType.Stylus &&
                            (rawStylusButtonDown || firstEvent.buttons.isSecondaryPressed) &&
                            latestStylusButtonAction == StylusButtonAction.HOLD_TO_ERASE
                        val sideBtnLasso = firstPointer.type == PointerType.Stylus &&
                            (rawStylusButtonDown || firstEvent.buttons.isSecondaryPressed) &&
                            latestStylusButtonAction == StylusButtonAction.LASSO_SELECT

                        var activeMode = when {
                            firstChanges.size >= 2 -> GestureClassification.PAN_ZOOM
                            hitLassoCorner != null -> GestureClassification.LASSO_RESIZE
                            hitInsideLassoBounds -> GestureClassification.LASSO_MOVE
                            firstPointer.type == PointerType.Eraser ||
                                sideBtnEraser ||
                                latestToolMode == ActiveToolMode.ERASER -> GestureClassification.ERASE
                            (sideBtnLasso || latestToolMode == ActiveToolMode.LASSO) &&
                                (!latestStylusOnly || firstPointer.type == PointerType.Stylus) ->
                                GestureClassification.LASSO_DRAW
                            latestIsAnyBlockEditing -> GestureClassification.PAN_ONLY
                            latestStylusOnly && firstPointer.type == PointerType.Touch ->
                                GestureClassification.PAN_ONLY
                            latestToolMode == ActiveToolMode.INTERACT -> GestureClassification.PAN_ONLY
                            else -> GestureClassification.INK_DRAW
                        }

                        if (activeMode != GestureClassification.INK_DRAW) {
                            wetInkTemporarilyBlocked = true
                            firstChanges.forEach { it.consume() }
                        }

                        val initialPressPos = firstPointer.position
                        var maxTravelSq = 0f
                        var lassoDrawMetric: PageLayoutMetric? = null
                        var lastEraseViewportPx: Offset? = null

                        when (activeMode) {
                            GestureClassification.ERASE -> {
                                val pt = firstPointer.position
                                latestOnStartErase()
                                lastEraseViewportPx = pt
                                eraserCursorViewportPx = pt
                                dispatchEraseSegment(
                                    layout = latestLayout,
                                    startScreenPx = pt,
                                    endScreenPx = pt,
                                    onEraseSegment = latestOnEraseSegment
                                )
                            }
                            GestureClassification.LASSO_DRAW -> {
                                lassoDrawMetric = InkCanvasGeometry.findPageMetricForScreenPoint(latestLayout, firstPointer.position)
                                if (lassoDrawMetric != null) {
                                    activeLassoPolygonViewportPx = listOf(firstPointer.position)
                                } else {
                                    activeMode = GestureClassification.PAN_ONLY
                                }
                            }
                            GestureClassification.LASSO_MOVE -> {
                                lassoDragOffsetPt = Offset.Zero
                            }
                            GestureClassification.LASSO_RESIZE -> {
                                lassoPreviewResizeBoundsPt = curSelBounds
                            }
                            else -> Unit
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val stylusPresentNow = event.changes.any { it.type == PointerType.Stylus }
                                handleStylusSideButtonEdge(
                                    isStylusPresent = stylusPresentNow,
                                    isButtonPressed = rawStylusButtonDown || event.buttons.isSecondaryPressed,
                                    anchorPos = event.changes.firstOrNull { it.type == PointerType.Stylus }?.position
                                )

                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break

                                if (pressed.size >= 2 && activeMode != GestureClassification.PAN_ZOOM) {
                                    if (activeMode == GestureClassification.ERASE) {
                                        latestOnFinishErase()
                                        eraserCursorViewportPx = null
                                    }
                                    activeLassoPolygonViewportPx = emptyList()
                                    lassoDragOffsetPt = Offset.Zero
                                    lassoPreviewResizeBoundsPt = null
                                    activeMode = GestureClassification.PAN_ZOOM
                                    wetInkTemporarilyBlocked = true
                                }

                                val ch = pressed.first()
                                val travelDx = ch.position.x - initialPressPos.x
                                val travelDy = ch.position.y - initialPressPos.y
                                maxTravelSq = maxOf(maxTravelSq, travelDx * travelDx + travelDy * travelDy)

                                when (activeMode) {
                                    GestureClassification.PAN_ZOOM -> {
                                        val zoomDelta = event.calculateZoom()
                                        val panDelta = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = false)
                                        val transformed = InkCanvasGeometry.transformPinchViewport(
                                            pages = latestPages,
                                            pageMode = latestPageMode,
                                            viewportWidthPx = viewportWidthPx,
                                            viewportHeightPx = viewportHeightPx,
                                            horizontalPaddingPx = horizontalPaddingPx,
                                            pageGapPx = pageGapPx,
                                            prevZoom = userZoom,
                                            prevPanXPx = panXPx,
                                            prevScrollYPt = scrollYPt,
                                            zoomDelta = zoomDelta,
                                            panDeltaPx = panDelta,
                                            centroidPx = centroid
                                        )
                                        userZoom = transformed.nextZoom
                                        panXPx = transformed.nextPanXPx
                                        scrollYPt = transformed.nextScrollYPt

                                        pressed.forEach { it.consume() }
                                    }
                                    GestureClassification.PAN_ONLY -> {
                                        val delta = ch.position - ch.previousPosition
                                        val scale = latestLayout.effectiveScalePxPerPt.coerceAtLeast(1e-4f)
                                        val bounds = InkCanvasGeometry.computePanAndScrollBounds(
                                            pages = latestPages,
                                            pageMode = latestPageMode,
                                            viewportWidthPx = viewportWidthPx,
                                            viewportHeightPx = viewportHeightPx,
                                            horizontalPaddingPx = horizontalPaddingPx,
                                            pageGapPx = pageGapPx,
                                            scalePxPerPt = scale
                                        )
                                        scrollYPt = (scrollYPt - delta.y / scale)
                                            .coerceIn(0f, bounds.maxScrollYPt)
                                        panXPx = (panXPx + delta.x)
                                            .coerceIn(-bounds.maxPanXPx, bounds.maxPanXPx)
                                        pressed.forEach { it.consume() }
                                    }
                                    GestureClassification.ERASE -> {
                                        val curr = ch.position
                                        val prev = lastEraseViewportPx ?: ch.previousPosition
                                        eraserCursorViewportPx = curr
                                        dispatchEraseSegment(
                                            layout = latestLayout,
                                            startScreenPx = prev,
                                            endScreenPx = curr,
                                            onEraseSegment = latestOnEraseSegment
                                        )
                                        lastEraseViewportPx = curr
                                        pressed.forEach { it.consume() }
                                    }
                                    GestureClassification.LASSO_DRAW -> {
                                        val prevPt = activeLassoPolygonViewportPx.lastOrNull()
                                        if (prevPt == null ||
                                            kotlin.math.hypot(ch.position.x - prevPt.x, ch.position.y - prevPt.y) >= 6f
                                        ) {
                                            activeLassoPolygonViewportPx = activeLassoPolygonViewportPx + ch.position
                                        }
                                        pressed.forEach { it.consume() }
                                    }
                                    GestureClassification.LASSO_MOVE -> {
                                        val delta = ch.position - ch.previousPosition
                                        val scale = latestLayout.effectiveScalePxPerPt.coerceAtLeast(1e-4f)
                                        lassoDragOffsetPt = Offset(
                                            x = lassoDragOffsetPt.x + delta.x / scale,
                                            y = lassoDragOffsetPt.y + delta.y / scale
                                        )
                                        pressed.forEach { it.consume() }
                                    }
                                    GestureClassification.LASSO_RESIZE -> {
                                        val orig = curSelBounds
                                        val metric = selMetric
                                        val corner = hitLassoCorner
                                        if (orig != null && metric != null && corner != null) {
                                            lassoPreviewResizeBoundsPt = computeResizedLassoBounds(
                                                orig = orig,
                                                corner = corner,
                                                pointerScreenPx = ch.position,
                                                metric = metric,
                                                layout = latestLayout
                                            )
                                        }
                                        pressed.forEach { it.consume() }
                                    }
                                    GestureClassification.INK_DRAW -> {
                                        // Unconsumed so InProgressStrokes handles low-latency wet ink
                                    }
                                }
                            }
                        } finally {
                            when (activeMode) {
                                GestureClassification.ERASE -> {
                                    latestOnFinishErase()
                                    eraserCursorViewportPx = null
                                }
                                GestureClassification.LASSO_DRAW -> {
                                    val poly = activeLassoPolygonViewportPx
                                    val metric = lassoDrawMetric
                                    activeLassoPolygonViewportPx = emptyList()
                                    if (maxTravelSq <= tapSlopPx * tapSlopPx) {
                                        latestOnClearLasso()
                                    } else if (poly.size >= 3 && metric != null) {
                                        val polyPt = poly.map { pt ->
                                            val pagePt = InkCanvasGeometry.overlayPxToPagePt(pt, metric, latestLayout)
                                            Point2D(pagePt.x, pagePt.y)
                                        }
                                        latestOnLassoPolygon(metric.page.id, polyPt)
                                    }
                                }
                                GestureClassification.LASSO_MOVE -> {
                                    val deltaPt = lassoDragOffsetPt
                                    lassoDragOffsetPt = Offset.Zero
                                    if (abs(deltaPt.x) > 0.5f || abs(deltaPt.y) > 0.5f) {
                                        latestOnLassoMove(deltaPt.x, deltaPt.y)
                                    }
                                }
                                GestureClassification.LASSO_RESIZE -> {
                                    val before = curSelBounds
                                    val after = lassoPreviewResizeBoundsPt
                                    lassoPreviewResizeBoundsPt = null
                                    if (before != null && after != null && before != after) {
                                        latestOnLassoResize(before, after)
                                    }
                                }
                                GestureClassification.PAN_ONLY -> {
                                    if (hitBlockEntry == null && maxTravelSq <= tapSlopPx * tapSlopPx) {
                                        if (latestIsAnyBlockEditing || latestToolMode == ActiveToolMode.INTERACT) {
                                            latestOnSelectBlock(null)
                                        }
                                        if (latestToolMode == ActiveToolMode.INTERACT || latestTapJumpAudio) {
                                            val metric = InkCanvasGeometry.findPageMetricForScreenPoint(latestLayout, initialPressPos)
                                            if (metric != null) {
                                                val tapPt = InkCanvasGeometry.overlayPxToPagePt(initialPressPos, metric, latestLayout)
                                                latestOnTapStroke(metric.page.id, tapPt)
                                            }
                                        }
                                    }
                                }
                                GestureClassification.INK_DRAW -> {
                                    if (hitBlockEntry == null &&
                                        maxTravelSq <= tapSlopPx * tapSlopPx &&
                                        latestTapJumpAudio
                                    ) {
                                        val metric = InkCanvasGeometry.findPageMetricForScreenPoint(latestLayout, initialPressPos)
                                        if (metric != null) {
                                            val tapPt = InkCanvasGeometry.overlayPxToPagePt(initialPressPos, metric, latestLayout)
                                            latestOnTapStroke(metric.page.id, tapPt)
                                        }
                                    }
                                }
                                else -> Unit
                            }
                            wetInkTemporarilyBlocked = false
                        }
                    }
                }
        ) {
            val pxPerPt = layout.effectiveScalePxPerPt

            // Per-page unified Box: Paper -> Dry Highlighter -> RichContentBlocks -> Dry Opaque Ink
            for (metric in visibleMetrics) {
                key(metric.page.id) {
                    val pageStrokes = strokesByPage[metric.page.id].orEmpty()
                    val highlighters = pageStrokes.filter { it.toolType.isHighlighter }
                    val opaqueStrokes = pageStrokes.filterNot { it.toolType.isHighlighter }
                    val pageBlocks = blocksByPage[metric.page.id].orEmpty()
                    val pdfBitmap = metric.page.backgroundPdfPageIndex?.let { pdfPageBitmaps[it] }

                    PageLayerBox(
                        metric = metric,
                        pxPerPt = pxPerPt,
                        pageMode = pageMode,
                        defaultTemplate = defaultTemplate,
                        defaultPaperTheme = defaultPaperTheme,
                        systemDark = systemDark,
                        amoledDarkPaper = amoledDarkPaper,
                        pdfBitmap = pdfBitmap,
                        invertPdfInDarkPaper = invertPdfInDarkPaper,
                        highlighters = highlighters,
                        opaqueStrokes = opaqueStrokes,
                        pageBlocks = pageBlocks,
                        adaptedStrokeCache = adaptedStrokeCache,
                        canvasStrokeRenderer = canvasStrokeRenderer,
                        selectedStrokeIds = selectedStrokeIds,
                        isLassoActivePage = metric.page.id == lassoPageId,
                        lassoDragOffsetPt = lassoDragOffsetPt,
                        selectionBoundsPt = selectionBoundsPt,
                        lassoPreviewResizeBoundsPt = lassoPreviewResizeBoundsPt,
                        highlightedAudioStrokeIds = highlightedAudioStrokeIds,
                        audioHighlightColorArgb = audioHighlightColorArgb,
                        selectedBlockId = selectedBlockId,
                        blocksTakePriority = blocksTakePriority,
                        smartLinksEnabled = smartLinksEnabled,
                        onSmartLinkError = onSmartLinkError,
                        pendingBlockTextReplacement = pendingBlockTextReplacement,
                        onConsumePendingTextReplacement = onConsumePendingTextReplacement,
                        currentNoteId = currentNoteId,
                        availableWikiLinkNotes = availableWikiLinkNotes,
                        onOpenWikiLink = onOpenWikiLink,
                        onRequestSlashLinkPicker = onRequestSlashLinkPicker,
                        blockRootBounds = blockRootBounds,
                        onSelectBlock = onSelectBlock,
                        onToggleBlockEditRaw = onToggleBlockEditRaw,
                        onUpdateBlockRawContent = onUpdateBlockRawContent,
                        onToggleBlockTaskCheckbox = onToggleBlockTaskCheckbox,
                        onToggleBlockPlacement = onToggleBlockPlacement,
                        onBringBlockToFront = onBringBlockToFront,
                        onCropImageBlock = onCropImageBlock,
                        onRotateImageBlock = onRotateImageBlock,
                        onDuplicateBlock = onDuplicateBlock,
                        onDeleteBlock = onDeleteBlock,
                        onCommitBlockTransform = { sourcePageId, blockId, xPt, yPt, widthPt, heightPt ->
                            val sourceMetric = layout.pages.firstOrNull { it.page.id == sourcePageId }
                            if (sourceMetric == null) {
                                onCommitBlockTransform(sourcePageId, blockId, sourcePageId, xPt, yPt, widthPt, heightPt)
                            } else {
                                val target = CrossPageBlockTransfer.resolve(
                                    source = sourceMetric,
                                    pages = layout.pages,
                                    xPt = xPt,
                                    yPt = yPt,
                                    widthPt = widthPt,
                                    heightPt = heightPt
                                )
                                onCommitBlockTransform(sourcePageId, blockId, target.pageId, target.xPt, target.yPt, widthPt, heightPt)
                            }
                        },
                        onMoveBlockToPage = onMoveBlockToPage,
                        previousPageId = layout.pages.getOrNull(metric.index - 1)?.page?.id,
                        nextPageId = layout.pages.getOrNull(metric.index + 1)?.page?.id
                    )
                }
            }

            // Wet-Ink Low-Latency Layer (kept mounted; zIndex yields hit priority to blocks when interacting)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (blocksTakePriority) -1f else 3f)
            ) {
                InProgressStrokes(
                    defaultBrush = if (allowWetInk) displayBrush else null,
                    nextBrush = { if (latestAllowWetInk) latestBrush else null },
                    pointerEventToWorldTransform = pointerToDocMatrix,
                    maskPath = toolbarMaskPath,
                    onStrokesFinished = { finished ->
                        latestOnStrokesFinished(finished, latestLayout)
                    }
                )
            }

            // Eraser cursor ring overlay
            if (eraserCursorViewportPx != null) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(4f)
                ) {
                    eraserCursorViewportPx?.let { pos ->
                        drawCircle(
                            color = Color(0xFFEF4444).copy(alpha = 0.75f),
                            radius = eraserRadiusPt * pxPerPt,
                            center = pos,
                            style = ComposeStrokeStyle(width = 2.dp.toPx())
                        )
                    }
                }
            }

            // Lasso polygon & selection overlay
            val activeSelectionMetric = lassoPageId?.let { pid ->
                visibleMetrics.firstOrNull { it.page.id == pid }
            }
            val displaySelectionBounds = when {
                lassoPreviewResizeBoundsPt != null -> lassoPreviewResizeBoundsPt
                selectionBoundsPt != null && lassoDragOffsetPt != Offset.Zero -> Bounds2D(
                    left = selectionBoundsPt.left + lassoDragOffsetPt.x,
                    top = selectionBoundsPt.top + lassoDragOffsetPt.y,
                    right = selectionBoundsPt.right + lassoDragOffsetPt.x,
                    bottom = selectionBoundsPt.bottom + lassoDragOffsetPt.y
                )
                else -> selectionBoundsPt
            }
            if (activeLassoPolygonViewportPx.isNotEmpty() || (activeSelectionMetric != null && selectedStrokeIds.isNotEmpty())) {
                LassoOverlay(
                    activePolygonScreenPx = activeLassoPolygonViewportPx,
                    selectionPageMetric = activeSelectionMetric,
                    selectionBoundsPt = displaySelectionBounds,
                    scalePxPerPt = layout.effectiveScalePxPerPt,
                    viewportWidthPx = viewportWidthPx,
                    selectedCount = selectedStrokeIds.size,
                    onRecolor = onLassoRecolor,
                    onDuplicate = onLassoDuplicate,
                    onDelete = onLassoDelete,
                    onActionBarBoundsChanged = { lassoActionBarBoundsRoot = it },
                    modifier = Modifier.zIndex(20f)
                )
            }
        }

        // Bottom-Left Page HUD + Zoom Reset Pill
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (pages.isNotEmpty()) {
                Surface(
                    onClick = onOpenPageSorter,
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                    tonalElevation = 2.dp
                ) {
                    Text(
                        text = "Page ${currentPageIndex + 1} of ${pages.size}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            if (abs(userZoom - 1.0f) > 0.04f || abs(panXPx) > 8f) {
                Surface(
                    onClick = {
                        val fitBounds = InkCanvasGeometry.computePanAndScrollBounds(
                            pages = pages,
                            pageMode = pageMode,
                            viewportWidthPx = viewportWidthPx,
                            viewportHeightPx = viewportHeightPx,
                            horizontalPaddingPx = horizontalPaddingPx,
                            pageGapPx = pageGapPx,
                            scalePxPerPt = fitScale
                        )
                        userZoom = 1.0f
                        panXPx = 0f
                        scrollYPt = scrollYPt.coerceIn(0f, fitBounds.maxScrollYPt)
                    },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.94f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FitScreen,
                            contentDescription = "Reset zoom",
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${(userZoom * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }

        // "+ Add Page" pill in PAGED mode when scrolled near or past the last page
        if (pageMode == PageMode.PAGED && pages.isNotEmpty()) {
            val lastMetric = layout.pages.lastOrNull()
            if (lastMetric != null && lastMetric.bottomPx <= viewportHeightPx + 120f) {
                FilledTonalButton(
                    onClick = onAddPageAtEnd,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Add Page",
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PageLayerBox(
    metric: PageLayoutMetric,
    pxPerPt: Float,
    pageMode: PageMode,
    defaultTemplate: PaperTemplate,
    defaultPaperTheme: PaperTheme,
    systemDark: Boolean,
    amoledDarkPaper: Boolean,
    pdfBitmap: Bitmap?,
    invertPdfInDarkPaper: Boolean,
    highlighters: List<PersistedStroke>,
    opaqueStrokes: List<PersistedStroke>,
    pageBlocks: List<ContentBlockEntity>,
    adaptedStrokeCache: MutableMap<Pair<String, Boolean>, Stroke>,
    canvasStrokeRenderer: CanvasStrokeRenderer,
    selectedStrokeIds: Set<String>,
    isLassoActivePage: Boolean,
    lassoDragOffsetPt: Offset,
    selectionBoundsPt: Bounds2D?,
    lassoPreviewResizeBoundsPt: Bounds2D?,
    highlightedAudioStrokeIds: Set<String>,
    audioHighlightColorArgb: Int,
    selectedBlockId: String?,
    blocksTakePriority: Boolean,
    smartLinksEnabled: Boolean,
    onSmartLinkError: (String) -> Unit,
    pendingBlockTextReplacement: PendingBlockTextReplacement?,
    onConsumePendingTextReplacement: (String) -> Unit,
    currentNoteId: String,
    availableWikiLinkNotes: List<NoteEntity>,
    onOpenWikiLink: (String) -> Unit,
    onRequestSlashLinkPicker: (pageId: String, blockId: String, query: ActiveSlashQuery) -> Unit,
    blockRootBounds: MutableMap<String, Rect>,
    onSelectBlock: (String?) -> Unit,
    onToggleBlockEditRaw: (pageId: String, blockId: String) -> Unit,
    onUpdateBlockRawContent: (pageId: String, blockId: String, newRaw: String) -> Unit,
    onToggleBlockTaskCheckbox: (pageId: String, blockId: String, sourceLineIndex: Int) -> Unit,
    onToggleBlockPlacement: (pageId: String, blockId: String) -> Unit,
    onBringBlockToFront: (pageId: String, blockId: String) -> Unit,
    onCropImageBlock: (pageId: String, blockId: String) -> Unit,
    onRotateImageBlock: (pageId: String, blockId: String) -> Unit,
    onDuplicateBlock: (pageId: String, blockId: String) -> Unit,
    onDeleteBlock: (pageId: String, blockId: String) -> Unit,
    onCommitBlockTransform: (pageId: String, blockId: String, xPt: Float, yPt: Float, widthPt: Float, heightPt: Float) -> Unit,
    onMoveBlockToPage: (pageId: String, blockId: String, targetPageId: String) -> Unit,
    previousPageId: String?,
    nextPageId: String?
) {
    val density = LocalDensity.current
    val pageWidthDp = with(density) { metric.widthPx.toDp() }
    val pageHeightDp = with(density) { metric.heightPx.toDp() }
    val template = metric.page.templateOverride ?: defaultTemplate
    val theme = metric.page.paperThemeOverride ?: defaultPaperTheme
    val palette = PaperTemplateRenderer.resolvePalette(
        theme = theme,
        systemInDarkTheme = systemDark,
        amoledDarkPaper = amoledDarkPaper
    )
    val pageStrokeMatrix = remember(pxPerPt) {
        android.graphics.Matrix().apply { setScale(pxPerPt, pxPerPt) }
    }

    Box(
        modifier = Modifier
            .size(width = pageWidthDp, height = pageHeightDp)
            .graphicsLayer {
                translationX = metric.originXPx
                translationY = metric.originYPx
                // Allow a floating block to pass across a page boundary while dragging.
                // Paper and ink layers retain their own page-sized drawing bounds.
                clip = false
                shape = RectangleShape
            }
            .zIndex(0f)
    ) {
        // 1. Paper Background / Template / Imported PDF Bitmap
        Canvas(modifier = Modifier.fillMaxSize()) {
            val nativeCanvas = drawContext.canvas.nativeCanvas
            val pdfIdx = metric.page.backgroundPdfPageIndex
            if (pdfIdx != null) {
                if (pdfBitmap != null && !pdfBitmap.isRecycled) {
                    val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                        if (invertPdfInDarkPaper && palette.isDarkPaper) {
                            colorFilter = PdfBackgroundRenderer.luminanceInversionColorFilter
                        }
                    }
                    nativeCanvas.drawBitmap(
                        pdfBitmap,
                        null,
                        RectF(0f, 0f, metric.widthPx, metric.heightPx),
                        bmpPaint
                    )
                } else {
                    val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.FILL
                        color = if (palette.isDarkPaper) 0xFF1C1E26.toInt() else 0xFFF4F6FA.toInt()
                    }
                    nativeCanvas.drawRect(0f, 0f, metric.widthPx, metric.heightPx, placeholderPaint)
                }
            } else {
                PaperTemplateRenderer.drawTemplateOnNativeCanvas(
                    canvas = nativeCanvas,
                    widthPt = metric.page.widthPt,
                    heightPt = metric.page.heightPt,
                    scalePxPerPt = pxPerPt,
                    template = template,
                    palette = palette
                )
            }
            if (pageMode == PageMode.PAGED) {
                val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x22888888
                    style = Paint.Style.STROKE
                    strokeWidth = 1.5f
                }
                nativeCanvas.drawRect(0f, 0f, metric.widthPx, metric.heightPx, borderPaint)
            }
        }

        // 2. Dry Highlighter Strokes (composited behind content blocks and opaque ink)
        if (highlighters.isNotEmpty()) {
            PageDryStrokesCanvas(
                strokes = highlighters,
                isHighlighterLayer = true,
                isDarkPaper = palette.isDarkPaper,
                pageStrokeMatrix = pageStrokeMatrix,
                pxPerPt = pxPerPt,
                adaptedStrokeCache = adaptedStrokeCache,
                canvasStrokeRenderer = canvasStrokeRenderer,
                selectedStrokeIds = selectedStrokeIds,
                isLassoActivePage = isLassoActivePage,
                lassoDragOffsetPt = lassoDragOffsetPt,
                selectionBoundsPt = selectionBoundsPt,
                lassoPreviewResizeBoundsPt = lassoPreviewResizeBoundsPt,
                highlightedAudioStrokeIds = highlightedAudioStrokeIds,
                audioHighlightColorArgb = audioHighlightColorArgb
            )
        }

        // 3. Rich Content Blocks (FLOW + FLOATING positioned using the exact same pxPerPt)
        if (pageBlocks.isNotEmpty()) {
            val flowBlocks = pageBlocks.filter {
                it.placement == BlockPlacement.FLOW && it.type != ContentBlockType.AUDIO_MARKER
            }.sortedBy { it.zIndex }
            val floatingBlocks = pageBlocks.filter {
                it.placement == BlockPlacement.FLOATING && it.type != ContentBlockType.AUDIO_MARKER
            }.sortedBy { it.zIndex }

            val marginPx = 24f * pxPerPt
            val flowWidthDp = with(density) {
                ((metric.page.widthPt - 48f).coerceAtLeast(120f) * pxPerPt).toDp()
            }

            if (flowBlocks.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .graphicsLayer {
                            translationX = marginPx
                            translationY = marginPx
                        }
                        .width(flowWidthDp),
                    verticalArrangement = Arrangement.spacedBy(
                        with(density) { (12f * pxPerPt).toDp() }
                    )
                ) {
                    flowBlocks.forEach { block ->
                        key(block.id) { PageBlockItem(
                            block = block,
                            metric = metric,
                            scalePxPerPt = pxPerPt,
                            isDarkPaper = palette.isDarkPaper,
                            selectedBlockId = selectedBlockId,
                            isInteractive = blocksTakePriority,
                            smartLinksEnabled = smartLinksEnabled,
                            onSmartLinkError = onSmartLinkError,
                            pendingBlockTextReplacement = pendingBlockTextReplacement,
                            onConsumePendingTextReplacement = onConsumePendingTextReplacement,
                            currentNoteId = currentNoteId,
                            availableWikiLinkNotes = availableWikiLinkNotes,
                            onOpenWikiLink = onOpenWikiLink,
                            onRequestSlashLinkPicker = onRequestSlashLinkPicker,
                            blockRootBounds = blockRootBounds,
                            onSelectBlock = onSelectBlock,
                            onToggleBlockEditRaw = onToggleBlockEditRaw,
                            onUpdateBlockRawContent = onUpdateBlockRawContent,
                            onToggleBlockTaskCheckbox = onToggleBlockTaskCheckbox,
                            onToggleBlockPlacement = onToggleBlockPlacement,
                            onBringBlockToFront = onBringBlockToFront,
                            onCropImageBlock = onCropImageBlock,
                            onRotateImageBlock = onRotateImageBlock,
                            onDuplicateBlock = onDuplicateBlock,
                            onDeleteBlock = onDeleteBlock,
                            onCommitBlockTransform = onCommitBlockTransform,
                            onMoveBlockToPage = onMoveBlockToPage,
                            previousPageId = previousPageId,
                            nextPageId = nextPageId,
                            modifier = Modifier.fillMaxWidth()
                        ) }
                    }
                }
            }

            if (floatingBlocks.isNotEmpty()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    floatingBlocks.forEach { block ->
                        key(block.id) { PageBlockItem(
                            block = block,
                            metric = metric,
                            scalePxPerPt = pxPerPt,
                            isDarkPaper = palette.isDarkPaper,
                            selectedBlockId = selectedBlockId,
                            isInteractive = blocksTakePriority,
                            smartLinksEnabled = smartLinksEnabled,
                            onSmartLinkError = onSmartLinkError,
                            pendingBlockTextReplacement = pendingBlockTextReplacement,
                            onConsumePendingTextReplacement = onConsumePendingTextReplacement,
                            currentNoteId = currentNoteId,
                            availableWikiLinkNotes = availableWikiLinkNotes,
                            onOpenWikiLink = onOpenWikiLink,
                            onRequestSlashLinkPicker = onRequestSlashLinkPicker,
                            blockRootBounds = blockRootBounds,
                            onSelectBlock = onSelectBlock,
                            onToggleBlockEditRaw = onToggleBlockEditRaw,
                            onUpdateBlockRawContent = onUpdateBlockRawContent,
                            onToggleBlockTaskCheckbox = onToggleBlockTaskCheckbox,
                            onToggleBlockPlacement = onToggleBlockPlacement,
                            onBringBlockToFront = onBringBlockToFront,
                            onCropImageBlock = onCropImageBlock,
                            onRotateImageBlock = onRotateImageBlock,
                            onDuplicateBlock = onDuplicateBlock,
                            onDeleteBlock = onDeleteBlock,
                            onCommitBlockTransform = onCommitBlockTransform,
                            onMoveBlockToPage = onMoveBlockToPage,
                            previousPageId = previousPageId,
                            nextPageId = nextPageId
                        ) }
                    }
                }
            }
        }

        // 4. Dry Opaque Ink Strokes (drawn on top of content blocks)
        if (opaqueStrokes.isNotEmpty()) {
            PageDryStrokesCanvas(
                strokes = opaqueStrokes,
                isHighlighterLayer = false,
                isDarkPaper = palette.isDarkPaper,
                pageStrokeMatrix = pageStrokeMatrix,
                pxPerPt = pxPerPt,
                adaptedStrokeCache = adaptedStrokeCache,
                canvasStrokeRenderer = canvasStrokeRenderer,
                selectedStrokeIds = selectedStrokeIds,
                isLassoActivePage = isLassoActivePage,
                lassoDragOffsetPt = lassoDragOffsetPt,
                selectionBoundsPt = selectionBoundsPt,
                lassoPreviewResizeBoundsPt = lassoPreviewResizeBoundsPt,
                highlightedAudioStrokeIds = highlightedAudioStrokeIds,
                audioHighlightColorArgb = audioHighlightColorArgb
            )
        }
    }
}

@Composable
private fun PageDryStrokesCanvas(
    strokes: List<PersistedStroke>,
    isHighlighterLayer: Boolean,
    isDarkPaper: Boolean,
    pageStrokeMatrix: android.graphics.Matrix,
    pxPerPt: Float,
    adaptedStrokeCache: MutableMap<Pair<String, Boolean>, Stroke>,
    canvasStrokeRenderer: CanvasStrokeRenderer,
    selectedStrokeIds: Set<String>,
    isLassoActivePage: Boolean,
    lassoDragOffsetPt: Offset,
    selectionBoundsPt: Bounds2D?,
    lassoPreviewResizeBoundsPt: Bounds2D?,
    highlightedAudioStrokeIds: Set<String>,
    audioHighlightColorArgb: Int
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val nativeCanvas = drawContext.canvas.nativeCanvas
        val drawContent: () -> Unit = {
            for (item in strokes) {
                val renderStroke = resolveAdaptedStroke(
                    item = item,
                    isDarkPaper = isDarkPaper,
                    cache = adaptedStrokeCache
                )
                val itemMatrix = applyStrokePreviewTransform(
                    baseMatrix = pageStrokeMatrix,
                    isSelected = item.id in selectedStrokeIds && isLassoActivePage,
                    dragOffsetPt = lassoDragOffsetPt,
                    origBoundsPt = selectionBoundsPt,
                    previewResizeBoundsPt = lassoPreviewResizeBoundsPt,
                    scalePxPerPt = pxPerPt
                )
                if (item.id in highlightedAudioStrokeIds) {
                    drawAudioHalo(
                        nativeCanvas = nativeCanvas,
                        renderer = canvasStrokeRenderer,
                        item = item,
                        haloColorArgb = audioHighlightColorArgb,
                        matrix = itemMatrix
                    )
                }
                nativeCanvas.withSave {
                    nativeCanvas.concat(itemMatrix)
                    canvasStrokeRenderer.draw(
                        canvas = nativeCanvas,
                        stroke = renderStroke,
                        strokeToScreenTransform = itemMatrix
                    )
                }
            }
        }

        if (isHighlighterLayer) {
            val layerPaint = Paint().apply {
                alpha = if (isDarkPaper) 215 else 255
            }
            val layerId = nativeCanvas.saveLayer(0f, 0f, size.width, size.height, layerPaint)
            try {
                drawContent()
            } finally {
                nativeCanvas.restoreToCount(layerId)
            }
        } else {
            drawContent()
        }
    }
}

@Composable
private fun PageBlockItem(
    block: ContentBlockEntity,
    metric: PageLayoutMetric,
    scalePxPerPt: Float,
    isDarkPaper: Boolean,
    selectedBlockId: String?,
    isInteractive: Boolean,
    smartLinksEnabled: Boolean,
    onSmartLinkError: (String) -> Unit,
    pendingBlockTextReplacement: PendingBlockTextReplacement?,
    onConsumePendingTextReplacement: (String) -> Unit,
    currentNoteId: String,
    availableWikiLinkNotes: List<NoteEntity>,
    onOpenWikiLink: (String) -> Unit,
    onRequestSlashLinkPicker: (pageId: String, blockId: String, query: ActiveSlashQuery) -> Unit,
    blockRootBounds: MutableMap<String, Rect>,
    onSelectBlock: (String?) -> Unit,
    onToggleBlockEditRaw: (pageId: String, blockId: String) -> Unit,
    onUpdateBlockRawContent: (pageId: String, blockId: String, newRaw: String) -> Unit,
    onToggleBlockTaskCheckbox: (pageId: String, blockId: String, sourceLineIndex: Int) -> Unit,
    onToggleBlockPlacement: (pageId: String, blockId: String) -> Unit,
    onBringBlockToFront: (pageId: String, blockId: String) -> Unit,
    onCropImageBlock: (pageId: String, blockId: String) -> Unit,
    onRotateImageBlock: (pageId: String, blockId: String) -> Unit,
    onDuplicateBlock: (pageId: String, blockId: String) -> Unit,
    onDeleteBlock: (pageId: String, blockId: String) -> Unit,
    onCommitBlockTransform: (pageId: String, blockId: String, xPt: Float, yPt: Float, widthPt: Float, heightPt: Float) -> Unit,
    onMoveBlockToPage: (pageId: String, blockId: String, targetPageId: String) -> Unit,
    previousPageId: String?,
    nextPageId: String?,
    modifier: Modifier = Modifier
) {
    DisposableEffect(block.id) {
        onDispose {
            blockRootBounds.remove(block.id)
        }
    }

    RichContentBlockOverlay(
        block = block,
        pageWidthPt = metric.page.widthPt,
        pageHeightPt = metric.page.heightPt,
        scalePxPerPt = scalePxPerPt,
        isDarkPaper = isDarkPaper,
        isSelected = block.id == selectedBlockId,
        isInteractive = isInteractive,
        smartLinksEnabled = smartLinksEnabled,
        onSmartLinkError = onSmartLinkError,
        pendingTextReplacement = pendingBlockTextReplacement?.takeIf { it.blockId == block.id },
        onConsumePendingTextReplacement = { onConsumePendingTextReplacement(block.id) },
        currentNoteId = currentNoteId,
        availableWikiLinkNotes = availableWikiLinkNotes,
        onOpenWikiLink = onOpenWikiLink,
        onRequestSlashLinkPicker = { query -> onRequestSlashLinkPicker(metric.page.id, block.id, query) },
        onSelect = { onSelectBlock(block.id) },
        onToggleEditRaw = { onToggleBlockEditRaw(metric.page.id, block.id) },
        onRawContentChange = { raw -> onUpdateBlockRawContent(metric.page.id, block.id, raw) },
        onNormalizeRawLatex = {
            val norm = AiClipboardNormalizer.normalize(block.rawContent).markdown
            onUpdateBlockRawContent(metric.page.id, block.id, norm)
        },
        onToggleTaskCheckbox = { lineIdx ->
            onToggleBlockTaskCheckbox(metric.page.id, block.id, lineIdx)
        },
        onTogglePlacement = { onToggleBlockPlacement(metric.page.id, block.id) },
        onBringToFront = { onBringBlockToFront(metric.page.id, block.id) },
        onCropImage = { onCropImageBlock(metric.page.id, block.id) },
        onRotateImage = { onRotateImageBlock(metric.page.id, block.id) },
        onDuplicate = { onDuplicateBlock(metric.page.id, block.id) },
        onMoveToPreviousPage = { previousPageId?.let { onMoveBlockToPage(metric.page.id, block.id, it) } },
        onMoveToNextPage = { nextPageId?.let { onMoveBlockToPage(metric.page.id, block.id, it) } },
        onDelete = { onDeleteBlock(metric.page.id, block.id) },
        onTransformCommitted = { x, y, w, h ->
            onCommitBlockTransform(metric.page.id, block.id, x, y, w, h)
        },
        modifier = modifier.onGloballyPositioned { coords ->
            blockRootBounds[block.id] = coords.boundsInRoot()
        }
    )
}

private enum class GestureClassification {
    INK_DRAW,
    PAN_ONLY,
    PAN_ZOOM,
    ERASE,
    LASSO_DRAW,
    LASSO_MOVE,
    LASSO_RESIZE
}

private fun computeResizedLassoBounds(
    orig: Bounds2D,
    corner: LassoResizeCorner,
    pointerScreenPx: Offset,
    metric: PageLayoutMetric,
    layout: DocumentLayoutSnapshot
): Bounds2D {
    val pagePt = InkCanvasGeometry.overlayPxToPagePt(pointerScreenPx, metric, layout)
    val ptX = pagePt.x
    val ptY = pagePt.y
    val w0 = orig.width.coerceAtLeast(1f)
    val h0 = orig.height.coerceAtLeast(1f)
    val minEdge = com.notebringer.app.data.ink.LassoEngine.MIN_SELECTION_EDGE_PT
    val minScale = maxOf(minEdge / w0, minEdge / h0)

    return when (corner) {
        LassoResizeCorner.BOTTOM_RIGHT -> {
            val anchorX = orig.left
            val anchorY = orig.top
            val propScale = maxOf((ptX - anchorX) / w0, (ptY - anchorY) / h0).coerceIn(minScale, 4f)
            Bounds2D(anchorX, anchorY, anchorX + w0 * propScale, anchorY + h0 * propScale)
        }
        LassoResizeCorner.TOP_LEFT -> {
            val anchorX = orig.right
            val anchorY = orig.bottom
            val propScale = maxOf((anchorX - ptX) / w0, (anchorY - ptY) / h0).coerceIn(minScale, 4f)
            Bounds2D(anchorX - w0 * propScale, anchorY - h0 * propScale, anchorX, anchorY)
        }
        LassoResizeCorner.TOP_RIGHT -> {
            val anchorX = orig.left
            val anchorY = orig.bottom
            val propScale = maxOf((ptX - anchorX) / w0, (anchorY - ptY) / h0).coerceIn(minScale, 4f)
            Bounds2D(anchorX, anchorY - h0 * propScale, anchorX + w0 * propScale, anchorY)
        }
        LassoResizeCorner.BOTTOM_LEFT -> {
            val anchorX = orig.right
            val anchorY = orig.top
            val propScale = maxOf((anchorX - ptX) / w0, (ptY - anchorY) / h0).coerceIn(minScale, 4f)
            Bounds2D(anchorX - w0 * propScale, anchorY, anchorX, anchorY + h0 * propScale)
        }
    }
}

private fun applyStrokePreviewTransform(
    baseMatrix: android.graphics.Matrix,
    isSelected: Boolean,
    dragOffsetPt: Offset,
    origBoundsPt: Bounds2D?,
    previewResizeBoundsPt: Bounds2D?,
    scalePxPerPt: Float
): android.graphics.Matrix {
    if (!isSelected) return baseMatrix
    if (dragOffsetPt != Offset.Zero) {
        return android.graphics.Matrix(baseMatrix).apply {
            postTranslate(dragOffsetPt.x * scalePxPerPt, dragOffsetPt.y * scalePxPerPt)
        }
    }
    if (origBoundsPt != null && previewResizeBoundsPt != null) {
        val sx = previewResizeBoundsPt.width / origBoundsPt.width.coerceAtLeast(1f)
        val sy = previewResizeBoundsPt.height / origBoundsPt.height.coerceAtLeast(1f)
        return android.graphics.Matrix().apply {
            setTranslate(-origBoundsPt.left, -origBoundsPt.top)
            postScale(sx, sy)
            postTranslate(previewResizeBoundsPt.left, previewResizeBoundsPt.top)
            postConcat(baseMatrix)
        }
    }
    return baseMatrix
}

private fun drawAudioHalo(
    nativeCanvas: android.graphics.Canvas,
    renderer: CanvasStrokeRenderer,
    item: PersistedStroke,
    haloColorArgb: Int,
    matrix: android.graphics.Matrix
) {
    val haloSize = (item.sizePt + 5f).coerceIn(3f, InkBrushFactory.MAX_BRUSH_SIZE_PT)
    val haloBrush = InkBrushFactory.createBrush(
        toolType = item.toolType,
        colorArgb = haloColorArgb,
        sizePt = haloSize,
        opacity = 0.42f,
        epsilon = item.epsilon
    )
    val haloStroke = item.stroke.copy(brush = haloBrush)
    nativeCanvas.withSave {
        nativeCanvas.concat(matrix)
        renderer.draw(nativeCanvas, haloStroke, matrix)
    }
}

private fun dispatchEraseSegment(
    layout: DocumentLayoutSnapshot,
    startScreenPx: Offset,
    endScreenPx: Offset,
    onEraseSegment: (pageId: String, startPagePt: Offset, endPagePt: Offset) -> Unit
) {
    val targetMetric = InkCanvasGeometry.findPageMetricForScreenPoint(layout, endScreenPx) ?: return
    val startLocalPt = InkCanvasGeometry.overlayPxToPagePt(startScreenPx, targetMetric, layout)
    val endLocalPt = InkCanvasGeometry.overlayPxToPagePt(endScreenPx, targetMetric, layout)
    onEraseSegment(targetMetric.page.id, startLocalPt, endLocalPt)
}

private fun resolveAdaptedStroke(
    item: PersistedStroke,
    isDarkPaper: Boolean,
    cache: MutableMap<Pair<String, Boolean>, Stroke>
): Stroke {
    val key = item.id to isDarkPaper
    cache[key]?.let { return it }
    val adapted = InkBrushFactory.adaptStrokeForPaper(item, isDarkPaper)
    cache[key] = adapted
    return adapted
}
