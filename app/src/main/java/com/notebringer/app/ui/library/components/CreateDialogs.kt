package com.notebringer.app.ui.library.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.local.entity.NoteWithTags
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PageSize
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.local.entity.TagEntity
import com.notebringer.app.domain.model.FolderTreeBuilder
import com.notebringer.app.domain.model.FolderTreeNode
import com.notebringer.app.ui.theme.AccentSwatchColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateNoteDialog(
    initialFolderId: String?,
    dialogTitle: String = "New Note",
    onDismiss: () -> Unit,
    onConfirm: (
        title: String,
        folderId: String?,
        pageMode: PageMode,
        pageSize: PageSize,
        template: PaperTemplate,
        paperTheme: PaperTheme
    ) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var pageMode by remember { mutableStateOf(PageMode.PAGED) }
    var pageSize by remember { mutableStateOf(PageSize.A4) }
    var template by remember { mutableStateOf(PaperTemplate.BLANK) }
    var paperTheme by remember { mutableStateOf(PaperTheme.SYSTEM) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dialogTitle) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    placeholder = { Text("Untitled Note") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Layout Mode", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = pageMode == PageMode.PAGED,
                        onClick = { pageMode = PageMode.PAGED },
                        label = { Text("Individual Pages") }
                    )
                    FilterChip(
                        selected = pageMode == PageMode.INFINITE,
                        onClick = { pageMode = PageMode.INFINITE },
                        label = { Text("Infinite Scroll") }
                    )
                }

                if (pageMode == PageMode.PAGED) {
                    Text("Page Size", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(PageSize.A4, PageSize.LETTER, PageSize.A5).forEach { size ->
                            FilterChip(
                                selected = pageSize == size,
                                onClick = { pageSize = size },
                                label = { Text(size.displayName) }
                            )
                        }
                    }
                }

                Text("Paper Template", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PaperTemplate.entries.forEach { option ->
                        FilterChip(
                            selected = template == option,
                            onClick = { template = option },
                            label = { Text(option.displayName) }
                        )
                    }
                }

                Text("Paper Background", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaperTheme.entries.forEach { option ->
                        FilterChip(
                            selected = paperTheme == option,
                            onClick = { paperTheme = option },
                            label = { Text(option.displayName) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(title, initialFolderId, pageMode, pageSize, template, paperTheme)
                }
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun FolderEditorDialog(
    title: String,
    initialName: String,
    initialColorArgb: Int,
    onDismiss: () -> Unit,
    onConfirm: (name: String, colorArgb: Int) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var selectedColor by remember { mutableIntStateOf(initialColorArgb) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Accent color", style = MaterialTheme.typography.labelLarge)
                ColorSwatchRow(
                    selectedColor = selectedColor,
                    onSelectColor = { selectedColor = it }
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name, selectedColor) },
                enabled = name.isNotBlank()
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

@Composable
fun RenameDialog(
    title: String,
    label: String,
    initialValue: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf(initialValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(value) },
                enabled = value.isNotBlank()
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

@Composable
fun FolderPickerDialog(
    title: String,
    folderTree: List<FolderTreeNode>,
    excludedFolderId: String? = null,
    currentFolderId: String?,
    onDismiss: () -> Unit,
    onSelectFolder: (String?) -> Unit
) {
    val flattened = remember(folderTree, excludedFolderId) {
        FolderTreeBuilder.flatten(folderTree).filter { it.folder.id != excludedFolderId }
    }
    var selectedId by remember { mutableStateOf(currentFolderId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(modifier = Modifier.height(260.dp)) {
                item(key = "root_option") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedId = null }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedId == null,
                            onClick = { selectedId = null }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Root (Uncategorized)")
                    }
                }
                items(flattened, key = { it.folder.id }) { node ->
                    val indent = (node.depth.coerceAtMost(5) * 16).dp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedId = node.folder.id }
                            .padding(start = indent, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedId == node.folder.id,
                            onClick = { selectedId = node.folder.id }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(node.folder.name)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelectFolder(selectedId) }) {
                Text("Move")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun CreateTagDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, colorArgb: Int) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var colorArgb by remember { mutableIntStateOf(AccentSwatchColors.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Tag") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Tag name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                ColorSwatchRow(
                    selectedColor = colorArgb,
                    onSelectColor = { colorArgb = it }
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name, colorArgb) },
                enabled = name.isNotBlank()
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun ManageNoteTagsDialog(
    noteWithTags: NoteWithTags,
    allTags: List<TagEntity>,
    onToggleTag: (tagId: String, currentlyAttached: Boolean) -> Unit,
    onCreateAndAttachTag: (name: String, colorArgb: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var newTagName by remember { mutableStateOf("") }
    val attachedIds = remember(noteWithTags) { noteWithTags.tags.map { it.id }.toSet() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tags • ${noteWithTags.note.title}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newTagName,
                        onValueChange = { newTagName = it },
                        label = { Text("New tag") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        enabled = newTagName.isNotBlank(),
                        onClick = {
                            onCreateAndAttachTag(newTagName, AccentSwatchColors.first())
                            newTagName = ""
                        }
                    ) {
                        Text("Add")
                    }
                }

                if (allTags.isEmpty()) {
                    Text(
                        text = "No tags yet. Add one above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(modifier = Modifier.height(220.dp)) {
                        items(allTags, key = { it.id }) { tag ->
                            val isAttached = tag.id in attachedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggleTag(tag.id, isAttached) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isAttached,
                                    onCheckedChange = { onToggleTag(tag.id, isAttached) }
                                )
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(Color(tag.colorArgb))
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("#${tag.name}")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

@Composable
private fun ColorSwatchRow(
    selectedColor: Int,
    onSelectColor: (Int) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AccentSwatchColors.forEach { argb ->
            val selected = argb == selectedColor
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .then(
                        if (selected) {
                            Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        } else {
                            Modifier
                        }
                    )
                    .clickable { onSelectColor(argb) }
            )
        }
    }
}
