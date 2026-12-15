package com.notebringer.app.ui.editor.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewDay
import androidx.compose.material.icons.rounded.ViewStream
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.local.entity.PageMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorTopBar(
    title: String,
    onTitleChange: (String) -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    stylusOnlyMode: Boolean,
    isLockedNote: Boolean = false,
    hasAudioRecordings: Boolean = false,
    isRecordingAudio: Boolean = false,
    isAudioBarExpanded: Boolean = false,
    pageMode: PageMode,
    currentPageIndex: Int,
    pageCount: Int,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleStylusOnly: () -> Unit,
    onToggleAudioBar: () -> Unit = {},
    onLockNowAndClose: () -> Unit = {},
    onToggleNoteLock: () -> Unit = {},
    onPasteFromAi: () -> Unit,
    onAddTextBox: () -> Unit,
    onInsertImage: () -> Unit = {},
    onScanToPage: () -> Unit = {},
    onOpenPageSorter: () -> Unit,
    onTogglePageMode: () -> Unit,
    onOpenPageSettings: () -> Unit,
    onOpenAttributesSheet: () -> Unit = {},
    onCloneNote: () -> Unit = {},
    onOpenRevisionHistory: () -> Unit = {},
    onCreateSubNote: () -> Unit = {},
    onExportToPdf: () -> Unit,
    onToggleToolbarCollapsed: () -> Unit
) {
    var overflowExpanded by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val isCompactSplit = maxWidth < 420.dp
        val isTabletExpanded = maxWidth >= 600.dp

        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to library"
                    )
                }
            },
            title = {
                BasicTextField(
                    value = title,
                    onValueChange = onTitleChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(min = 56.dp),
                    decorationBox = { inner ->
                        if (title.isEmpty()) {
                            Text(
                                text = "Untitled Note",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        inner()
                    }
                )
            },
            actions = {
                IconButton(onClick = onPasteFromAi) {
                    Icon(
                        painter = aiPastePainter(),
                        contentDescription = "Paste from AI"
                    )
                }
                if (isTabletExpanded) {
                    IconButton(onClick = onAddTextBox) {
                        Icon(
                            imageVector = Icons.Rounded.Title,
                            contentDescription = "Add text box"
                        )
                    }
                }
                IconButton(onClick = onUndo, enabled = canUndo) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = "Undo"
                    )
                }
                IconButton(onClick = onRedo, enabled = canRedo) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Redo,
                        contentDescription = "Redo"
                    )
                }
                if (isTabletExpanded) {
                    IconButton(onClick = onOpenAttributesSheet) {
                        Icon(
                            imageVector = Icons.Rounded.Label,
                            contentDescription = "Attributes & backlinks"
                        )
                    }
                    IconButton(onClick = onToggleAudioBar) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "Voice bookmarks",
                            tint = when {
                                isRecordingAudio -> MaterialTheme.colorScheme.error
                                isAudioBarExpanded || hasAudioRecordings -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    if (isLockedNote) {
                        IconButton(onClick = onLockNowAndClose) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "Lock note now",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                if (!isCompactSplit) {
                    IconToggleButton(
                        checked = stylusOnlyMode,
                        onCheckedChange = { onToggleStylusOnly() }
                    ) {
                        Icon(
                            painter = stylusOnlyPainter(stylusOnlyMode),
                            contentDescription = if (stylusOnlyMode) "Stylus-only mode on" else "Stylus-only mode off",
                            tint = if (stylusOnlyMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Surface(
                    onClick = onOpenPageSorter,
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.padding(end = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = if (isCompactSplit) 6.dp else 8.dp,
                            vertical = 4.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isCompactSplit) {
                            Icon(
                                imageVector = Icons.Rounded.GridView,
                                contentDescription = "Open page sorter",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = "${currentPageIndex + 1}/${pageCount.coerceAtLeast(1)}",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }

                Box {
                    IconButton(onClick = { overflowExpanded = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "More editor options")
                    }
                    DropdownMenu(
                        expanded = overflowExpanded,
                        onDismissRequest = { overflowExpanded = false }
                    ) {
                        if (isCompactSplit) {
                            DropdownMenuItem(
                                text = { Text(if (stylusOnlyMode) "Stylus-Only Mode: ON" else "Stylus-Only Mode: OFF") },
                                leadingIcon = {
                                    Icon(painter = stylusOnlyPainter(stylusOnlyMode), contentDescription = null)
                                },
                                onClick = {
                                    overflowExpanded = false
                                    onToggleStylusOnly()
                                }
                            )
                        }
                        if (!isTabletExpanded) {
                            DropdownMenuItem(
                                text = { Text("Add Text Box") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Title, contentDescription = null)
                                },
                                onClick = {
                                    overflowExpanded = false
                                    onAddTextBox()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Voice Bookmarks") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Mic,
                                        contentDescription = null,
                                        tint = if (isRecordingAudio) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                    )
                                },
                                onClick = {
                                    overflowExpanded = false
                                    onToggleAudioBar()
                                }
                            )
                            if (isLockedNote) {
                                DropdownMenuItem(
                                    text = { Text("Lock Note Now") },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.Lock, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onLockNowAndClose()
                                    }
                                )
                            }
                            HorizontalDivider()
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (pageMode == PageMode.PAGED) {
                                        "Switch to Infinite Scroll"
                                    } else {
                                        "Switch to Individual Pages"
                                    }
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (pageMode == PageMode.PAGED) {
                                        Icons.Rounded.ViewStream
                                    } else {
                                        Icons.Rounded.ViewDay
                                    },
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                overflowExpanded = false
                                onTogglePageMode()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Attributes & Backlinks") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Label, contentDescription = null)
                            },
                            onClick = {
                                overflowExpanded = false
                                onOpenAttributesSheet()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Clone Note To...") },
                            leadingIcon = {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                            },
                            onClick = {
                                overflowExpanded = false
                                onCloneNote()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Paper & Template Settings") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Tune, contentDescription = null)
                            },
                            onClick = {
                                overflowExpanded = false
                                onOpenPageSettings()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("New Sub-Note") },
                            leadingIcon = {
                                Icon(Icons.Rounded.AccountTree, contentDescription = null)
                            },
                            onClick = {
                                overflowExpanded = false
                                onCreateSubNote()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Revision History") },
                            leadingIcon = {
                                Icon(Icons.Rounded.History, contentDescription = null)
                            },
                            onClick = {
                                overflowExpanded = false
                                onOpenRevisionHistory()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Insert Image") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Image, contentDescription = null)
                            },
                            onClick = {
                                overflowExpanded = false
                                onInsertImage()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Scan to Page") },
                            leadingIcon = {
                                Icon(Icons.Rounded.DocumentScanner, contentDescription = null)
                            },
                            onClick = {
                                overflowExpanded = false
                                onScanToPage()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (isLockedNote) "Remove Note Lock" else "Lock Note") },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (isLockedNote) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                overflowExpanded = false
                                onToggleNoteLock()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Export to PDF") },
                            leadingIcon = {
                                Icon(Icons.Rounded.PictureAsPdf, contentDescription = null)
                            },
                            onClick = {
                                overflowExpanded = false
                                onExportToPdf()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Toggle Pen Toolbar") },
                            onClick = {
                                overflowExpanded = false
                                onToggleToolbarCollapsed()
                            }
                        )
                    }
                }
            }
        )
    }
}
