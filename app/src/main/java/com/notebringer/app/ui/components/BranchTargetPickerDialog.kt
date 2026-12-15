package com.notebringer.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.domain.model.BranchTreeBuilder
import com.notebringer.app.domain.model.BranchTreeNode

/**
 * Reusable dialog to select a destination parent note/folder (or Vault Root) when cloning
 * a note into another tree location or moving a branch, automatically filtering out cycle targets.
 */
@Composable
fun BranchTargetPickerDialog(
    title: String,
    sourceNoteId: String,
    allNotes: List<NoteEntity>,
    allBranches: List<BranchEntity>,
    allowRootSelection: Boolean = true,
    allowPrefixInput: Boolean = false,
    onSelectTarget: (targetParentNoteId: String?, prefix: String?) -> Unit,
    onDismiss: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    var prefixInput by remember { mutableStateOf("") }

    val flattenedValidTargets = remember(sourceNoteId, allNotes, allBranches, search) {
        val tree = BranchTreeBuilder.buildTree(allNotes, allBranches)
        val flat = mutableListOf<BranchTreeNode>()
        fun visit(nodes: List<BranchTreeNode>) {
            for (node in nodes) {
                flat += node
                visit(node.children)
            }
        }
        visit(tree)

        val cleanedSearch = search.trim()
        flat.distinctBy { it.note.id }
            .filter { node ->
                node.note.id != sourceNoteId &&
                    !BranchTreeBuilder.wouldCreateCycle(sourceNoteId, node.note.id, allBranches) &&
                    (cleanedSearch.isEmpty() || node.note.title.contains(cleanedSearch, ignoreCase = true))
            }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Filter notes / folders") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (allowPrefixInput) {
                    OutlinedTextField(
                        value = prefixInput,
                        onValueChange = { prefixInput = it },
                        label = { Text("Branch prefix (optional)") },
                        placeholder = { Text("e.g. Lab, Exam") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (allowRootSelection && search.isBlank()) {
                        item(key = "target_vault_root") {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectTarget(null, prefixInput.trim().ifEmpty { null })
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Home,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Vault Root (Top Level)",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }

                    items(flattenedValidTargets, key = { it.note.id }) { node ->
                        val indentDp = (node.depth.coerceAtMost(5) * 14).dp
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectTarget(node.note.id, prefixInput.trim().ifEmpty { null })
                                }
                                .padding(start = 8.dp + indentDp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (node.note.isFolder) Icons.Outlined.Folder else Icons.Outlined.Description,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = if (node.note.isFolder) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = node.note.title.ifBlank { "Untitled Note" },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (flattenedValidTargets.isEmpty() && !allowRootSelection) {
                        item(key = "no_targets") {
                            Text(
                                text = "No eligible target notes found.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
