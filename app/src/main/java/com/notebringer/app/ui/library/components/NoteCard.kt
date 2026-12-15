package com.notebringer.app.ui.library.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.notebringer.app.data.local.entity.NoteWithTags
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.storage.VaultStorageManager
import java.io.File
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NoteCard(
    item: NoteWithTags,
    isGridView: Boolean,
    cloneCount: Int = 1,
    isSavedSearch: Boolean = false,
    onOpen: () -> Unit,
    onOpenInEditor: () -> Unit = onOpen,
    onRename: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleLock: () -> Unit,
    onMoveToFolder: () -> Unit,
    onCreateSubNote: () -> Unit = {},
    onCloneNote: () -> Unit = {},
    onManageTags: () -> Unit,
    onExportToPdf: () -> Unit = {},
    onMoveToTrash: () -> Unit,
    modifier: Modifier = Modifier
) {
    val note = item.note
    var menuExpanded by remember { mutableStateOf(false) }
    val formattedDate = remember(note.updatedAt) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(note.updatedAt))
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            if (isGridView) {
                NotePreviewCover(
                    isLocked = note.isLocked,
                    isSavedSearch = isSavedSearch,
                    hasPdf = note.sourcePdfRelativePath != null,
                    thumbnailRelativePath = note.thumbnailRelativePath,
                    updatedAt = note.updatedAt,
                    snippet = note.plainTextCache,
                    templateLabel = note.defaultTemplate.displayName,
                    pageMode = note.pageMode
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isSavedSearch) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ManageSearch,
                        contentDescription = "Saved search",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(18.dp)
                    )
                }
                Text(
                    text = note.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (note.isPinned) {
                    Icon(
                        imageVector = Icons.Filled.PushPin,
                        contentDescription = "Pinned",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(horizontal = 2.dp)
                            .size(16.dp)
                    )
                }
                if (note.isFavorite) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = "Favorite",
                        tint = Color(0xFFF59E0B),
                        modifier = Modifier
                            .padding(horizontal = 2.dp)
                            .size(16.dp)
                    )
                }
                if (note.isLocked) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = "Locked",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(horizontal = 2.dp)
                            .size(16.dp)
                    )
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "Note options",
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        if (isSavedSearch) {
                            DropdownMenuItem(
                                text = { Text("Open Dynamic Results") },
                                onClick = {
                                    menuExpanded = false
                                    onOpen()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Open in Editor") },
                                onClick = {
                                    menuExpanded = false
                                    onOpenInEditor()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (note.isPinned) "Unpin" else "Pin to Top") },
                            onClick = {
                                menuExpanded = false
                                onTogglePin()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (note.isFavorite) "Remove Favorite" else "Add to Favorites") },
                            onClick = {
                                menuExpanded = false
                                onToggleFavorite()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (note.isLocked) "Unlock Note" else "Lock Note") },
                            onClick = {
                                menuExpanded = false
                                onToggleLock()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Move to Folder") },
                            onClick = {
                                menuExpanded = false
                                onMoveToFolder()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New Sub-Note") },
                            onClick = {
                                menuExpanded = false
                                onCreateSubNote()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Clone to...") },
                            onClick = {
                                menuExpanded = false
                                onCloneNote()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Manage Tags") },
                            onClick = {
                                menuExpanded = false
                                onManageTags()
                            }
                        )
                        if (!note.isLocked) {
                            DropdownMenuItem(
                                text = { Text("Export to PDF") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.PictureAsPdf,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onExportToPdf()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Move to Trash") },
                            onClick = {
                                menuExpanded = false
                                onMoveToTrash()
                            }
                        )
                    }
                }
            }

            if (!isGridView) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (note.isLocked) {
                        "Locked note preview hidden"
                    } else if (isSavedSearch) {
                        "Saved Search • Tap to view live matches"
                    } else {
                        note.plainTextCache.ifBlank {
                            "${note.defaultTemplate.displayName} • ${
                                if (note.pageMode == PageMode.PAGED) note.defaultPageSize.displayName else "Infinite"
                            }"
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formattedDate,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (cloneCount > 1) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = "Cloned ×$cloneCount",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (item.tags.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    item.tags.take(4).forEach { tag ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = Color(tag.colorArgb).copy(alpha = 0.16f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Color(tag.colorArgb))
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = tag.name,
                                    style = MaterialTheme.typography.labelSmall,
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

@Composable
private fun NotePreviewCover(
    isLocked: Boolean,
    isSavedSearch: Boolean,
    hasPdf: Boolean,
    thumbnailRelativePath: String?,
    updatedAt: Long,
    snippet: String,
    templateLabel: String,
    pageMode: PageMode
) {
    val context = LocalContext.current
    val thumbFile = remember(thumbnailRelativePath, isLocked, updatedAt) {
        if (isLocked || thumbnailRelativePath.isNullOrBlank()) {
            null
        } else {
            runCatching {
                val vaultRoot = File(context.filesDir, VaultStorageManager.VAULT_DIR_NAME).canonicalFile
                val candidate = File(vaultRoot, thumbnailRelativePath).canonicalFile
                if (candidate.path.startsWith(vaultRoot.path + File.separator) && candidate.isFile) {
                    candidate
                } else {
                    null
                }
            }.getOrNull()
        }
    }
    var thumbLoadFailed by remember(thumbFile, updatedAt) { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(104.dp),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        if (isLocked) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = "Locked thumbnail masked",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Preview Locked",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else if (isSavedSearch) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ManageSearch,
                    contentDescription = "Saved search",
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Saved Search",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        } else if (thumbFile != null && !thumbLoadFailed) {
            Box(modifier = Modifier.fillMaxSize()) {
                val imageRequest = remember(thumbFile, updatedAt) {
                    ImageRequest.Builder(context)
                        .data(thumbFile)
                        .bitmapConfig(Bitmap.Config.RGB_565)
                        .memoryCacheKey("${thumbFile.absolutePath}:$updatedAt")
                        .diskCachePolicy(CachePolicy.DISABLED)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = imageRequest,
                    contentDescription = "Note preview",
                    contentScale = ContentScale.Crop,
                    onError = { thumbLoadFailed = true },
                    modifier = Modifier.fillMaxSize()
                )
                if (hasPdf) {
                    Icon(
                        imageVector = Icons.Outlined.PictureAsPdf,
                        contentDescription = "PDF-backed note",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(16.dp)
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = "$templateLabel • ${if (pageMode == PageMode.PAGED) "Paged" else "Scroll"}",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (hasPdf) {
                            Icon(
                                imageVector = Icons.Outlined.PictureAsPdf,
                                contentDescription = "PDF-backed note",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = snippet.ifBlank { "Blank canvas ready for ink & AI blocks" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
