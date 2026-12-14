package com.notebringer.app.ui.editor.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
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
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.ink.BrushPreset
import kotlin.math.roundToInt

@Composable
fun FavoritesBar(
    presets: List<BrushPreset>,
    activePresetId: String?,
    onSelectPreset: (BrushPreset) -> Unit,
    onAddCurrentPreset: () -> Unit,
    onDeletePreset: (String) -> Unit,
    onMovePreset: (fromIndex: Int, toIndex: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f),
        tonalElevation = 2.dp
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            itemsIndexed(presets, key = { _, item -> item.id }) { index, preset ->
                PresetChip(
                    preset = preset,
                    index = index,
                    totalCount = presets.size,
                    selected = preset.id == activePresetId,
                    onClick = { onSelectPreset(preset) },
                    onDelete = { onDeletePreset(preset.id) },
                    onMoveLeft = { onMovePreset(index, index - 1) },
                    onMoveRight = { onMovePreset(index, index + 1) }
                )
            }
            item(key = "add_fav_preset") {
                IconButton(
                    onClick = onAddCurrentPreset,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Save current brush to favorites",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PresetChip(
    preset: BrushPreset,
    index: Int,
    totalCount: Int,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Box {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            modifier = Modifier.combinedClickable(
                onClick = onClick,
                onLongClick = { menuExpanded = true }
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    painter = inkToolPainter(preset.toolType),
                    contentDescription = "${preset.toolType.displayName} favorite",
                    modifier = Modifier.size(14.dp)
                )
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color(preset.colorArgb).copy(alpha = preset.opacity))
                        .border(0.75.dp, MaterialTheme.colorScheme.outline, CircleShape)
                )
                Text(
                    text = "${preset.sizePt.roundToInt()}pt",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false }
        ) {
            if (index > 0) {
                DropdownMenuItem(
                    text = { Text("Move Left") },
                    onClick = {
                        menuExpanded = false
                        onMoveLeft()
                    }
                )
            }
            if (index < totalCount - 1) {
                DropdownMenuItem(
                    text = { Text("Move Right") },
                    onClick = {
                        menuExpanded = false
                        onMoveRight()
                    }
                )
            }
            DropdownMenuItem(
                text = { Text("Delete Favorite") },
                onClick = {
                    menuExpanded = false
                    onDelete()
                }
            )
        }
    }
}
