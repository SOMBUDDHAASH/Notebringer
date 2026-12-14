package com.notebringer.app.ui.editor.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.audio.ActiveRecordingSession
import com.notebringer.app.data.audio.AudioBookmarkMetadata
import com.notebringer.app.data.audio.AudioPlaybackUiState
import com.notebringer.app.data.audio.RecorderStatus

data class AudioRecordingItem(
    val blockId: String,
    val pageId: String,
    val relativePath: String,
    val metadata: AudioBookmarkMetadata
)

@Composable
fun AudioBar(
    recordingSession: ActiveRecordingSession?,
    recordingElapsedMs: Long,
    recordings: List<AudioRecordingItem>,
    selectedRecordingBlockId: String?,
    playbackState: AudioPlaybackUiState,
    jumpToStrokeEnabled: Boolean,
    onStartRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onSelectRecording: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onCycleSpeed: () -> Unit,
    onToggleJumpToStroke: () -> Unit,
    onDeleteRecording: (AudioRecordingItem) -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingDelete by remember { mutableStateOf<AudioRecordingItem?>(null) }
    var selectorExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 4.dp
    ) {
        if (recordingSession != null) {
            val isPaused = recordingSession.status == RecorderStatus.PAUSED
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (isPaused) MaterialTheme.colorScheme.outline else Color(0xFFEF4444))
                    )
                    Text(
                        text = if (isPaused) {
                            "${recordingSession.title} (Paused) • ${AudioBookmarkMetadata.formatDurationMs(recordingElapsedMs)}"
                        } else {
                            "${recordingSession.title} • ${AudioBookmarkMetadata.formatDurationMs(recordingElapsedMs)}"
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = if (isPaused) onResumeRecording else onPauseRecording) {
                        Icon(
                            imageVector = if (isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                            contentDescription = if (isPaused) "Resume recording" else "Pause recording"
                        )
                    }
                    IconButton(onClick = onStopRecording) {
                        Icon(Icons.Outlined.Stop, contentDescription = "Stop recording")
                    }
                }
            }
        } else {
            val activeItem = recordings.firstOrNull { it.blockId == (playbackState.activeBlockId ?: selectedRecordingBlockId) }
                ?: recordings.firstOrNull()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (activeItem == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Record voice bookmarks synced to strokes",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilterChip(
                            selected = false,
                            onClick = onStartRecording,
                            leadingIcon = { Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text("Record") }
                        )
                    }
                } else {
                    val totalMs = if (playbackState.activeBlockId == activeItem.blockId && playbackState.durationMs > 0L) {
                        playbackState.durationMs
                    } else {
                        activeItem.metadata.durationMs.coerceAtLeast(1L)
                    }
                    val posMs = if (playbackState.activeBlockId == activeItem.blockId) {
                        playbackState.positionMs.coerceIn(0L, totalMs)
                    } else {
                        0L
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            TextButton(onClick = { if (recordings.size > 1) selectorExpanded = true }) {
                                Text(
                                    text = "${activeItem.metadata.title} (${activeItem.metadata.strokeTimestamps.size} marks)",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            DropdownMenu(
                                expanded = selectorExpanded,
                                onDismissRequest = { selectorExpanded = false }
                            ) {
                                recordings.forEach { rec ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                "${rec.metadata.title} • ${AudioBookmarkMetadata.formatDurationMs(rec.metadata.durationMs)}"
                                            )
                                        },
                                        onClick = {
                                            selectorExpanded = false
                                            onSelectRecording(rec.blockId)
                                        }
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            FilterChip(
                                selected = jumpToStrokeEnabled,
                                onClick = onToggleJumpToStroke,
                                leadingIcon = {
                                    Icon(Icons.Outlined.TouchApp, contentDescription = null, modifier = Modifier.size(14.dp))
                                },
                                label = { Text("Tap Stroke") }
                            )
                            TextButton(onClick = onCycleSpeed) {
                                Text("${playbackState.speed}x")
                            }
                            IconButton(onClick = onStartRecording, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.Mic, contentDescription = "Record new audio")
                            }
                            IconButton(onClick = { pendingDelete = activeItem }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete recording")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val isActivePlaying = playbackState.isPlaying && playbackState.activeBlockId == activeItem.blockId
                        IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(34.dp)) {
                            Icon(
                                imageVector = if (isActivePlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = if (isActivePlaying) "Pause playback" else "Play recording"
                            )
                        }
                        Slider(
                            value = posMs.toFloat(),
                            onValueChange = { onSeekTo(it.toLong()) },
                            valueRange = 0f..totalMs.toFloat().coerceAtLeast(1f),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "${AudioBookmarkMetadata.formatDurationMs(posMs)} / ${AudioBookmarkMetadata.formatDurationMs(totalMs)}",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete Recording?") },
            text = { Text("Remove \"${target.metadata.title}\" and its synced stroke timestamps from this note?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDeleteRecording(target)
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
