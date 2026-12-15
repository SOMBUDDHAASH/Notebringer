package com.notebringer.app.ui.library.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.ViewKanban
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.pkm.CollectionKanbanModel
import com.notebringer.app.data.pkm.CollectionTableModel
import com.notebringer.app.data.pkm.CollectionViewType
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionViewSwitcherBar(
    viewType: CollectionViewType,
    kanbanGroupBy: String,
    availableGroupKeys: List<String>,
    onSelectViewType: (CollectionViewType) -> Unit,
    onSelectKanbanGroupBy: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var groupMenuExpanded by remember { mutableStateOf(false) }
    var customGroupDialogOpen by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        SingleChoiceSegmentedButtonRow {
            CollectionViewType.entries.forEachIndexed { idx, option ->
                val icon = when (option) {
                    CollectionViewType.LIST -> Icons.AutoMirrored.Outlined.ViewList
                    CollectionViewType.TABLE -> Icons.Outlined.TableChart
                    CollectionViewType.KANBAN -> Icons.Outlined.ViewKanban
                }
                SegmentedButton(
                    selected = viewType == option,
                    onClick = { onSelectViewType(option) },
                    shape = SegmentedButtonDefaults.itemShape(idx, CollectionViewType.entries.size),
                    icon = {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text(option.displayLabel, maxLines = 1) }
                )
            }
        }

        if (viewType == CollectionViewType.KANBAN) {
            Box {
                AssistChip(
                    onClick = { groupMenuExpanded = true },
                    label = { Text("#$kanbanGroupBy", maxLines = 1) }
                )
                DropdownMenu(
                    expanded = groupMenuExpanded,
                    onDismissRequest = { groupMenuExpanded = false }
                ) {
                    availableGroupKeys.forEach { key ->
                        DropdownMenuItem(
                            text = { Text("Group by #$key") },
                            onClick = {
                                groupMenuExpanded = false
                                onSelectKanbanGroupBy(key)
                            }
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Custom attribute...") },
                        onClick = {
                            groupMenuExpanded = false
                            customGroupDialogOpen = true
                        }
                    )
                }
            }
        }
    }

    if (customGroupDialogOpen) {
        var customKey by remember { mutableStateOf(kanbanGroupBy) }
        AlertDialog(
            onDismissRequest = { customGroupDialogOpen = false },
            title = { Text("Group Kanban By Attribute") },
            text = {
                OutlinedTextField(
                    value = customKey,
                    onValueChange = { customKey = it },
                    label = { Text("Attribute key (e.g. status, priority)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = customKey.trim().removePrefix("#")
                        customGroupDialogOpen = false
                        if (cleaned.isNotEmpty()) onSelectKanbanGroupBy(cleaned)
                    },
                    enabled = customKey.trim().removePrefix("#").isNotEmpty()
                ) {
                    Text("Apply")
                }
            },
            dismissButton = {
                TextButton(onClick = { customGroupDialogOpen = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun CollectionTableView(
    model: CollectionTableModel,
    onOpenNote: (String) -> Unit,
    onUpdateCellLabel: (noteId: String, key: String, value: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var editingCell by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var addColumnTargetNoteId by remember { mutableStateOf<String?>(null) }

    val horizontalScroll = rememberScrollState()
    val titleColWidth = 200.dp
    val modifiedColWidth = 148.dp
    val attrColWidth = 136.dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .horizontalScroll(horizontalScroll)
    ) {
        // Header row
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.small,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier.padding(vertical = 10.dp, horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Title",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(titleColWidth)
                )
                Text(
                    text = "Modified",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(modifiedColWidth)
                )
                model.labelColumns.forEach { col ->
                    Text(
                        text = "#$col",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(attrColWidth)
                    )
                }
                Spacer(modifier = Modifier.width(36.dp))
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(model.rows, key = { it.noteWithTags.note.id }) { row ->
                val note = row.noteWithTags.note
                val formattedDate = remember(note.updatedAt) {
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                        .format(Date(note.updatedAt))
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .width(titleColWidth)
                                .clickable { onOpenNote(note.id) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (note.isLocked) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = "Locked",
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = note.title.ifBlank { "Untitled" },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            text = formattedDate,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(modifiedColWidth)
                        )

                        model.labelColumns.forEach { col ->
                            val cellText = row.cellValues[col].orEmpty()
                            val isInherited = col in row.inheritedColumnKeys
                            Box(
                                modifier = Modifier
                                    .width(attrColWidth)
                                    .clickable(enabled = !note.isLocked) {
                                        editingCell = Triple(
                                            note.id,
                                            col,
                                            if (cellText == "✓") "" else cellText
                                        )
                                    }
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = if (note.isLocked) "•••" else cellText.ifEmpty { "—" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when {
                                        note.isLocked -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                        cellText.isEmpty() -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                        isInherited -> MaterialTheme.colorScheme.onSurfaceVariant
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        IconButton(
                            onClick = { addColumnTargetNoteId = note.id },
                            enabled = !note.isLocked,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = "Add attribute",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    editingCell?.let { (noteId, key, initialVal) ->
        var valueText by remember(noteId, key) { mutableStateOf(initialVal) }
        AlertDialog(
            onDismissRequest = { editingCell = null },
            title = { Text("Edit #$key") },
            text = {
                OutlinedTextField(
                    value = valueText,
                    onValueChange = { valueText = it },
                    label = { Text("Value") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        editingCell = null
                        onUpdateCellLabel(noteId, key, valueText.trim())
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingCell = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    addColumnTargetNoteId?.let { noteId ->
        var keyText by remember { mutableStateOf("") }
        var valText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addColumnTargetNoteId = null },
            title = { Text("Add Label Column") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = keyText,
                        onValueChange = { keyText = it },
                        label = { Text("Attribute name (e.g. status, priority)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = valText,
                        onValueChange = { valText = it },
                        label = { Text("Value") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val k = keyText.trim().removePrefix("#")
                        addColumnTargetNoteId = null
                        if (k.isNotEmpty()) {
                            onUpdateCellLabel(noteId, k, valText.trim())
                        }
                    },
                    enabled = keyText.trim().removePrefix("#").isNotEmpty()
                ) {
                    Text("Add")
                }
            },
            dismissButton = {
                TextButton(onClick = { addColumnTargetNoteId = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun CollectionKanbanBoard(
    model: CollectionKanbanModel,
    onOpenNote: (String) -> Unit,
    onMoveCard: (noteId: String, targetValue: String?) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(model.columns, key = { it.valueKey ?: "__uncategorized__" }) { column ->
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier
                    .width(268.dp)
                    .fillMaxHeight()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = column.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = column.cards.size.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (column.cards.isEmpty()) {
                            item(key = "empty_${column.title}") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f),
                                            MaterialTheme.shapes.small
                                        )
                                        .padding(14.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "No notes",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            items(column.cards, key = { it.noteWithTags.note.id }) { card ->
                                val note = card.noteWithTags.note
                                var moveMenuExpanded by remember { mutableStateOf(false) }

                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenNote(note.id) },
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                    ),
                                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = note.title.ifBlank { "Untitled" },
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Box {
                                                IconButton(
                                                    onClick = { moveMenuExpanded = true },
                                                    modifier = Modifier.size(26.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.AutoMirrored.Outlined.DriveFileMove,
                                                        contentDescription = "Move card",
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                                DropdownMenu(
                                                    expanded = moveMenuExpanded,
                                                    onDismissRequest = { moveMenuExpanded = false }
                                                ) {
                                                    model.columns.forEach { targetCol ->
                                                        if (targetCol.valueKey != column.valueKey) {
                                                            DropdownMenuItem(
                                                                text = { Text("Move to ${targetCol.title}") },
                                                                onClick = {
                                                                    moveMenuExpanded = false
                                                                    onMoveCard(note.id, targetCol.valueKey)
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        if (!note.isLocked && card.badgeLabels.isNotEmpty()) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                card.badgeLabels.forEach { (k, v) ->
                                                    Surface(
                                                        shape = MaterialTheme.shapes.extraSmall,
                                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                                    ) {
                                                        Text(
                                                            text = "$k=$v",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
