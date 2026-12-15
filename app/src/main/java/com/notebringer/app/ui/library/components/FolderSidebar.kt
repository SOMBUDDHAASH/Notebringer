package com.notebringer.app.ui.library.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.FolderEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.domain.model.BranchTreeNode
import com.notebringer.app.domain.model.FolderTreeNode
import com.notebringer.app.domain.model.LibraryFilter
import com.notebringer.app.domain.model.NoteTreeNode

@Composable
fun FolderSidebar(
    activeFilter: LibraryFilter,
    folderTree: List<FolderTreeNode>,
    expandedFolderIds: Set<String>,
    flatFolders: List<FolderEntity> = emptyList(),
    branchTree: List<BranchTreeNode> = emptyList(),
    savedSearchNoteIds: Set<String> = emptySet(),
    noteHierarchyTree: List<NoteTreeNode> = emptyList(),
    expandedNoteIds: Set<String> = emptySet(),
    trashCount: Int,
    onSelectFilter: (LibraryFilter) -> Unit,
    onToggleFolderExpanded: (String) -> Unit,
    onToggleBranchExpanded: (branchId: String, currentlyExpanded: Boolean) -> Unit = { _, _ -> },
    onToggleNoteExpanded: (String) -> Unit = {},
    onOpenNoteFromTree: (noteId: String, branchId: String?) -> Unit = { _, _ -> },
    onCreateSubNoteFromTree: (NoteEntity) -> Unit = {},
    onCloneNoteFromTree: (NoteEntity) -> Unit = {},
    onMoveBranchFromTree: (BranchEntity) -> Unit = {},
    onRenameNoteFromTree: (NoteEntity) -> Unit = {},
    onRemoveBranchOrTrashFromTree: (BranchTreeNode) -> Unit = {},
    onCreateFolder: (parentId: String?) -> Unit,
    onRenameFolder: (FolderEntity) -> Unit,
    onMoveFolder: (FolderEntity) -> Unit,
    onTrashFolder: (FolderEntity) -> Unit,
    onOpenTrash: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visibleBranchNodes = remember(branchTree) {
        flattenVisibleBranchTree(branchTree)
    }
    val folderColorMap = remember(flatFolders) {
        flatFolders.associate { it.id to it.colorArgb }
    }

    Surface(
        modifier = modifier.fillMaxHeight(),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.fillMaxHeight()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Notebringer",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = { onCreateFolder(null) }) {
                    Icon(
                        imageVector = Icons.Outlined.CreateNewFolder,
                        contentDescription = "New root folder"
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item(key = "nav_all") {
                    SidebarNavItem(
                        label = "All Notes",
                        icon = Icons.Outlined.Description,
                        selected = activeFilter == LibraryFilter.AllNotes,
                        onClick = { onSelectFilter(LibraryFilter.AllNotes) }
                    )
                }
                item(key = "nav_favorites") {
                    SidebarNavItem(
                        label = "Favorites",
                        icon = Icons.Outlined.StarOutline,
                        selected = activeFilter == LibraryFilter.Favorites,
                        onClick = { onSelectFilter(LibraryFilter.Favorites) }
                    )
                }
                item(key = "nav_uncategorized") {
                    SidebarNavItem(
                        label = "Uncategorized",
                        icon = Icons.Outlined.FolderOff,
                        selected = activeFilter == LibraryFilter.Uncategorized,
                        onClick = { onSelectFilter(LibraryFilter.Uncategorized) }
                    )
                }

                item(key = "unified_tree_header") {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text(
                        text = "NOTE TREE",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }

                if (visibleBranchNodes.isEmpty()) {
                    item(key = "unified_tree_empty") {
                        Text(
                            text = "No folders or notes yet. Tap + to organize your vault.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                } else {
                    items(visibleBranchNodes, key = { it.branch.branchId }) { node ->
                        val isSavedSearch = node.note.id in savedSearchNoteIds
                        val isSelectedBranch = activeFilter == LibraryFilter.Branch(node.note.id) ||
                            activeFilter == LibraryFilter.Folder(node.note.id) ||
                            activeFilter == LibraryFilter.SavedSearch(node.note.id)
                        UnifiedBranchRow(
                            node = node,
                            folderColorArgb = folderColorMap[node.note.id],
                            isSavedSearch = isSavedSearch,
                            isSelected = isSelectedBranch,
                            onPrimaryClick = {
                                when {
                                    isSavedSearch -> onSelectFilter(LibraryFilter.SavedSearch(node.note.id))
                                    node.note.isFolder -> onSelectFilter(LibraryFilter.Branch(node.note.id))
                                    else -> onOpenNoteFromTree(node.note.id, node.branch.branchId)
                                }
                            },
                            onToggleExpand = {
                                onToggleBranchExpanded(node.branch.branchId, node.branch.isExpanded)
                            },
                            onOpenNote = {
                                onOpenNoteFromTree(node.note.id, node.branch.branchId)
                            },
                            onFilterChildren = {
                                onSelectFilter(LibraryFilter.Branch(node.note.id))
                            },
                            onCreateSubNote = { onCreateSubNoteFromTree(node.note) },
                            onCreateSubFolder = { onCreateFolder(node.note.id) },
                            onCloneNote = { onCloneNoteFromTree(node.note) },
                            onMoveBranch = { onMoveBranchFromTree(node.branch) },
                            onRename = { onRenameNoteFromTree(node.note) },
                            onRemoveOrTrash = { onRemoveBranchOrTrashFromTree(node) }
                        )
                    }
                }
            }

            HorizontalDivider()
            NavigationDrawerItem(
                label = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Trash")
                        if (trashCount > 0) {
                            Badge { Text(trashCount.toString()) }
                        }
                    }
                },
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null
                    )
                },
                selected = false,
                onClick = onOpenTrash,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                colors = NavigationDrawerItemDefaults.colors(
                    unselectedContainerColor = Color.Transparent
                )
            )
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun SidebarNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    NavigationDrawerItem(
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        icon = { Icon(icon, contentDescription = null) },
        selected = selected,
        onClick = onClick,
        modifier = Modifier.height(44.dp),
        colors = NavigationDrawerItemDefaults.colors(
            unselectedContainerColor = Color.Transparent
        )
    )
}

@Composable
private fun UnifiedBranchRow(
    node: BranchTreeNode,
    folderColorArgb: Int?,
    isSavedSearch: Boolean,
    isSelected: Boolean,
    onPrimaryClick: () -> Unit,
    onToggleExpand: () -> Unit,
    onOpenNote: () -> Unit,
    onFilterChildren: () -> Unit,
    onCreateSubNote: () -> Unit,
    onCreateSubFolder: () -> Unit,
    onCloneNote: () -> Unit,
    onMoveBranch: () -> Unit,
    onRename: () -> Unit,
    onRemoveOrTrash: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val indentDp = (node.depth.coerceAtMost(6) * 14).dp
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }

    val iconTint = when {
        isSavedSearch -> MaterialTheme.colorScheme.secondary
        node.note.isFolder && folderColorArgb != null -> Color(folderColorArgb)
        node.note.isFolder -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val rowIcon = when {
        isSavedSearch -> Icons.AutoMirrored.Outlined.ManageSearch
        node.note.isFolder -> Icons.Outlined.Folder
        !node.note.sourcePdfRelativePath.isNullOrBlank() -> Icons.Outlined.PictureAsPdf
        node.depth > 0 -> Icons.Outlined.SubdirectoryArrowRight
        else -> Icons.Outlined.Description
    }
    val displayTitle = buildString {
        node.branch.prefix?.takeIf { it.isNotBlank() }?.let { p ->
            append("[")
            append(p)
            append("] ")
        }
        append(node.note.title.ifBlank { "Untitled" })
    }

    Surface(
        color = containerColor,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPrimaryClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp + indentDp, end = 2.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (node.children.isNotEmpty()) {
                IconButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = if (node.branch.isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = if (node.branch.isExpanded) "Collapse branch" else "Expand branch",
                        modifier = Modifier.size(17.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(26.dp))
            }

            Icon(
                imageVector = rowIcon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (isSelected || node.note.isFolder) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (node.cloneCount > 1) {
                Surface(
                    shape = MaterialTheme.shapes.extraSmall,
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.padding(horizontal = 3.dp)
                ) {
                    Text(
                        text = "×${node.cloneCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "Branch options",
                        modifier = Modifier.size(15.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Open in Editor") },
                        onClick = {
                            menuExpanded = false
                            onOpenNote()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Show Children in Library") },
                        onClick = {
                            menuExpanded = false
                            onFilterChildren()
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
                        text = { Text("New Subfolder") },
                        onClick = {
                            menuExpanded = false
                            onCreateSubFolder()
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
                        text = { Text("Move Branch...") },
                        onClick = {
                            menuExpanded = false
                            onMoveBranch()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(if (node.cloneCount > 1) "Remove This Clone" else "Move to Trash")
                        },
                        onClick = {
                            menuExpanded = false
                            onRemoveOrTrash()
                        }
                    )
                }
            }
        }
    }
}

private fun flattenVisibleBranchTree(
    nodes: List<BranchTreeNode>
): List<BranchTreeNode> = buildList {
    fun visit(list: List<BranchTreeNode>) {
        for (node in list) {
            add(node)
            if (node.branch.isExpanded && node.children.isNotEmpty()) {
                visit(node.children)
            }
        }
    }
    visit(nodes)
}
