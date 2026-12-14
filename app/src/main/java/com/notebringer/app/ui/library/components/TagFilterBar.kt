package com.notebringer.app.ui.library.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.local.entity.TagEntity
import com.notebringer.app.domain.model.LibraryFilter

@Composable
fun TagFilterBar(
    tags: List<TagEntity>,
    activeFilter: LibraryFilter,
    onSelectTag: (TagEntity) -> Unit,
    onClearTagFilter: () -> Unit,
    onCreateTagClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(tags, key = { it.id }) { tag ->
            val selected = activeFilter == LibraryFilter.Tag(tag.id)
            FilterChip(
                selected = selected,
                onClick = {
                    if (selected) onClearTagFilter() else onSelectTag(tag)
                },
                label = { Text("#${tag.name}") },
                leadingIcon = {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(tag.colorArgb))
                    )
                }
            )
        }
        item(key = "add_tag_chip") {
            AssistChip(
                onClick = onCreateTagClick,
                label = { Text("New Tag") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            )
        }
    }
}
