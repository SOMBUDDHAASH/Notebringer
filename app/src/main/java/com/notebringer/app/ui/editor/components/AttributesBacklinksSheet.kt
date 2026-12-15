package com.notebringer.app.ui.editor.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.pkm.ResolvedBacklink
import com.notebringer.app.data.pkm.ResolvedNoteAttributes
import com.notebringer.app.domain.model.BranchBreadcrumbItem

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AttributesBacklinksSheet(
    noteId: String,
    resolvedAttributes: ResolvedNoteAttributes?,
    backlinks: List<ResolvedBacklink>,
    noteBranches: List<BranchEntity>,
    breadcrumbPaths: List<List<BranchBreadcrumbItem>>,
    allActiveNotes: List<NoteEntity>,
    effectiveVersioningLimit: Int,
    onUpsertLabel: (name: String, value: String, isInheritable: Boolean) -> Unit,
    onAddRelation: (name: String, targetNoteId: String, isInheritable: Boolean) -> Unit,
    onToggleInheritable: (attributeId: String, isInheritable: Boolean) -> Unit,
    onDeleteAttribute: (attributeId: String) -> Unit,
    onRequestCloneNote: () -> Unit,
    onRemoveBranch: (branchId: String) -> Unit,
    onOpenNote: (targetNoteId: String, branchId: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val notesById = remember(allActiveNotes) { allActiveNotes.associateBy { it.id } }

    var labelName by remember { mutableStateOf("") }
    var labelValue by remember { mutableStateOf("") }
    var labelInheritable by remember { mutableStateOf(false) }

    var relationName by remember { mutableStateOf("relatedTo") }
    var relationTargetId by remember { mutableStateOf<String?>(null) }
    var relationInheritable by remember { mutableStateOf(false) }
    var showRelationTargetPicker by remember { mutableStateOf(false) }

    var backlinksExpanded by remember { mutableStateOf(true) }
    var inheritedExpanded by remember { mutableStateOf(true) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Attributes & Backlinks",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FilledTonalButton(onClick = onRequestCloneNote) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Clone")
                }
            }

            // Tree Placements & Clones
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AccountTree,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = if (noteBranches.size > 1) {
                                "Tree Locations (${noteBranches.size} clones)"
                            } else {
                                "Tree Location"
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    if (breadcrumbPaths.isEmpty()) {
                        Text(
                            text = "Vault Root",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        noteBranches.forEachIndexed { idx, branch ->
                            val pathLabel = buildString {
                                val matchingPath = breadcrumbPaths.getOrNull(idx)
                                    ?: branch.parentNoteId?.let { pid ->
                                        notesById[pid]?.let { p ->
                                            listOf(BranchBreadcrumbItem(branch.branchId, p.id, p.title, p.isFolder))
                                        }
                                    }.orEmpty()
                                append("Root")
                                matchingPath.forEach { seg ->
                                    append(" > ")
                                    append(seg.title.ifBlank { "Untitled" })
                                }
                                branch.prefix?.takeIf { it.isNotBlank() }?.let { pfx ->
                                    append(" [")
                                    append(pfx)
                                    append("]")
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = pathLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (noteBranches.size > 1) {
                                    TextButton(onClick = { onRemoveBranch(branch.branchId) }) {
                                        Text("Unclone")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            // Owned Labels (#name=value)
            val ownedLabels = resolvedAttributes?.ownedLabels.orEmpty()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Owned Labels (#)", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Revisions cap: $effectiveVersioningLimit",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (ownedLabels.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ownedLabels.forEach { attr ->
                        val chipText = buildString {
                            append("#")
                            append(attr.name)
                            if (attr.value.isNotBlank()) {
                                append(" = ")
                                append(attr.value)
                            }
                            if (attr.isInheritable) {
                                append(" (inheritable)")
                            }
                        }
                        InputChip(
                            selected = attr.isInheritable,
                            onClick = { onToggleInheritable(attr.id, !attr.isInheritable) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Label,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = { Text(chipText) },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Remove #${attr.name}",
                                    modifier = Modifier
                                        .size(16.dp)
                                        .clickable { onDeleteAttribute(attr.id) }
                                )
                            }
                        )
                    }
                }
            } else {
                Text(
                    text = "Add labels like #course=DSP or #versioningLimit=25 (tap chip to toggle inheritance).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = labelName,
                    onValueChange = { labelName = it },
                    label = { Text("Label #name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = labelValue,
                    onValueChange = { labelValue = it },
                    label = { Text("Value (optional)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Switch(
                        checked = labelInheritable,
                        onCheckedChange = { labelInheritable = it }
                    )
                    Text("Inherit to sub-notes", style = MaterialTheme.typography.bodySmall)
                }
                FilledTonalButton(
                    enabled = labelName.trim().removePrefix("#").isNotEmpty(),
                    onClick = {
                        onUpsertLabel(labelName.trim(), labelValue.trim(), labelInheritable)
                        labelName = ""
                        labelValue = ""
                        labelInheritable = false
                    }
                ) {
                    Text("Add Label")
                }
            }

            HorizontalDivider()

            // Outgoing Relations (~relation -> target note)
            val ownedRelations = resolvedAttributes?.ownedRelations.orEmpty()
            Text("Outgoing Relations (~)", style = MaterialTheme.typography.titleMedium)

            if (ownedRelations.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ownedRelations.forEach { rel ->
                        val targetNote = notesById[rel.value]
                        val targetTitle = targetNote?.title?.ifBlank { "Untitled Note" } ?: "(Deleted Note)"
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = targetNote != null) {
                                        targetNote?.let { onOpenNote(it.id, null) }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Link,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "~${rel.name} -> $targetTitle",
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (rel.isInheritable) {
                                        Text(
                                            text = "Inheritable to descendants",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                FilterChip(
                                    selected = rel.isInheritable,
                                    onClick = { onToggleInheritable(rel.id, !rel.isInheritable) },
                                    label = { Text("Inherit") }
                                )
                                IconButton(
                                    onClick = { onDeleteAttribute(rel.id) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Delete relation",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = relationName,
                    onValueChange = { relationName = it },
                    label = { Text("Relation ~name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    onClick = { showRelationTargetPicker = true },
                    modifier = Modifier.weight(1f)
                ) {
                    val chosenTitle = relationTargetId?.let { notesById[it]?.title?.ifBlank { "Untitled" } }
                    Text(
                        text = chosenTitle ?: "Target Note...",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Switch(
                        checked = relationInheritable,
                        onCheckedChange = { relationInheritable = it }
                    )
                    Text("Inherit to sub-notes", style = MaterialTheme.typography.bodySmall)
                }
                FilledTonalButton(
                    enabled = relationName.trim().removePrefix("~").isNotEmpty() && relationTargetId != null,
                    onClick = {
                        val target = relationTargetId ?: return@FilledTonalButton
                        onAddRelation(relationName.trim(), target, relationInheritable)
                        relationTargetId = null
                        relationInheritable = false
                    }
                ) {
                    Text("Link Note")
                }
            }

            HorizontalDivider()

            // Inherited Attributes (from parent branches or ~template relations)
            val inherited = resolvedAttributes?.inherited.orEmpty()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { inheritedExpanded = !inheritedExpanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Inherited Attributes", style = MaterialTheme.typography.titleMedium)
                    Badge { Text(inherited.size.toString()) }
                }
                Icon(
                    imageVector = if (inheritedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null
                )
            }
            if (inheritedExpanded) {
                if (inherited.isEmpty()) {
                    Text(
                        text = "No inherited labels or relations from parent notes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        inherited.forEach { entry ->
                            val attr = entry.attribute
                            val desc = if (attr.type.name == "RELATION") {
                                val tName = notesById[attr.value]?.title?.ifBlank { "Untitled" } ?: attr.value
                                "~${attr.name} -> $tName"
                            } else {
                                if (attr.value.isNotBlank()) "#${attr.name} = ${attr.value}" else "#${attr.name}"
                            }
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                                onClick = { onOpenNote(entry.sourceNoteId, null) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.SubdirectoryArrowRight,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = desc,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = "from ${entry.sourceNoteTitle}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            // Unified Automatic Backlinks (~relation + [[Wiki Link]])
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { backlinksExpanded = !backlinksExpanded }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Backlinks (~ & [[ ]])", style = MaterialTheme.typography.titleMedium)
                    Badge { Text(backlinks.size.toString()) }
                }
                Icon(
                    imageVector = if (backlinksExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null
                )
            }
            if (backlinksExpanded) {
                if (backlinks.isEmpty()) {
                    Text(
                        text = "No notes reference this note yet via [[Wiki Links]] or ~relations.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        backlinks.forEach { item ->
                            val badges = buildList {
                                if (item.viaWikiLink) add("[[Wiki Link]]")
                                item.relationNames.forEach { add("~$it") }
                            }.joinToString(" • ")
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onOpenNote(item.sourceNote.id, null) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Description,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.sourceNote.title.ifBlank { "Untitled Note" },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (badges.isNotEmpty()) {
                                            Text(
                                                text = badges,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    TextButton(onClick = { onOpenNote(item.sourceNote.id, null) }) {
                                        Text("Open")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showRelationTargetPicker) {
        var relQuery by remember { mutableStateOf("") }
        val eligibleTargets = remember(allActiveNotes, noteId, relQuery) {
            val cleaned = relQuery.trim()
            allActiveNotes
                .filter { it.id != noteId && !it.isTrashed }
                .filter { cleaned.isEmpty() || it.title.contains(cleaned, ignoreCase = true) }
        }
        AlertDialog(
            onDismissRequest = { showRelationTargetPicker = false },
            title = { Text("Select Target Note for ~$relationName") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = relQuery,
                        onValueChange = { relQuery = it },
                        label = { Text("Filter notes") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(eligibleTargets, key = { it.id }) { target ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        relationTargetId = target.id
                                        showRelationTargetPicker = false
                                    }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Description,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = target.title.ifBlank { "Untitled Note" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showRelationTargetPicker = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
