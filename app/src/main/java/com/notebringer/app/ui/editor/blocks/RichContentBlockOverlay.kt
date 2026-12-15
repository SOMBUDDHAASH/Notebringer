package com.notebringer.app.ui.editor.blocks

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.FlipToFront
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Rotate90DegreesCw
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size as CoilSize
import coil.transform.Transformation
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.markdown.ActiveSlashQuery
import com.notebringer.app.data.markdown.AiClipboardNormalizer
import com.notebringer.app.data.markdown.MarkdownMathParser
import com.notebringer.app.data.markdown.SlashCommandEngine
import com.notebringer.app.data.markdown.SlashCommandId
import com.notebringer.app.data.markdown.SmartLinkIntentHelper
import com.notebringer.app.data.media.ImageBlockMetadata
import com.notebringer.app.data.media.ImageTransformRenderer
import com.notebringer.app.ui.editor.PendingBlockTextReplacement
import java.io.File
import java.time.LocalDate
import kotlin.math.roundToInt

private class ImageBlockCoilTransformation(
    private val metadata: ImageBlockMetadata
) : Transformation {
    override val cacheKey: String = "nb_img_${metadata.encodeJson()}"

    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap {
        return ImageTransformRenderer.applyMetadataToBitmap(
            source = input,
            metadata = metadata,
            recycleSourceIfChanged = false
        )
    }
}

/**
 * Renders a single `ContentBlockEntity` (AI Markdown/LaTeX or Text Box) inside a page's PDF-point
 * coordinate space, including selection chrome, raw/rendered edit toggle, placement toggle,
 * and dedicated drag/resize handles for `FLOATING` blocks.
 */
@Composable
fun RichContentBlockOverlay(
    block: ContentBlockEntity,
    pageWidthPt: Float,
    pageHeightPt: Float,
    scalePxPerPt: Float,
    isDarkPaper: Boolean,
    isSelected: Boolean,
    isInteractive: Boolean,
    smartLinksEnabled: Boolean = true,
    onSmartLinkError: (String) -> Unit = {},
    pendingTextReplacement: PendingBlockTextReplacement? = null,
    onConsumePendingTextReplacement: () -> Unit = {},
    currentNoteId: String = "",
    availableWikiLinkNotes: List<NoteEntity> = emptyList(),
    onOpenWikiLink: (String) -> Unit = {},
    onRequestSlashLinkPicker: (ActiveSlashQuery) -> Unit = {},
    onSelect: () -> Unit,
    onToggleEditRaw: () -> Unit,
    onRawContentChange: (String) -> Unit,
    onNormalizeRawLatex: () -> Unit,
    onToggleTaskCheckbox: (sourceLineIndex: Int) -> Unit,
    onTogglePlacement: () -> Unit,
    onBringToFront: () -> Unit,
    onCropImage: () -> Unit = {},
    onRotateImage: () -> Unit = {},
    onDuplicate: () -> Unit,
    onMoveToPreviousPage: () -> Unit = {},
    onMoveToNextPage: () -> Unit = {},
    onDelete: () -> Unit,
    onTransformCommitted: (newXPt: Float, newYPt: Float, newWidthPt: Float, newHeightPt: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val uriHandler = LocalUriHandler.current

    var dragXPt by remember(block.id, block.xPt) { mutableFloatStateOf(block.xPt) }
    var dragYPt by remember(block.id, block.yPt) { mutableFloatStateOf(block.yPt) }
    var dragWidthPt by remember(block.id, block.widthPt) { mutableFloatStateOf(block.widthPt) }
    var dragHeightPt by remember(block.id, block.heightPt) { mutableFloatStateOf(block.heightPt) }
    var draftFieldValue by remember(block.id) {
        mutableStateOf(
            TextFieldValue(
                text = block.rawContent,
                selection = TextRange(block.rawContent.length)
            )
        )
    }

    LaunchedEffect(block.id, block.rawContent, block.isEditingRaw) {
        if (!block.isEditingRaw && draftFieldValue.text != block.rawContent) {
            draftFieldValue = TextFieldValue(
                text = block.rawContent,
                selection = TextRange(block.rawContent.length)
            )
        }
    }

    LaunchedEffect(block.id, block.isEditingRaw, draftFieldValue.text) {
        if (block.isEditingRaw) {
            kotlinx.coroutines.delay(250)
            onRawContentChange(draftFieldValue.text)
        }
    }

    val imageMetadata = remember(block.metadataJson) {
        ImageBlockMetadata.decodeOrDefault(block.metadataJson)
    }
    val imageFile = remember(block.id, block.type, block.assetRelativePath) {
        if (block.type == ContentBlockType.IMAGE && !block.assetRelativePath.isNullOrBlank()) {
            File(File(context.filesDir, VaultStorageManager.VAULT_DIR_NAME), block.assetRelativePath)
        } else {
            null
        }
    }
    val textFocusRequester = remember(block.id) { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(block.id, block.isEditingRaw) {
        if (block.isEditingRaw && isInteractive) {
            runCatching {
                textFocusRequester.requestFocus()
                keyboardController?.show()
            }
        }
    }
    LaunchedEffect(pendingTextReplacement?.nonce) {
        if (pendingTextReplacement != null && pendingTextReplacement.blockId == block.id) {
            val safeCursor = pendingTextReplacement.newCursorIndex
                .coerceIn(0, pendingTextReplacement.newText.length)
            draftFieldValue = TextFieldValue(
                text = pendingTextReplacement.newText,
                selection = TextRange(safeCursor)
            )
            onConsumePendingTextReplacement()
        }
    }

    val parsedBlocks = remember(block.rawContent, block.type) {
        if (block.type == ContentBlockType.AI_MARKDOWN || block.rawContent.isNotBlank()) {
            MarkdownMathParser.parse(block.rawContent)
        } else {
            emptyList()
        }
    }

    val textColor = MaterialTheme.colorScheme.onSurface
    val textColorArgb = textColor.toArgb()
    val cardBg = if (isSelected) {
        if (isDarkPaper) Color(0xCC161922) else Color(0xE6FFFFFF)
    } else {
        Color.Transparent
    }
    val borderStroke = when {
        isSelected -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        block.placement == BlockPlacement.FLOATING -> BorderStroke(
            0.75.dp,
            textColor.copy(alpha = 0.16f)
        )
        else -> null
    }

    val blockWidthDp = with(density) { (dragWidthPt * scalePxPerPt).toDp() }
    val blockHeightMinDp = with(density) { (dragHeightPt * scalePxPerPt).toDp() }

    val positionModifier = if (block.placement == BlockPlacement.FLOATING) {
        modifier
            .offset {
                IntOffset(
                    x = (dragXPt * scalePxPerPt).roundToInt(),
                    y = (dragYPt * scalePxPerPt).roundToInt()
                )
            }
            .width(blockWidthDp)
            .heightIn(min = blockHeightMinDp)
    } else {
        modifier.fillMaxWidth()
    }

    Column(modifier = positionModifier) {
        if (isSelected && isInteractive) {
            BlockFloatingActionBar(
                block = block,
                onToggleEditRaw = onToggleEditRaw,
                onCropImage = onCropImage,
                onRotateImage = onRotateImage,
                onTogglePlacement = onTogglePlacement,
                onBringToFront = onBringToFront,
                onCopyAll = {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("Notebringer Block", block.rawContent))
                },
                onDuplicate = onDuplicate,
                onMoveToPreviousPage = onMoveToPreviousPage,
                onMoveToNextPage = onMoveToNextPage,
                onDelete = onDelete
            )
            Spacer(modifier = Modifier.height(4.dp))
        }

        Surface(
            color = cardBg,
            border = borderStroke,
            shape = MaterialTheme.shapes.small,
            onClick = {
                if (isInteractive) {
                    onSelect()
                }
            },
            enabled = isInteractive
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Dedicated drag handle bar for FLOATING blocks when selected
                    if (isSelected && isInteractive && block.placement == BlockPlacement.FLOATING) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f))
                                .pointerInput(block.id, scalePxPerPt, pageWidthPt, pageHeightPt) {
                                    detectDragGestures(
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            val dxPt = dragAmount.x / scalePxPerPt.coerceAtLeast(1e-4f)
                                            val dyPt = dragAmount.y / scalePxPerPt.coerceAtLeast(1e-4f)
                                            dragXPt = (dragXPt + dxPt)
                                                .coerceIn(0f, (pageWidthPt - dragWidthPt).coerceAtLeast(0f))
                                            // Keep the drag in document-flow points. The canvas resolves
                                            // the destination page when the gesture ends.
                                            dragYPt = (dragYPt + dyPt).coerceAtLeast(-dragHeightPt)
                                        },
                                        onDragEnd = {
                                            onTransformCommitted(dragXPt, dragYPt, dragWidthPt, dragHeightPt)
                                        },
                                        onDragCancel = {
                                            dragXPt = block.xPt
                                            dragYPt = block.yPt
                                        }
                                    )
                                }
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DragHandle,
                                contentDescription = "Drag block",
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = when (block.type) {
                                    ContentBlockType.IMAGE -> "IMAGE"
                                    ContentBlockType.TEXT_BOX -> "TEXT"
                                    ContentBlockType.AI_MARKDOWN -> block.sourceApp ?: "AI BLOCK"
                                    ContentBlockType.AUDIO_MARKER -> "AUDIO"
                                },
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = if (block.type == ContentBlockType.IMAGE) 4.dp else 10.dp,
                                vertical = if (block.type == ContentBlockType.IMAGE) 4.dp else 8.dp
                            )
                    ) {
                        if (block.type == ContentBlockType.IMAGE) {
                            val targetH = with(density) { (dragHeightPt * scalePxPerPt).toDp() }
                                .coerceAtLeast(48.dp)
                            if (imageFile != null && imageFile.isFile) {
                                var isImageLoading by remember(imageFile, imageMetadata) { mutableStateOf(true) }
                                var isImageError by remember(imageFile, imageMetadata) { mutableStateOf(false) }
                                val imageRequest = remember(imageFile, imageMetadata) {
                                    ImageRequest.Builder(context)
                                        .data(imageFile)
                                        .transformations(ImageBlockCoilTransformation(imageMetadata))
                                        .memoryCacheKey("${imageFile.absolutePath}:${imageFile.lastModified()}:${imageMetadata.encodeJson()}")
                                        .diskCachePolicy(CachePolicy.DISABLED)
                                        .crossfade(false)
                                        .build()
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(targetH),
                                    contentAlignment = Alignment.Center
                                ) {
                                    AsyncImage(
                                        model = imageRequest,
                                        contentDescription = "Inserted image",
                                        contentScale = ContentScale.Fit,
                                        onLoading = {
                                            isImageLoading = true
                                            isImageError = false
                                        },
                                        onSuccess = {
                                            isImageLoading = false
                                            isImageError = false
                                        },
                                        onError = {
                                            isImageLoading = false
                                            isImageError = true
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (isImageLoading) {
                                        Text(
                                            text = "Loading image…",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = textColor.copy(alpha = 0.6f)
                                        )
                                    } else if (isImageError) {
                                        Text(
                                            text = "Unable to display image",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(targetH),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Image missing",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = textColor.copy(alpha = 0.6f)
                                    )
                                }
                            }
                        } else if (block.isEditingRaw) {
                            val activeSlashQuery = remember(draftFieldValue) {
                                SlashCommandEngine.detectActiveQuery(
                                    text = draftFieldValue.text,
                                    cursorIndex = draftFieldValue.selection.start
                                )
                            }
                            val filteredSlashCommands = remember(activeSlashQuery?.query) {
                                if (activeSlashQuery != null) {
                                    SlashCommandEngine.filterCommands(activeSlashQuery.query)
                                } else {
                                    emptyList()
                                }
                            }
                            val activeWikiQuery = remember(draftFieldValue, activeSlashQuery) {
                                if (activeSlashQuery == null) {
                                    SlashCommandEngine.detectActiveWikiLinkQuery(
                                        text = draftFieldValue.text,
                                        cursorIndex = draftFieldValue.selection.start
                                    )
                                } else {
                                    null
                                }
                            }
                            val matchingWikiNotes = remember(activeWikiQuery?.query, availableWikiLinkNotes, currentNoteId) {
                                if (activeWikiQuery != null) {
                                    SlashCommandEngine.filterWikiLinkCandidates(
                                        notes = availableWikiLinkNotes,
                                        currentNoteId = currentNoteId,
                                        query = activeWikiQuery.query
                                    )
                                } else {
                                    emptyList()
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    OutlinedTextField(
                                        value = draftFieldValue,
                                        onValueChange = { updated ->
                                            draftFieldValue = updated
                                        },
                                        placeholder = {
                                            Text(
                                                text = if (block.type == ContentBlockType.TEXT_BOX) {
                                                    "Type text or / for commands…"
                                                } else {
                                                    "Edit Markdown / LaTeX or type /…"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = textColor.copy(alpha = 0.45f)
                                            )
                                        },
                                        textStyle = TextStyle(
                                            fontFamily = if (block.type == ContentBlockType.TEXT_BOX) {
                                                FontFamily.Default
                                            } else {
                                                FontFamily.Monospace
                                            },
                                            fontSize = if (block.type == ContentBlockType.TEXT_BOX) 14.5.sp else 12.5.sp,
                                            color = textColor
                                        ),
                                        maxLines = 14,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 96.dp, max = 300.dp)
                                            .focusRequester(textFocusRequester)
                                    )

                                    if (isInteractive && activeSlashQuery != null && filteredSlashCommands.isNotEmpty()) {
                                        Popup(
                                            alignment = Alignment.TopStart,
                                            properties = PopupProperties(
                                                focusable = false,
                                                clippingEnabled = true
                                            )
                                        ) {
                                            Surface(
                                                shape = MaterialTheme.shapes.medium,
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                tonalElevation = 6.dp,
                                                shadowElevation = 8.dp,
                                                border = BorderStroke(
                                                    1.dp,
                                                    MaterialTheme.colorScheme.outlineVariant
                                                ),
                                                modifier = Modifier
                                                    .width(256.dp)
                                                    .heightIn(max = 220.dp)
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .verticalScroll(rememberScrollState())
                                                        .padding(vertical = 4.dp)
                                                ) {
                                                    filteredSlashCommands.forEachIndexed { idx, cmd ->
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .clickable {
                                                                    if (cmd.id == SlashCommandId.LINK) {
                                                                        onRequestSlashLinkPicker(activeSlashQuery)
                                                                    } else {
                                                                        val applied = SlashCommandEngine.applyCommand(
                                                                            text = draftFieldValue.text,
                                                                            activeQuery = activeSlashQuery,
                                                                            commandId = cmd.id,
                                                                            todayIsoDate = LocalDate.now().toString()
                                                                        )
                                                                        draftFieldValue = TextFieldValue(
                                                                            text = applied.newText,
                                                                            selection = TextRange(applied.newCursorIndex)
                                                                        )
                                                                        onRawContentChange(applied.newText)
                                                                    }
                                                                }
                                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            Surface(
                                                                shape = MaterialTheme.shapes.extraSmall,
                                                                color = MaterialTheme.colorScheme.primaryContainer
                                                            ) {
                                                                Text(
                                                                    text = "/${cmd.trigger}",
                                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                                        fontFamily = FontFamily.Monospace,
                                                                        fontWeight = FontWeight.SemiBold
                                                                    ),
                                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                                )
                                                            }
                                                            Column(modifier = Modifier.weight(1f)) {
                                                                Text(
                                                                    text = cmd.title,
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    fontWeight = FontWeight.Medium
                                                                )
                                                                Text(
                                                                    text = cmd.subtitle,
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                                )
                                                            }
                                                        }
                                                        if (idx < filteredSlashCommands.lastIndex) {
                                                            HorizontalDivider(
                                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } else if (isInteractive && activeWikiQuery != null) {
                                        val rawTypedTitle = activeWikiQuery.query.trim()
                                        val hasExactMatch = matchingWikiNotes.any {
                                            it.title.equals(rawTypedTitle, ignoreCase = true)
                                        }
                                        if (matchingWikiNotes.isNotEmpty() || rawTypedTitle.isNotEmpty()) {
                                            Popup(
                                                alignment = Alignment.TopStart,
                                                properties = PopupProperties(
                                                    focusable = false,
                                                    clippingEnabled = true
                                                )
                                            ) {
                                                Surface(
                                                    shape = MaterialTheme.shapes.medium,
                                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    tonalElevation = 6.dp,
                                                    shadowElevation = 8.dp,
                                                    border = BorderStroke(
                                                        1.dp,
                                                        MaterialTheme.colorScheme.outlineVariant
                                                    ),
                                                    modifier = Modifier
                                                        .width(268.dp)
                                                        .heightIn(max = 220.dp)
                                                ) {
                                                    Column(
                                                        modifier = Modifier
                                                            .verticalScroll(rememberScrollState())
                                                            .padding(vertical = 4.dp)
                                                    ) {
                                                        Text(
                                                            text = "Link to note [[…]]",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                        )
                                                        matchingWikiNotes.forEachIndexed { idx, candidate ->
                                                            Row(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .clickable {
                                                                        val applied = SlashCommandEngine.applyWikiLinkSelection(
                                                                            text = draftFieldValue.text,
                                                                            activeQuery = activeWikiQuery,
                                                                            targetTitle = candidate.title
                                                                        )
                                                                        draftFieldValue = TextFieldValue(
                                                                            text = applied.newText,
                                                                            selection = TextRange(applied.newCursorIndex)
                                                                        )
                                                                        onRawContentChange(applied.newText)
                                                                    }
                                                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Outlined.Description,
                                                                    contentDescription = null,
                                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.size(16.dp)
                                                                )
                                                                Text(
                                                                    text = candidate.title.ifBlank { "Untitled" },
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                            }
                                                            if (idx < matchingWikiNotes.lastIndex || (!hasExactMatch && rawTypedTitle.isNotEmpty())) {
                                                                HorizontalDivider(
                                                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                                                )
                                                            }
                                                        }
                                                        if (!hasExactMatch && rawTypedTitle.isNotEmpty()) {
                                                            Row(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .clickable {
                                                                        val applied = SlashCommandEngine.applyWikiLinkSelection(
                                                                            text = draftFieldValue.text,
                                                                            activeQuery = activeWikiQuery,
                                                                            targetTitle = rawTypedTitle
                                                                        )
                                                                        draftFieldValue = TextFieldValue(
                                                                            text = applied.newText,
                                                                            selection = TextRange(applied.newCursorIndex)
                                                                        )
                                                                        onRawContentChange(applied.newText)
                                                                    }
                                                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Outlined.Description,
                                                                    contentDescription = null,
                                                                    tint = MaterialTheme.colorScheme.primary,
                                                                    modifier = Modifier.size(16.dp)
                                                                )
                                                                Text(
                                                                    text = "Insert [[$rawTypedTitle]]",
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    fontWeight = FontWeight.Medium,
                                                                    color = MaterialTheme.colorScheme.primary,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = if (block.type == ContentBlockType.TEXT_BOX) {
                                        Arrangement.End
                                    } else {
                                        Arrangement.SpaceBetween
                                    }
                                ) {
                                    if (block.type != ContentBlockType.TEXT_BOX) {
                                        TextButton(
                                            onClick = {
                                                val normalized = AiClipboardNormalizer.normalize(draftFieldValue.text).markdown
                                                draftFieldValue = TextFieldValue(
                                                    text = normalized,
                                                    selection = TextRange(normalized.length)
                                                )
                                                onRawContentChange(normalized)
                                                onNormalizeRawLatex()
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.AutoFixHigh,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Normalize LaTeX")
                                        }
                                    }
                                    TextButton(onClick = onToggleEditRaw) {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Done")
                                    }
                                }
                            }
                        } else if (block.type == ContentBlockType.TEXT_BOX) {
                            if (block.rawContent.isBlank()) {
                                Text(
                                    text = "Tap to type text",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textColor.copy(alpha = 0.55f)
                                )
                            } else {
                                val textBoxInlines = remember(block.rawContent) {
                                    MarkdownMathParser.parseInlines(block.rawContent)
                                }
                                InlineMarkdownText(
                                    inlines = textBoxInlines,
                                    textColor = textColor,
                                    textColorArgb = textColorArgb,
                                    fontSizeSp = 14.5f,
                                    onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
                                    smartLinksEnabled = smartLinksEnabled,
                                    onSmartLinkClick = { link ->
                                        SmartLinkIntentHelper.openSmartLink(context, link, onSmartLinkError)
                                    },
                                    onOpenWikiLink = onOpenWikiLink
                                )
                            }
                        } else if (parsedBlocks.isEmpty()) {
                            Text(
                                text = "Tap Edit to type text or Markdown/LaTeX",
                                style = MaterialTheme.typography.bodySmall,
                                color = textColor.copy(alpha = 0.55f)
                            )
                        } else {
                            MarkdownDocumentView(
                                blocks = parsedBlocks,
                                isDarkPaper = isDarkPaper,
                                textColor = textColor,
                                textColorArgb = textColorArgb,
                                widthBucketPt = dragWidthPt.roundToInt(),
                                onToggleTaskCheckbox = onToggleTaskCheckbox,
                                smartLinksEnabled = smartLinksEnabled,
                                onSmartLinkError = onSmartLinkError,
                                onOpenWikiLink = onOpenWikiLink
                            )
                        }
                    }
                }

                // Bottom-right resize handle for FLOATING blocks
                if (isSelected && isInteractive && block.placement == BlockPlacement.FLOATING) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(3.dp)
                            .size(40.dp)
                            .pointerInput(block.id, scalePxPerPt, pageWidthPt, pageHeightPt) {
                                detectDragGestures(
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        val dwPt = dragAmount.x / scalePxPerPt.coerceAtLeast(1e-4f)
                                        val dhPt = dragAmount.y / scalePxPerPt.coerceAtLeast(1e-4f)
                                        val maxWidth = (pageWidthPt - dragXPt).coerceAtLeast(MIN_BLOCK_WIDTH_PT)
                                        val maxHeight = (pageHeightPt - dragYPt).coerceAtLeast(MIN_BLOCK_HEIGHT_PT)
                                        if (block.type == ContentBlockType.IMAGE) {
                                            val aspect = (block.widthPt / block.heightPt.coerceAtLeast(1f)).coerceAtLeast(0.01f)
                                            val proposedWidth = (dragWidthPt + dwPt).coerceIn(
                                                MIN_BLOCK_WIDTH_PT,
                                                minOf(maxWidth, maxHeight * aspect)
                                            )
                                            dragWidthPt = proposedWidth
                                            dragHeightPt = proposedWidth / aspect
                                        } else {
                                            dragWidthPt = (dragWidthPt + dwPt).coerceIn(MIN_BLOCK_WIDTH_PT, maxWidth)
                                            dragHeightPt = (dragHeightPt + dhPt).coerceIn(MIN_BLOCK_HEIGHT_PT, maxHeight)
                                        }
                                    },
                                    onDragEnd = {
                                        onTransformCommitted(dragXPt, dragYPt, dragWidthPt, dragHeightPt)
                                    },
                                    onDragCancel = {
                                        dragWidthPt = block.widthPt
                                        dragHeightPt = block.heightPt
                                    }
                                )
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.OpenInFull,
                                contentDescription = "Resize block",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockFloatingActionBar(
    block: ContentBlockEntity,
    onToggleEditRaw: () -> Unit,
    onCropImage: () -> Unit,
    onRotateImage: () -> Unit,
    onTogglePlacement: () -> Unit,
    onBringToFront: () -> Unit,
    onCopyAll: () -> Unit,
    onDuplicate: () -> Unit,
    onMoveToPreviousPage: () -> Unit,
    onMoveToNextPage: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (block.type == ContentBlockType.IMAGE) {
                IconButton(onClick = onMoveToPreviousPage, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.ChevronLeft, contentDescription = "Move to previous page", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onMoveToNextPage, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.ChevronRight, contentDescription = "Move to next page", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onCropImage, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Crop,
                        contentDescription = "Crop image",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onRotateImage, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Rotate90DegreesCw,
                        contentDescription = "Rotate 90°",
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                IconButton(onClick = onToggleEditRaw, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = if (block.isEditingRaw) Icons.Outlined.Check else Icons.Outlined.Edit,
                        contentDescription = if (block.isEditingRaw) "Done editing" else "Edit Markdown/LaTeX",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(onClick = onTogglePlacement, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Outlined.ViewAgenda,
                    contentDescription = if (block.placement == BlockPlacement.FLOATING) "Dock to Flow" else "Undock as Floating",
                    modifier = Modifier.size(18.dp)
                )
            }
            if (block.placement == BlockPlacement.FLOATING) {
                IconButton(onClick = onBringToFront, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.FlipToFront,
                        contentDescription = "Bring to front",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (block.type != ContentBlockType.IMAGE) {
                IconButton(onClick = onCopyAll, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = "Copy all text",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(onClick = onDuplicate, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Outlined.FileCopy,
                    contentDescription = "Duplicate block",
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Delete block",
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

private const val MIN_BLOCK_WIDTH_PT = 120f
private const val MIN_BLOCK_HEIGHT_PT = 64f
