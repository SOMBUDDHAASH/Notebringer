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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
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
import com.notebringer.app.data.ink.StylusButtonAction
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PageSize
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.pkm.ResolvedBacklink
import com.notebringer.app.data.pkm.ResolvedNoteAttributes

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PageSettingsSheet(
    pageMode: PageMode,
    defaultPageSize: PageSize,
    defaultTemplate: PaperTemplate,
    defaultPaperTheme: PaperTheme,
    amoledDarkPaper: Boolean,
    hasSourcePdf: Boolean = false,
    invertPdfInDarkPaper: Boolean = false,
    resolvedIsDarkPaper: Boolean = false,
    shapeAutoSnapEnabled: Boolean = true,
    smartLinksEnabled: Boolean = true,
    stylusButtonAction: StylusButtonAction = StylusButtonAction.HOLD_TO_ERASE,
    activePage: PageEntity?,
    resolvedAttributes: ResolvedNoteAttributes? = null,
    backlinks: List<ResolvedBacklink> = emptyList(),
    onUpsertAttribute: (key: String, value: String) -> Unit = { _, _ -> },
    onDeleteAttribute: (attributeId: String) -> Unit = {},
    onOpenAttributesSheet: () -> Unit = {},
    onOpenBacklinkNote: (noteId: String) -> Unit = {},
    onTogglePageMode: () -> Unit,
    onUpdateDefaults: (PageSize, PaperTemplate, PaperTheme) -> Unit,
    onUpdateCurrentPageOverrides: (templateOverride: PaperTemplate?, themeOverride: PaperTheme?) -> Unit,
    onToggleAmoledDarkPaper: () -> Unit,
    onToggleInvertPdfInDarkPaper: () -> Unit = {},
    onToggleShapeAutoSnap: () -> Unit = {},
    onToggleSmartLinks: () -> Unit = {},
    onSelectStylusButtonAction: (StylusButtonAction) -> Unit = {},
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Page & Paper Settings", style = MaterialTheme.typography.titleLarge)

            Text("Note Layout Mode", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = pageMode == PageMode.PAGED,
                    onClick = { if (pageMode != PageMode.PAGED) onTogglePageMode() },
                    label = { Text("Individual Pages") }
                )
                FilterChip(
                    selected = pageMode == PageMode.INFINITE,
                    onClick = { if (pageMode != PageMode.INFINITE) onTogglePageMode() },
                    label = { Text("Infinite Vertical Scroll") }
                )
            }

            Text("Default Page Size", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(PageSize.A4, PageSize.LETTER, PageSize.A5).forEach { size ->
                    FilterChip(
                        selected = defaultPageSize == size,
                        onClick = { onUpdateDefaults(size, defaultTemplate, defaultPaperTheme) },
                        label = { Text(size.displayName) }
                    )
                }
            }

            Text("Note Default Template", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PaperTemplate.entries.forEach { template ->
                    FilterChip(
                        selected = defaultTemplate == template,
                        onClick = { onUpdateDefaults(defaultPageSize, template, defaultPaperTheme) },
                        label = { Text(template.displayName) }
                    )
                }
            }

            Text("Note Default Paper Theme", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PaperTheme.entries.forEach { theme ->
                    FilterChip(
                        selected = defaultPaperTheme == theme,
                        onClick = { onUpdateDefaults(defaultPageSize, defaultTemplate, theme) },
                        label = { Text(theme.displayName) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Pure AMOLED Black for Dark Paper", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = amoledDarkPaper,
                    onCheckedChange = { onToggleAmoledDarkPaper() }
                )
            }

            if (hasSourcePdf && resolvedIsDarkPaper) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Invert Imported PDF on Dark Paper", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Display-time luminance inversion for dark-mode reading",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = invertPdfInDarkPaper,
                        onCheckedChange = { onToggleInvertPdfInDarkPaper() }
                    )
                }
            }

            HorizontalDivider()
            Text("Stylus & Smart Features", style = MaterialTheme.typography.titleMedium)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Hold-to-Snap Shapes", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Hold stylus at end of a stroke (~350ms) to snap lines, arrows, and shapes",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = shapeAutoSnapEnabled,
                    onCheckedChange = { onToggleShapeAutoSnap() }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Smart Links (URLs, Phones, Dates)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Make detected links clickable inside text and Markdown notes",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = smartLinksEnabled,
                    onCheckedChange = { onToggleSmartLinks() }
                )
            }

            Text("Stylus Side Button", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StylusButtonAction.entries.forEach { action ->
                    FilterChip(
                        selected = stylusButtonAction == action,
                        onClick = { onSelectStylusButtonAction(action) },
                        label = { Text(action.displayName) }
                    )
                }
            }

            if (activePage != null) {
                HorizontalDivider()
                Text(
                    text = "Current Page Override (Page ${activePage.pageIndex + 1})",
                    style = MaterialTheme.typography.titleMedium
                )
                Text("Template Override", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = activePage.templateOverride == null,
                        onClick = {
                            onUpdateCurrentPageOverrides(null, activePage.paperThemeOverride)
                        },
                        label = { Text("Inherit Default") }
                    )
                    PaperTemplate.entries.forEach { template ->
                        FilterChip(
                            selected = activePage.templateOverride == template,
                            onClick = {
                                onUpdateCurrentPageOverrides(template, activePage.paperThemeOverride)
                            },
                            label = { Text(template.displayName) }
                        )
                    }
                }

                Text("Theme Override", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = activePage.paperThemeOverride == null,
                        onClick = {
                            onUpdateCurrentPageOverrides(activePage.templateOverride, null)
                        },
                        label = { Text("Inherit Default") }
                    )
                    PaperTheme.entries.forEach { theme ->
                        FilterChip(
                            selected = activePage.paperThemeOverride == theme,
                            onClick = {
                                onUpdateCurrentPageOverrides(activePage.templateOverride, theme)
                            },
                            label = { Text(theme.displayName) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider()

            // Attributes (#label & ~relation) & Backlinks summary
            var attrKey by remember { mutableStateOf("") }
            var attrValue by remember { mutableStateOf("") }
            val ownedLabels = resolvedAttributes?.ownedLabels.orEmpty()
            val inheritedCount = resolvedAttributes?.inherited?.size ?: 0
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Note Attributes & Relations", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onOpenAttributesSheet) {
                    Text("Full Editor ($inheritedCount inherited)")
                }
            }
            if (ownedLabels.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ownedLabels.forEach { attr ->
                        InputChip(
                            selected = attr.isInheritable,
                            onClick = onOpenAttributesSheet,
                            label = {
                                Text(
                                    if (attr.value.isNotBlank()) "#${attr.name} = ${attr.value}" else "#${attr.name}"
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Remove ${attr.name}",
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
                    text = "Add #labels (e.g. course = DSP) or open Full Editor for ~relations & inheritance.",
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
                    value = attrKey,
                    onValueChange = { attrKey = it },
                    label = { Text("Label #name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = attrValue,
                    onValueChange = { attrValue = it },
                    label = { Text("Value") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                FilledTonalButton(
                    enabled = attrKey.isNotBlank() && attrValue.isNotBlank(),
                    onClick = {
                        onUpsertAttribute(attrKey.trim(), attrValue.trim())
                        attrKey = ""
                        attrValue = ""
                    }
                ) {
                    Text("Add")
                }
            }

            HorizontalDivider()

            // Collapsible Backlinks section (~relations & [[Wiki Links]])
            var backlinksExpanded by remember { mutableStateOf(backlinks.isNotEmpty()) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { backlinksExpanded = !backlinksExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Backlinks", style = MaterialTheme.typography.titleMedium)
                    Badge { Text(backlinks.size.toString()) }
                }
                Icon(
                    imageVector = if (backlinksExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (backlinksExpanded) "Collapse backlinks" else "Expand backlinks"
                )
            }
            if (backlinksExpanded) {
                if (backlinks.isEmpty()) {
                    Text(
                        text = "No notes reference this note yet via [[Title]] or ~relation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        backlinks.forEach { linkItem ->
                            val srcNote = linkItem.sourceNote
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onOpenBacklinkNote(srcNote.id) }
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
                                            text = srcNote.title.ifBlank { "Untitled Note" },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val via = buildList {
                                            if (linkItem.viaWikiLink) add("[[Wiki]]")
                                            linkItem.relationNames.forEach { add("~$it") }
                                        }.joinToString(" • ")
                                        if (via.isNotEmpty()) {
                                            Text(
                                                text = via,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    TextButton(onClick = { onOpenBacklinkNote(srcNote.id) }) {
                                        Text("Open")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}
