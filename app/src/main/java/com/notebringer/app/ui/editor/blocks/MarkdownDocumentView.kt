package com.notebringer.app.ui.editor.blocks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notebringer.app.data.markdown.DetectedSmartLink
import com.notebringer.app.data.markdown.MarkdownBlock
import com.notebringer.app.data.markdown.MarkdownInline
import com.notebringer.app.data.markdown.SmartLinkDetector
import com.notebringer.app.data.markdown.SmartLinkIntentHelper

@Composable
fun MarkdownDocumentView(
    blocks: List<MarkdownBlock>,
    isDarkPaper: Boolean,
    textColor: Color,
    textColorArgb: Int,
    widthBucketPt: Int,
    onToggleTaskCheckbox: (sourceLineIndex: Int) -> Unit,
    smartLinksEnabled: Boolean = true,
    onSmartLinkError: (String) -> Unit = {},
    onOpenWikiLink: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val safeOpenUrl: (String) -> Unit = { rawUrl ->
        runCatching {
            val normalized = if (rawUrl.startsWith("http://", ignoreCase = true) ||
                rawUrl.startsWith("https://", ignoreCase = true) ||
                rawUrl.startsWith("mailto:", ignoreCase = true) ||
                rawUrl.startsWith("tel:", ignoreCase = true)
            ) {
                rawUrl
            } else {
                "https://$rawUrl"
            }
            uriHandler.openUri(normalized)
        }
    }
    val handleSmartLink: (DetectedSmartLink) -> Unit = { detected ->
        SmartLinkIntentHelper.openSmartLink(context, detected, onSmartLinkError)
    }

    MarkdownBlocksColumn(
        blocks = blocks,
        isDarkPaper = isDarkPaper,
        textColor = textColor,
        textColorArgb = textColorArgb,
        widthBucketPt = widthBucketPt,
        onToggleTaskCheckbox = onToggleTaskCheckbox,
        onOpenUrl = safeOpenUrl,
        smartLinksEnabled = smartLinksEnabled,
        onSmartLinkClick = handleSmartLink,
        onOpenWikiLink = onOpenWikiLink,
        modifier = modifier
    )
}

@Composable
private fun MarkdownBlocksColumn(
    blocks: List<MarkdownBlock>,
    isDarkPaper: Boolean,
    textColor: Color,
    textColorArgb: Int,
    widthBucketPt: Int,
    onToggleTaskCheckbox: (Int) -> Unit,
    onOpenUrl: (String) -> Unit,
    smartLinksEnabled: Boolean,
    onSmartLinkClick: (DetectedSmartLink) -> Unit,
    onOpenWikiLink: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val fontSize = when (block.level) {
                        1 -> 22f
                        2 -> 19f
                        3 -> 17f
                        4 -> 15.5f
                        5 -> 14.5f
                        else -> 13.5f
                    }
                    InlineMarkdownText(
                        inlines = block.inlines,
                        textColor = textColor,
                        textColorArgb = textColorArgb,
                        fontSizeSp = fontSize,
                        fontWeight = FontWeight.Bold,
                        onOpenUrl = onOpenUrl,
                        smartLinksEnabled = smartLinksEnabled,
                        onSmartLinkClick = onSmartLinkClick,
                        onOpenWikiLink = onOpenWikiLink
                    )
                }
                is MarkdownBlock.Paragraph -> {
                    InlineMarkdownText(
                        inlines = block.inlines,
                        textColor = textColor,
                        textColorArgb = textColorArgb,
                        fontSizeSp = 14.5f,
                        onOpenUrl = onOpenUrl,
                        smartLinksEnabled = smartLinksEnabled,
                        onSmartLinkClick = onSmartLinkClick,
                        onOpenWikiLink = onOpenWikiLink
                    )
                }
                is MarkdownBlock.DisplayMath -> {
                    OfflineLatexView(
                        latex = block.latex,
                        isDisplay = true,
                        textColorArgb = textColorArgb,
                        fontSizePx = 16f,
                        widthBucketPt = widthBucketPt,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                is MarkdownBlock.CodeBlock -> {
                    CodeBlockCard(
                        block = block,
                        isDarkPaper = isDarkPaper
                    )
                }
                is MarkdownBlock.Table -> {
                    MarkdownTableCard(
                        table = block,
                        isDarkPaper = isDarkPaper,
                        textColor = textColor,
                        textColorArgb = textColorArgb,
                        onOpenUrl = onOpenUrl,
                        smartLinksEnabled = smartLinksEnabled,
                        onSmartLinkClick = onSmartLinkClick,
                        onOpenWikiLink = onOpenWikiLink
                    )
                }
                is MarkdownBlock.BulletList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        block.items.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "•",
                                    color = textColor,
                                    fontSize = 15.sp,
                                    modifier = Modifier.padding(start = 4.dp, end = 8.dp)
                                )
                                MarkdownBlocksColumn(
                                    blocks = item.children,
                                    isDarkPaper = isDarkPaper,
                                    textColor = textColor,
                                    textColorArgb = textColorArgb,
                                    widthBucketPt = (widthBucketPt - 20).coerceAtLeast(100),
                                    onToggleTaskCheckbox = onToggleTaskCheckbox,
                                    onOpenUrl = onOpenUrl,
                                    smartLinksEnabled = smartLinksEnabled,
                                    onSmartLinkClick = onSmartLinkClick,
                                    onOpenWikiLink = onOpenWikiLink,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                is MarkdownBlock.OrderedList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        block.items.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "${block.startNumber + idx}.",
                                    color = textColor,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(start = 2.dp, end = 8.dp)
                                )
                                MarkdownBlocksColumn(
                                    blocks = item.children,
                                    isDarkPaper = isDarkPaper,
                                    textColor = textColor,
                                    textColorArgb = textColorArgb,
                                    widthBucketPt = (widthBucketPt - 24).coerceAtLeast(100),
                                    onToggleTaskCheckbox = onToggleTaskCheckbox,
                                    onOpenUrl = onOpenUrl,
                                    smartLinksEnabled = smartLinksEnabled,
                                    onSmartLinkClick = onSmartLinkClick,
                                    onOpenWikiLink = onOpenWikiLink,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
                is MarkdownBlock.TaskList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        block.items.forEach { task ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Checkbox(
                                    checked = task.checked,
                                    onCheckedChange = {
                                        onToggleTaskCheckbox(task.sourceLineIndex)
                                    },
                                    modifier = Modifier.size(26.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    InlineMarkdownText(
                                        inlines = task.inlines,
                                        textColor = if (task.checked) {
                                            textColor.copy(alpha = 0.6f)
                                        } else {
                                            textColor
                                        },
                                        textColorArgb = textColorArgb,
                                        fontSizeSp = 14.5f,
                                        strikeThrough = task.checked,
                                        onOpenUrl = onOpenUrl,
                                        smartLinksEnabled = smartLinksEnabled,
                                        onSmartLinkClick = onSmartLinkClick,
                                        onOpenWikiLink = onOpenWikiLink
                                    )
                                    if (task.children.isNotEmpty()) {
                                        MarkdownBlocksColumn(
                                            blocks = task.children,
                                            isDarkPaper = isDarkPaper,
                                            textColor = textColor,
                                            textColorArgb = textColorArgb,
                                            widthBucketPt = (widthBucketPt - 32).coerceAtLeast(100),
                                            onToggleTaskCheckbox = onToggleTaskCheckbox,
                                            onOpenUrl = onOpenUrl,
                                            smartLinksEnabled = smartLinksEnabled,
                                            onSmartLinkClick = onSmartLinkClick,
                                            onOpenWikiLink = onOpenWikiLink
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                is MarkdownBlock.Blockquote -> {
                    val quoteBg = if (isDarkPaper) Color(0xFF1A1D24) else Color(0xFFF1F5F9)
                    val quoteBarColor = MaterialTheme.colorScheme.primary
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(quoteBg, MaterialTheme.shapes.extraSmall)
                            .drawBehind {
                                drawRect(
                                    color = quoteBarColor,
                                    topLeft = Offset.Zero,
                                    size = Size(3.dp.toPx(), size.height)
                                )
                            }
                            .padding(start = 13.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                    ) {
                        MarkdownBlocksColumn(
                            blocks = block.children,
                            isDarkPaper = isDarkPaper,
                            textColor = textColor.copy(alpha = 0.9f),
                            textColorArgb = textColorArgb,
                            widthBucketPt = (widthBucketPt - 20).coerceAtLeast(100),
                            onToggleTaskCheckbox = onToggleTaskCheckbox,
                            onOpenUrl = onOpenUrl,
                            smartLinksEnabled = smartLinksEnabled,
                            onSmartLinkClick = onSmartLinkClick,
                            onOpenWikiLink = onOpenWikiLink,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                MarkdownBlock.HorizontalRule -> {
                    HorizontalDivider(
                        color = textColor.copy(alpha = 0.22f),
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun InlineMarkdownText(
    inlines: List<MarkdownInline>,
    textColor: Color,
    textColorArgb: Int,
    fontSizeSp: Float,
    fontWeight: FontWeight = FontWeight.Normal,
    strikeThrough: Boolean = false,
    onOpenUrl: (String) -> Unit,
    smartLinksEnabled: Boolean = true,
    onSmartLinkClick: ((DetectedSmartLink) -> Unit)? = null,
    onOpenWikiLink: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = textColor.copy(alpha = 0.10f)
    val measuredMathSizes = remember(inlines) { mutableStateMapOf<String, LatexMeasuredSize>() }
    val resolvedSmartLinkHandler: (DetectedSmartLink) -> Unit = { detected ->
        if (onSmartLinkClick != null) {
            onSmartLinkClick(detected)
        } else {
            SmartLinkIntentHelper.openSmartLink(context, detected, {})
        }
    }

    val inlineLatexEntries = remember(inlines) {
        val collected = mutableListOf<Pair<String, String>>()
        fun collect(nodes: List<MarkdownInline>) {
            for (n in nodes) {
                when (n) {
                    is MarkdownInline.InlineMath -> {
                        val key = "math_${collected.size}"
                        collected += key to n.latex
                    }
                    is MarkdownInline.Bold -> collect(n.children)
                    is MarkdownInline.Italic -> collect(n.children)
                    is MarkdownInline.Strikethrough -> collect(n.children)
                    is MarkdownInline.Link -> collect(n.label)
                    else -> Unit
                }
            }
        }
        collect(inlines)
        collected
    }

    val annotated = remember(inlines, linkColor, codeBg, strikeThrough, smartLinksEnabled) {
        var mathCursor = 0
        buildAnnotatedString {
            fun appendPlainWithSmartLinks(raw: String, insideExplicitLink: Boolean) {
                if (!smartLinksEnabled || insideExplicitLink || raw.isEmpty()) {
                    append(raw)
                    return
                }
                val detected = SmartLinkDetector.detect(raw)
                if (detected.isEmpty()) {
                    append(raw)
                    return
                }
                val rawLen = raw.length
                var cursor = 0
                for (link in detected) {
                    val start = link.start.coerceIn(0, rawLen)
                    val end = link.end.coerceIn(0, rawLen)
                    if (end <= start || start < cursor) continue
                    if (start > cursor) {
                        append(raw.substring(cursor, start))
                    }
                    pushLink(
                        LinkAnnotation.Clickable(
                            tag = "smart_${link.kind.name}_$start",
                            styles = TextLinkStyles(
                                style = SpanStyle(
                                    color = linkColor,
                                    textDecoration = TextDecoration.Underline
                                )
                            ),
                            linkInteractionListener = {
                                resolvedSmartLinkHandler(link)
                            }
                        )
                    )
                    append(raw.substring(start, end))
                    pop()
                    cursor = end
                }
                if (cursor < rawLen) {
                    append(raw.substring(cursor))
                }
            }

            fun appendNodes(nodes: List<MarkdownInline>, insideExplicitLink: Boolean = false) {
                for (node in nodes) {
                    when (node) {
                        is MarkdownInline.Text -> appendPlainWithSmartLinks(node.text, insideExplicitLink)
                        is MarkdownInline.Bold -> {
                            pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                            appendNodes(node.children, insideExplicitLink)
                            pop()
                        }
                        is MarkdownInline.Italic -> {
                            pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                            appendNodes(node.children, insideExplicitLink)
                            pop()
                        }
                        is MarkdownInline.Strikethrough -> {
                            pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                            appendNodes(node.children, insideExplicitLink)
                            pop()
                        }
                        is MarkdownInline.InlineCode -> {
                            pushStyle(
                                SpanStyle(
                                    fontFamily = FontFamily.Monospace,
                                    background = codeBg,
                                    fontSize = (fontSizeSp * 0.9f).sp
                                )
                            )
                            append(" ${node.code} ")
                            pop()
                        }
                        is MarkdownInline.InlineMath -> {
                            val key = "math_${mathCursor++}"
                            appendInlineContent(key, node.latex.ifBlank { "[math]" })
                        }
                        is MarkdownInline.Link -> {
                            pushLink(
                                LinkAnnotation.Url(
                                    url = node.url,
                                    styles = TextLinkStyles(
                                        style = SpanStyle(
                                            color = linkColor,
                                            textDecoration = TextDecoration.Underline
                                        )
                                    ),
                                    linkInteractionListener = {
                                        onOpenUrl(node.url)
                                    }
                                )
                            )
                            appendNodes(node.label, insideExplicitLink = true)
                            pop()
                        }
                        is MarkdownInline.WikiLink -> {
                            pushLink(
                                LinkAnnotation.Clickable(
                                    tag = "wiki_${node.targetTitle}",
                                    styles = TextLinkStyles(
                                        style = SpanStyle(
                                            color = linkColor,
                                            fontWeight = FontWeight.Medium,
                                            textDecoration = TextDecoration.Underline,
                                            background = linkColor.copy(alpha = 0.10f)
                                        )
                                    ),
                                    linkInteractionListener = {
                                        onOpenWikiLink(node.targetTitle)
                                    }
                                )
                            )
                            append(node.targetTitle)
                            pop()
                        }
                    }
                }
            }
            if (strikeThrough) {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
            }
            appendNodes(inlines, insideExplicitLink = false)
            if (strikeThrough) {
                pop()
            }
        }
    }

    val inlineContentMap: Map<String, InlineTextContent> = inlineLatexEntries.associate { (key, latex) ->
        val cached = measuredMathSizes[key] ?: LatexSizeCache.get(
            LatexMeasureKey(
                latex = latex,
                isDisplay = false,
                widthBucketPt = 288,
                textColorArgb = textColorArgb
            )
        )
        val rawWidthDp = cached?.widthDp ?: (latex.length * 7f).coerceIn(22f, 220f)
        val rawHeightDp = cached?.heightDp ?: (fontSizeSp * 1.35f)
        val safeWidthDp = rawWidthDp.takeIf { it.isFinite() }?.coerceIn(12f, 320f) ?: 24f
        val safeHeightDp = rawHeightDp.takeIf { it.isFinite() }?.coerceIn(14f, 160f) ?: 20f
        val widthSpVal = with(density) { safeWidthDp.dp.toSp().value }.takeIf { it.isFinite() }?.coerceIn(12f, 320f) ?: 24f
        val heightSpVal = with(density) { safeHeightDp.dp.toSp().value }.takeIf { it.isFinite() }?.coerceIn(14f, 160f) ?: 20f
        val widthSp = widthSpVal.sp
        val heightSp = heightSpVal.sp

        key to InlineTextContent(
            placeholder = Placeholder(
                width = widthSp,
                height = heightSp,
                placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
            )
        ) {
            OfflineLatexView(
                latex = latex,
                isDisplay = false,
                textColorArgb = textColorArgb,
                fontSizePx = fontSizeSp,
                widthBucketPt = 288,
                onMeasured = { size ->
                    measuredMathSizes[key] = size
                }
            )
        }
    }

    Text(
        text = annotated,
        inlineContent = inlineContentMap,
        style = TextStyle(
            color = textColor,
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.42f).sp,
            fontWeight = fontWeight
        ),
        modifier = modifier
    )
}
