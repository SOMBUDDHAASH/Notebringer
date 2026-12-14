package com.notebringer.app.ui.pdf

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.notebringer.app.data.pdf.ExportDestination
import com.notebringer.app.data.pdf.ExportPaperSize
import com.notebringer.app.data.pdf.ExportPdfOptions
import com.notebringer.app.data.pdf.ExportProgress
import com.notebringer.app.data.pdf.ExportQuality
import com.notebringer.app.data.pdf.PageRangeMode
import com.notebringer.app.data.pdf.PageRangeParseResult
import com.notebringer.app.data.pdf.PageRangeParser
import com.notebringer.app.data.pdf.PdfFilenameSanitizer

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExportPdfDialog(
    noteTitle: String,
    totalPages: Int,
    currentPageIndex: Int?,
    pageIsPdfList: List<Boolean>,
    defaultDarkPaper: Boolean,
    exportProgress: ExportProgress?,
    onStartSaveSaf: (ExportPdfOptions, sanitizedPdfFileName: String) -> Unit,
    onStartShare: (ExportPdfOptions, sanitizedPdfFileName: String) -> Unit,
    onCancelExport: () -> Unit,
    onDismiss: () -> Unit
) {
    val isExporting = exportProgress != null
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var fileNameInput by remember(noteTitle) {
        mutableStateOf(PdfFilenameSanitizer.sanitizeBaseName(noteTitle))
    }
    var paperSize by remember { mutableStateOf(ExportPaperSize.ORIGINAL) }
    var rangeMode by remember { mutableStateOf(PageRangeMode.ALL) }
    var customRangeInput by remember(totalPages) {
        mutableStateOf(if (totalPages > 0) "1-$totalPages" else "")
    }
    var includeTemplate by remember { mutableStateOf(true) }
    var printFriendly by remember(defaultDarkPaper) { mutableStateOf(defaultDarkPaper) }
    var quality by remember { mutableStateOf(ExportQuality.STANDARD_150_DPI) }

    val customRangeValidation = remember(rangeMode, customRangeInput, totalPages) {
        if (rangeMode == PageRangeMode.CUSTOM) {
            PageRangeParser.parse(customRangeInput, totalPages)
        } else {
            PageRangeParseResult.Valid(emptyList())
        }
    }

    val selectedPageIndices = remember(rangeMode, customRangeValidation, totalPages, currentPageIndex) {
        when (rangeMode) {
            PageRangeMode.ALL -> (0 until totalPages).toList()
            PageRangeMode.CURRENT -> currentPageIndex?.let { listOf(it.coerceIn(0, (totalPages - 1).coerceAtLeast(0))) }.orEmpty()
            PageRangeMode.CUSTOM -> (customRangeValidation as? PageRangeParseResult.Valid)?.zeroBasedIndices.orEmpty()
        }
    }

    val allSelectedPagesArePdf = remember(selectedPageIndices, pageIsPdfList) {
        selectedPageIndices.isNotEmpty() && selectedPageIndices.all { idx ->
            pageIsPdfList.getOrElse(idx) { false }
        }
    }

    val customRangeError = (customRangeValidation as? PageRangeParseResult.Error)?.reason
    val sanitizedPdfFileName = PdfFilenameSanitizer.toPdfFileName(fileNameInput)
    val canExport = !isExporting && totalPages > 0 && customRangeError == null

    fun buildOptions(destination: ExportDestination): ExportPdfOptions = ExportPdfOptions(
        fileName = sanitizedPdfFileName,
        paperSize = paperSize,
        pageRangeInput = customRangeInput,
        pageRangeMode = rangeMode,
        includeBackgroundTemplate = includeTemplate && !allSelectedPagesArePdf,
        printFriendly = printFriendly,
        quality = quality,
        destination = destination
    )

    ModalBottomSheet(
        onDismissRequest = {
            if (!isExporting) {
                onDismiss()
            }
        },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Export to PDF",
                style = MaterialTheme.typography.titleLarge
            )

            OutlinedTextField(
                value = fileNameInput,
                onValueChange = { fileNameInput = it },
                enabled = !isExporting,
                singleLine = true,
                label = { Text("File name") },
                suffix = { Text(".pdf") },
                supportingText = {
                    Text("Output: $sanitizedPdfFileName")
                },
                modifier = Modifier.fillMaxWidth()
            )

            Text("Paper Size", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExportPaperSize.entries.forEach { sizeOption ->
                    FilterChip(
                        selected = paperSize == sizeOption,
                        enabled = !isExporting,
                        onClick = { paperSize = sizeOption },
                        label = { Text(sizeOption.displayName) }
                    )
                }
            }

            Text("Pages", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = rangeMode == PageRangeMode.ALL,
                    enabled = !isExporting,
                    onClick = { rangeMode = PageRangeMode.ALL },
                    label = { Text("All ($totalPages)") }
                )
                if (currentPageIndex != null) {
                    FilterChip(
                        selected = rangeMode == PageRangeMode.CURRENT,
                        enabled = !isExporting,
                        onClick = { rangeMode = PageRangeMode.CURRENT },
                        label = { Text("Current (Page ${currentPageIndex + 1})") }
                    )
                }
                FilterChip(
                    selected = rangeMode == PageRangeMode.CUSTOM,
                    enabled = !isExporting,
                    onClick = { rangeMode = PageRangeMode.CUSTOM },
                    label = { Text("Custom") }
                )
            }

            if (rangeMode == PageRangeMode.CUSTOM) {
                OutlinedTextField(
                    value = customRangeInput,
                    onValueChange = { customRangeInput = it },
                    enabled = !isExporting,
                    singleLine = true,
                    isError = customRangeError != null,
                    label = { Text("Page range") },
                    placeholder = { Text("e.g. 1-3, 5, 8-10") },
                    supportingText = customRangeError?.let { err -> { Text(err) } },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Include paper lines / grid",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (allSelectedPagesArePdf) {
                        Text(
                            text = "Disabled because all selected pages use imported PDF backgrounds",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = includeTemplate && !allSelectedPagesArePdf,
                    enabled = !isExporting && !allSelectedPagesArePdf,
                    onCheckedChange = { includeTemplate = it }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Print-friendly mode",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Converts dark paper to white and adapts light ink for clean printing",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = printFriendly,
                    enabled = !isExporting,
                    onCheckedChange = { printFriendly = it }
                )
            }

            Text("Export Quality", style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ExportQuality.entries.forEachIndexed { index, q ->
                    SegmentedButton(
                        selected = quality == q,
                        enabled = !isExporting,
                        onClick = { quality = q },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = ExportQuality.entries.size
                        ),
                        label = { Text(q.displayName) }
                    )
                }
            }

            if (exportProgress != null) {
                HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = exportProgress.message,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    val fraction = if (exportProgress.totalPages > 0) {
                        (exportProgress.completedPages.toFloat() / exportProgress.totalPages.toFloat())
                            .coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(onClick = onCancelExport) {
                            Text("Cancel")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = { onStartShare(buildOptions(ExportDestination.SHARE), sanitizedPdfFileName) },
                    enabled = canExport,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }

                Button(
                    onClick = { onStartSaveSaf(buildOptions(ExportDestination.SAVE_SAF), sanitizedPdfFileName) },
                    enabled = canExport,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Save PDF")
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}
