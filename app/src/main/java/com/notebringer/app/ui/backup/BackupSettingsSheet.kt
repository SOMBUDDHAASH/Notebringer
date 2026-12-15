package com.notebringer.app.ui.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.backup.VaultBackupProgress
import com.notebringer.app.data.backup.VaultStorageBreakdown
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupSettingsSheet(
    breakdown: VaultStorageBreakdown?,
    syncFolderLabel: String?,
    lastSyncEpochMs: Long?,
    progress: VaultBackupProgress?,
    onCreateZipBackup: () -> Unit,
    onRestoreZipBackup: () -> Unit,
    onChooseSyncFolder: () -> Unit,
    onRunFolderSync: () -> Unit,
    onClearSyncFolder: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var confirmRestoreOpen by remember { mutableStateOf(false) }
    val isBusy = progress != null

    ModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Backup & Offline Sync", style = MaterialTheme.typography.titleLarge)

            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Vault Storage (${breakdown?.noteCount ?: 0} active notes)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    StorageStatRow("Database", formatBytes(breakdown?.databaseBytes ?: 0L))
                    StorageStatRow("Ink Strokes", formatBytes(breakdown?.strokesBytes ?: 0L))
                    StorageStatRow("Imported PDFs", formatBytes(breakdown?.pdfsBytes ?: 0L))
                    StorageStatRow("Images, Audio & Thumbnails", formatBytes(breakdown?.mediaAndOtherBytes ?: 0L))
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    StorageStatRow("Total Vault Size", formatBytes(breakdown?.totalBytes ?: 0L), bold = true)
                }
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "Locked notes are access-gated in Notebringer (biometrics/PIN, FLAG_SECURE, hidden previews and search), not encrypted inside ZIP archives or sync folder exports.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            if (progress != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(progress.currentLabel, style = MaterialTheme.typography.bodySmall)
                    if (progress.totalFiles > 0) {
                        val frac = (progress.processedFiles.toFloat() / progress.totalFiles.toFloat())
                            .coerceIn(0f, 1f)
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            Text("Full-Vault ZIP Archive", style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onCreateZipBackup,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Backup, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Create ZIP Backup")
                }
                OutlinedButton(
                    onClick = { confirmRestoreOpen = true },
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Restore, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Restore ZIP")
                }
            }

            HorizontalDivider()

            Text("Local Sync Folder (Syncthing Ready)", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Export checkpointed database and vault incrementally to a folder you choose.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = syncFolderLabel?.let { "Folder: $it" } ?: "No sync folder selected",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    if (lastSyncEpochMs != null) {
                        val formatted = remember(lastSyncEpochMs) {
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                .format(Date(lastSyncEpochMs))
                        }
                        Text(
                            text = "Last exported: $formatted",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onChooseSyncFolder, enabled = !isBusy) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (syncFolderLabel == null) "Choose Folder" else "Change")
                }
                if (syncFolderLabel != null) {
                    Button(onClick = onRunFolderSync, enabled = !isBusy) {
                        Icon(Icons.Rounded.Sync, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Sync Now")
                    }
                    TextButton(onClick = onClearSyncFolder, enabled = !isBusy) {
                        Text("Clear")
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (confirmRestoreOpen) {
        AlertDialog(
            onDismissRequest = { confirmRestoreOpen = false },
            title = { Text("Restore from ZIP Backup?") },
            text = {
                Text(
                    "Restoring will replace all current notes, folders, ink strokes, PDFs, and media with the contents of the backup ZIP, then restart Notebringer."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRestoreOpen = false
                        onRestoreZipBackup()
                    }
                ) {
                    Text("Replace & Restore")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestoreOpen = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun StorageStatRow(label: String, value: String, bold: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.2f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}
