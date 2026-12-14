package com.notebringer.app.ui.library.components

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.MoreVert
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.local.entity.FolderEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.domain.model.FolderTreeNode
import com.notebringer.app.domain.model.LibraryFilter
import com.notebringer.app.domain.model.NoteTreeNode

@Composable
fun FolderSidebar(
    activeFilter: LibraryFilter,
    folderTree: List<FolderTreeNode>,
    expandedFolderIds: Set<String>,
    noteHierarchyTree: List<NoteTreeNode> = emptyList(),
    expandedNoteIds: Set<String> = emptySet(),
    trashCount: Int,
    onSelectFilter: (LibraryFilter) -> Unit,
    onToggleFolderExpanded: (String) -> Unit,
    onToggleNoteExpanded: (String) -> Unit = {},
    onOpenNoteFromTree: (String) -> Unit = {},
    onCreateSubNoteFromTree: (NoteEntity) -> Unit = {},
    onCreateFolder: (parentId: String?) -> Unit,
    onRenameFolder: (FolderEntity) -> Unit,
    onMoveFolder: (FolderEntity) -> Unit,
    onTrashFolder: (FolderEntity) -> Unit,
    onOpenTrash: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visibleNodes = remember(folderTree, expandedFolderIds) {
        flattenVisibleTree(folderTree, expandedFolderIds)
    }
    val visibleNoteNodes = remember(noteHierarchyTree, expandedNoteIds) {
        flattenVisibleNoteTree(noteHierarchyTree, expandedNoteIds)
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

                item(key = "folders_header") {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text(
                        text = "FOLDERS",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }

                if (visibleNodes.isEmpty()) {
                    item(key = "folders_empty") {
                        Text(
                            text = "No folders yet. Tap + to create nested folders.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                } else {
                    items(visibleNodes, key = { it.folder.id }) { node ->
                        FolderTreeRow(
                            node = node,
                            isSelected = activeFilter == LibraryFilter.Folder(node.folder.id),
                            isExpanded = node.folder.id in expandedFolderIds,
                            onSelect = { onSelectFilter(LibraryFilter.Folder(node.folder.id)) },
                            onToggleExpand = { onToggleFolderExpanded(node.folder.id) },
                            onCreateSubfolder = { onCreateFolder(node.folder.id) },
                            onRename = { onRenameFolder(node.folder) },
                            onMove = { onMoveFolder(node.folder) },
                            onMoveToTrash = { onTrashFolder(node.folder) }
                        )
                    }
                }

                if (visibleNoteNodes.isNotEmpty()) {
                    item(key = "note_tree_header") {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        Text(
                            text = "NOTE TREE",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                    items(visibleNoteNodes, key = { "note_tree_${it.note.id}" }) { node ->
                        NoteHierarchyRow(
                            node = node,
                            isExpanded = node.note.id in expandedNoteIds,
                            onToggleExpand = { onToggleNoteExpanded(node.note.id) },
                            onOpen = { onOpenNoteFromTree(node.note.id) },
                            onCreateSubNote = { onCreateSubNoteFromTree(node.note) }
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
private fun FolderTreeRow(
    node: FolderTreeNode,
    isSelected: Boolean,
    isExpanded: Boolean,
    onSelect: () -> Unit,
    onToggleExpand: () -> Unit,
    onCreateSubfolder: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onMoveToTrash: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val indentDp = (node.depth.coerceAtMost(6) * 14).dp
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }

    Surface(
        color = containerColor,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp + indentDp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (node.children.isNotEmpty()) {
                IconButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse folder" else "Expand folder",
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(28.dp))
            }

            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(Color(node.folder.colorArgb))
            )
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                tint = Color(node.folder.colorArgb),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = node.folder.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "Folder actions",
                        modifier = Modifier.size(16.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("New Subfolder") },
                        onClick = {
                            menuExpanded = false
                            onCreateSubfolder()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Rename / Color") },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Move Folder") },
                        onClick = {
                            menuExpanded = false
                            onMove()
                        }
                    )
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
    }
}

@Composable
private fun NoteHierarchyRow(
    node: NoteTreeNode,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpen: () -> Unit,
    onCreateSubNote: () -> Unit
) {
    val indentDp = (node.depth.coerceAtMost(6) * 14).dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = 6.dp + indentDp, end = 4.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (node.children.isNotEmpty()) {
            IconButton(
                onClick = onToggleExpand,
                modifier = Modifier.size(26.dp)
            ) {
                Icon(
                    imageVector = if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (isExpanded) "Collapse sub-notes" else "Expand sub-notes",
                    modifier = Modifier.size(16.dp)
                )
            }
        } else {
            Spacer(modifier = Modifier.width(26.dp))
        }
        Icon(
            imageVector = if (node.depth > 0) Icons.Outlined.SubdirectoryArrowRight else Icons.Outlined.Description,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = node.note.title.ifBlank { "Untitled" },
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onCreateSubNote,
            modifier = Modifier.size(26.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = "Add sub-note",
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

private fun flattenVisibleNoteTree(
    nodes: List<NoteTreeNode>,
    expandedIds: Set<String>
): List<NoteTreeNode> = buildList {
    fun visit(list: List<NoteTreeNode>) {
        for (node in list) {
            add(node)
            if (node.note.id in expandedIds && node.children.isNotEmpty()) {
                visit(node.children)
            }
        }
    }
    visit(nodes)
}

private fun flattenVisibleTree(
    nodes: List<FolderTreeNode>,
    expandedIds: Set<String>
): List<FolderTreeNode> = buildList {
    fun visit(list: List<FolderTreeNode>) {
        for (node in list) {
            add(node)
            if (node.folder.id in expandedIds && node.children.isNotEmpty()) {
                visit(node.children)
            }
        }
    }
    visit(nodes)
}
