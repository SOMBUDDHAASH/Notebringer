package com.notebringer.app.ui.editor.blocks

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.FlipToFront
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Rotate90DegreesCw
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.markdown.AiClipboardNormalizer
import com.notebringer.app.data.markdown.MarkdownInline
import com.notebringer.app.data.markdown.MarkdownMathParser
import com.notebringer.app.data.markdown.SmartLinkIntentHelper
import com.notebringer.app.data.media.ImageBlockMetadata
import com.notebringer.app.data.media.ImageTransformRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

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
    var draftRawText by remember(block.id, block.rawContent, block.isEditingRaw) {
        mutableStateOf(block.rawContent)
    }

    val imageMetadata = remember(block.metadataJson) {
        ImageBlockMetadata.decodeOrDefault(block.metadataJson)
    }
    val imageBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        block.id,
        block.type,
        block.assetRelativePath,
        imageMetadata
    ) {
        value = if (block.type == ContentBlockType.IMAGE && !block.assetRelativePath.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                val file = File(File(context.filesDir, VaultStorageManager.VAULT_DIR_NAME), block.assetRelativePath)
                if (file.isFile) {
                    ImageTransformRenderer.decodeTransformedBitmap(
                        filePath = file.absolutePath,
                        metadata = imageMetadata,
                        maxLongestEdgePx = 1280
                    )?.asImageBitmap()
                } else {
                    null
                }
            }
        } else {
            null
        }
    }

    val parsedBlocks = remember(block.rawContent, block.type) {
        if (block.type == ContentBlockType.AI_MARKDOWN || block.rawContent.isNotBlank()) {
            MarkdownMathParser.parse(block.rawContent)
        } else {
            emptyList()
        }
    }

    val textColor = if (isDarkPaper) Color(0xFFF1F5F9) else Color(0xFF111827)
    val textColorArgb = if (isDarkPaper) 0xFFF1F5F9.toInt() else 0xFF111827.toInt()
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
                onDelete = onDelete
            )
            Spacer(modifier = Modifier.height(4.dp))
        }

        Surface(
            color = cardBg,
            border = borderStroke,
            shape = MaterialTheme.shapes.small,
            onClick = { if (isInteractive) onSelect() },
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
                                            dragYPt = (dragYPt + dyPt)
                                                .coerceIn(0f, (pageHeightPt - 40f).coerceAtLeast(0f))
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
                            val bmp = imageBitmap
                            if (bmp != null) {
                                val targetH = with(density) { (dragHeightPt * scalePxPerPt).toDp() }
                                Image(
                                    bitmap = bmp,
                                    contentDescription = "Inserted image",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(targetH.coerceAtLeast(32.dp))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(with(density) { (dragHeightPt * scalePxPerPt).toDp() }.coerceAtLeast(48.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Loading image…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = textColor.copy(alpha = 0.6f)
                                    )
                                }
                            }
                        } else if (block.isEditingRaw) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = draftRawText,
                                    onValueChange = { updated ->
                                        draftRawText = updated
                                        onRawContentChange(updated)
                                    },
                                    textStyle = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.5.sp,
                                        color = textColor
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 96.dp, max = 300.dp)
                                        .verticalScroll(rememberScrollState())
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    TextButton(
                                        onClick = {
                                            val normalized = AiClipboardNormalizer.normalize(draftRawText).markdown
                                            draftRawText = normalized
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
                                    text = "Tap Edit to type text",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textColor.copy(alpha = 0.55f)
                                )
                            } else {
                                InlineMarkdownText(
                                    inlines = listOf(MarkdownInline.Text(block.rawContent)),
                                    textColor = textColor,
                                    textColorArgb = textColorArgb,
                                    fontSizeSp = 14.5f,
                                    onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
                                    smartLinksEnabled = smartLinksEnabled,
                                    onSmartLinkClick = { link ->
                                        SmartLinkIntentHelper.openSmartLink(context, link, onSmartLinkError)
                                    }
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
                                onSmartLinkError = onSmartLinkError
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
                            .size(22.dp)
                            .pointerInput(block.id, scalePxPerPt, pageWidthPt, pageHeightPt) {
                                detectDragGestures(
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        val dwPt = dragAmount.x / scalePxPerPt.coerceAtLeast(1e-4f)
                                        val dhPt = dragAmount.y / scalePxPerPt.coerceAtLeast(1e-4f)
                                        dragWidthPt = (dragWidthPt + dwPt)
                                            .coerceIn(MIN_BLOCK_WIDTH_PT, (pageWidthPt - dragXPt).coerceAtLeast(MIN_BLOCK_WIDTH_PT))
                                        dragHeightPt = (dragHeightPt + dhPt)
                                            .coerceIn(MIN_BLOCK_HEIGHT_PT, (pageHeightPt - dragYPt).coerceAtLeast(MIN_BLOCK_HEIGHT_PT))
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
