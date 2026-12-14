package com.notebringer.app.ui.editor.sorter

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageSorterScreen(
    pages: List<PageEntity>,
    currentPageIndex: Int,
    defaultTemplate: PaperTemplate,
    defaultTheme: PaperTheme,
    renderPreview: suspend (PageEntity) -> Bitmap,
    onJumpToPage: (Int) -> Unit,
    onInsertPageAt: (targetIndex: Int, templateOverride: PaperTemplate?, themeOverride: PaperTheme?) -> Unit,
    onDuplicatePage: (pageId: String) -> Unit,
    onUpdatePageOverrides: (pageId: String, templateOverride: PaperTemplate?, themeOverride: PaperTheme?) -> Unit,
    onReorderPages: (orderedPageIds: List<String>) -> Unit,
    onDeleteOrClearPage: (pageId: String) -> Unit,
    onClose: () -> Unit
) {
    var workingPages by remember(pages) { mutableStateOf(pages) }
    LaunchedEffect(pages) {
        workingPages = pages
    }

    val gridState = rememberLazyGridState()
    var draggedPageId by remember { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }

    var insertTargetIndex by remember { mutableStateOf<Int?>(null) }
    var overrideTargetPage by remember { mutableStateOf<PageEntity?>(null) }
    var deleteConfirmPage by remember { mutableStateOf<PageEntity?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Pages (${workingPages.size})") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back to editor"
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { insertTargetIndex = workingPages.size }
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Add page at end")
            }
        }
    ) { innerPadding ->
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = 160.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            itemsIndexed(workingPages, key = { _, page -> page.id }) { index, page ->
                val isDragging = draggedPageId == page.id
                val previewImage by produceState<ImageBitmap?>(
                    initialValue = null,
                    key1 = page.id,
                    key2 = page.updatedAt,
                    key3 = page.templateOverride to page.paperThemeOverride
                ) {
                    value = renderPreview(page).asImageBitmap()
                }

                PageSorterCard(
                    page = page,
                    displayIndex = index,
                    totalCount = workingPages.size,
                    isCurrentPage = index == currentPageIndex,
                    effectiveTemplate = page.templateOverride ?: defaultTemplate,
                    previewImage = previewImage,
                    isDragging = isDragging,
                    dragOffset = if (isDragging) dragDelta else Offset.Zero,
                    onTap = { onJumpToPage(index) },
                    onInsertBefore = { insertTargetIndex = index },
                    onInsertAfter = { insertTargetIndex = index + 1 },
                    onDuplicate = { onDuplicatePage(page.id) },
                    onEditTemplate = { overrideTargetPage = page },
                    onMoveEarlier = {
                        if (index > 0) {
                            val reordered = workingPages.toMutableList().apply {
                                val moved = removeAt(index)
                                add(index - 1, moved)
                            }
                            workingPages = reordered
                            onReorderPages(reordered.map { it.id })
                        }
                    },
                    onMoveLater = {
                        if (index < workingPages.lastIndex) {
                            val reordered = workingPages.toMutableList().apply {
                                val moved = removeAt(index)
                                add(index + 1, moved)
                            }
                            workingPages = reordered
                            onReorderPages(reordered.map { it.id })
                        }
                    },
                    onDelete = { deleteConfirmPage = page },
                    modifier = Modifier
                        .zIndex(if (isDragging) 10f else 0f)
                        .graphicsLayer {
                            if (isDragging) {
                                translationX = dragDelta.x
                                translationY = dragDelta.y
                                scaleX = 1.04f
                                scaleY = 1.04f
                            }
                        }
                        .pointerInput(page.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    draggedPageId = page.id
                                    dragDelta = Offset.Zero
                                },
                                onDragCancel = {
                                    draggedPageId = null
                                    dragDelta = Offset.Zero
                                    workingPages = pages
                                },
                                onDragEnd = {
                                    val finalIds = workingPages.map { it.id }
                                    draggedPageId = null
                                    dragDelta = Offset.Zero
                                    if (finalIds != pages.map { it.id }) {
                                        onReorderPages(finalIds)
                                    }
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragDelta += amount
                                    val currentIdx = workingPages.indexOfFirst { it.id == page.id }
                                    val draggedItemInfo = gridState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == page.id } ?: return@detectDragGesturesAfterLongPress
                                    val centerX = draggedItemInfo.offset.x + draggedItemInfo.size.width * 0.5f + dragDelta.x
                                    val centerY = draggedItemInfo.offset.y + draggedItemInfo.size.height * 0.5f + dragDelta.y

                                    val targetItem = gridState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                        info.key != page.id &&
                                            centerX >= info.offset.x &&
                                            centerX <= info.offset.x + info.size.width &&
                                            centerY >= info.offset.y &&
                                            centerY <= info.offset.y + info.size.height
                                    }
                                    if (targetItem != null && currentIdx >= 0) {
                                        val targetIdx = workingPages.indexOfFirst { it.id == targetItem.key }
                                        if (targetIdx >= 0 && targetIdx != currentIdx) {
                                            val reordered = workingPages.toMutableList().apply {
                                                val moved = removeAt(currentIdx)
                                                add(targetIdx, moved)
                                            }
                                            workingPages = reordered
                                            // Adjust drag delta to compensate for grid slot jump
                                            dragDelta -= Offset(
                                                (targetItem.offset.x - draggedItemInfo.offset.x).toFloat(),
                                                (targetItem.offset.y - draggedItemInfo.offset.y).toFloat()
                                            )
                                        }
                                    }
                                }
                            )
                        }
                )
            }
        }
    }

    insertTargetIndex?.let { targetIdx ->
        PageTemplateOverrideDialog(
            title = "Insert Page at Position ${targetIdx + 1}",
            initialTemplate = null,
            initialTheme = null,
            defaultTemplate = defaultTemplate,
            defaultTheme = defaultTheme,
            confirmLabel = "Insert",
            onDismiss = { insertTargetIndex = null },
            onConfirm = { tpl, thm ->
                insertTargetIndex = null
                onInsertPageAt(targetIdx, tpl, thm)
            }
        )
    }

    overrideTargetPage?.let { page ->
        PageTemplateOverrideDialog(
            title = "Page ${page.pageIndex + 1} Style",
            initialTemplate = page.templateOverride,
            initialTheme = page.paperThemeOverride,
            defaultTemplate = defaultTemplate,
            defaultTheme = defaultTheme,
            confirmLabel = "Apply",
            onDismiss = { overrideTargetPage = null },
            onConfirm = { tpl, thm ->
                overrideTargetPage = null
                onUpdatePageOverrides(page.id, tpl, thm)
            }
        )
    }

    deleteConfirmPage?.let { page ->
        val isFinalPage = workingPages.size <= 1
        AlertDialog(
            onDismissRequest = { deleteConfirmPage = null },
            title = { Text(if (isFinalPage) "Clear Final Page?" else "Delete Page ${page.pageIndex + 1}?") },
            text = {
                Text(
                    if (isFinalPage) {
                        "Every note keeps at least one page. Clearing will erase all strokes on this page."
                    } else {
                        "This permanently removes Page ${page.pageIndex + 1} and its ink data."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteConfirmPage = null
                        onDeleteOrClearPage(page.id)
                    }
                ) {
                    Text(if (isFinalPage) "Clear Page" else "Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmPage = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun PageSorterCard(
    page: PageEntity,
    displayIndex: Int,
    totalCount: Int,
    isCurrentPage: Boolean,
    effectiveTemplate: PaperTemplate,
    previewImage: ImageBitmap?,
    isDragging: Boolean,
    dragOffset: Offset,
    onTap: () -> Unit,
    onInsertBefore: () -> Unit,
    onInsertAfter: () -> Unit,
    onDuplicate: () -> Unit,
    onEditTemplate: () -> Unit,
    onMoveEarlier: () -> Unit,
    onMoveLater: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onTap),
        border = BorderStroke(
            width = if (isCurrentPage || isDragging) 2.dp else 1.dp,
            color = if (isCurrentPage || isDragging) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio((page.widthPt / page.heightPt).coerceIn(0.55f, 1.5f))
            ) {
                if (previewImage != null) {
                    Image(
                        bitmap = previewImage,
                        contentDescription = "Page ${displayIndex + 1} preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {}
                }

                Surface(
                    shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = "${displayIndex + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                Icon(
                    imageVector = Icons.Outlined.DragIndicator,
                    contentDescription = "Long press to drag",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(18.dp)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = effectiveTemplate.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "Page actions",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Add page before") },
                            onClick = {
                                menuExpanded = false
                                onInsertBefore()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Add page after") },
                            onClick = {
                                menuExpanded = false
                                onInsertAfter()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Duplicate page") },
                            onClick = {
                                menuExpanded = false
                                onDuplicate()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Template & Theme") },
                            onClick = {
                                menuExpanded = false
                                onEditTemplate()
                            }
                        )
                        if (displayIndex > 0) {
                            DropdownMenuItem(
                                text = { Text("Move earlier") },
                                onClick = {
                                    menuExpanded = false
                                    onMoveEarlier()
                                }
                            )
                        }
                        if (displayIndex < totalCount - 1) {
                            DropdownMenuItem(
                                text = { Text("Move later") },
                                onClick = {
                                    menuExpanded = false
                                    onMoveLater()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (totalCount <= 1) "Clear page" else "Delete page") },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageTemplateOverrideDialog(
    title: String,
    initialTemplate: PaperTemplate?,
    initialTheme: PaperTheme?,
    defaultTemplate: PaperTemplate,
    defaultTheme: PaperTheme,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (PaperTemplate?, PaperTheme?) -> Unit
) {
    var template by remember { mutableStateOf(initialTemplate) }
    var theme by remember { mutableStateOf(initialTheme) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Template", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = template == null,
                        onClick = { template = null },
                        label = { Text("Default (${defaultTemplate.displayName})") }
                    )
                    PaperTemplate.entries.forEach { option ->
                        FilterChip(
                            selected = template == option,
                            onClick = { template = option },
                            label = { Text(option.displayName) }
                        )
                    }
                }

                Text("Paper Background", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = theme == null,
                        onClick = { theme = null },
                        label = { Text("Default (${defaultTheme.displayName})") }
                    )
                    PaperTheme.entries.forEach { option ->
                        FilterChip(
                            selected = theme == option,
                            onClick = { theme = option },
                            label = { Text(option.displayName) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(template, theme) }) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
