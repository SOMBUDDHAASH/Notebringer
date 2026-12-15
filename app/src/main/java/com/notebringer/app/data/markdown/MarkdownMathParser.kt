package com.notebringer.app.data.markdown

import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser
import org.commonmark.node.ListItem as CmListItem

/**
 * CommonMark 0.24.0 GFM Markdown & LaTeX AST parser.
 *
 * Pre-extracts display (`$$...$$`) and inline (`$...$`) LaTeX math outside code blocks/spans into
 * collision-free alphanumeric placeholders before parsing with CommonMark + GFM tables,
 * strikethrough, and task-list-items extensions, then restores exact math AST nodes while
 * preserving 0-based source line indices for interactive task checkboxes.
 */
object MarkdownMathParser {

    private const val MAX_MARKDOWN_CHARS = 100_000
    private const val MAX_AST_DEPTH = 32
    private const val MAX_INLINE_DEPTH = 16

    private val taskItemRegex = Regex("^(\\s*)[-*+]\\s+\\[([ xX])\\]\\s*(.*)$")
    private val autoLinkRegex = Regex("https?://[^\\s<>\\[\\]\"']+")
    private val wikiLinkRegex = Regex("\\[\\[([^\\]\\[\\r\\n]{1,120})\\]\\]")
    private val htmlBrRegex = Regex("(?i)<br\\s*/?>")
    private val whitespaceRegex = Regex("\\s+")
    private val htmlTagRegex = Regex("<[^>]+>")
    private val multiLetterWordRegex = Regex("[A-Za-z]{2,}")

    private val parser: Parser = Parser.builder()
        .extensions(
            listOf(
                TablesExtension.create(),
                StrikethroughExtension.create(),
                TaskListItemsExtension.create()
            )
        )
        .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
        .build()

    private data class ExtractedMathText(
        val text: String,
        val tokenPrefix: String,
        val displayMath: List<String>,
        val inlineMath: List<String>
    )

    fun parse(markdown: String): List<MarkdownBlock> {
        if (markdown.isBlank()) return emptyList()
        return runCatching {
            val normalized = markdown
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .let { if (it.length > MAX_MARKDOWN_CHARS) it.substring(0, MAX_MARKDOWN_CHARS) else it }
            val extracted = extractMathOutsideCode(normalized)
            val document = parser.parse(extracted.text)
            mapBlockChildren(document, extracted, depth = 0)
        }.getOrElse {
            listOf(
                MarkdownBlock.Paragraph(
                    listOf(MarkdownInline.Text(markdown.take(4096)))
                )
            )
        }
    }

    fun parseInlines(input: String): List<MarkdownInline> {
        if (input.isEmpty()) return emptyList()
        return runCatching {
            val normalized = input
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .let { if (it.length > MAX_MARKDOWN_CHARS) it.substring(0, MAX_MARKDOWN_CHARS) else it }
            val extracted = extractMathOutsideCode(normalized)
            val document = parser.parse(extracted.text)
            val result = mutableListOf<MarkdownInline>()
            var child = document.firstChild
            while (child != null) {
                when (child) {
                    is Paragraph -> result += mapInlineChildren(child, extracted, insideExplicitLink = false, depth = 0)
                    else -> {
                        val fallback = collectTextFallback(child, extracted)
                        if (fallback.isNotEmpty()) result += MarkdownInline.Text(fallback)
                    }
                }
                child = child.next
            }
            result
        }.getOrElse {
            listOf(MarkdownInline.Text(input.take(2048)))
        }
    }

    /**
     * Extracts unique case-insensitive `[[Note Title]]` targets from [markdown], automatically
     * ignoring fenced/inline code and math blocks via the CommonMark AST.
     */
    fun extractWikiLinkTargets(markdown: String): List<String> {
        if (!markdown.contains("[[")) return emptyList()
        val seenLower = HashSet<String>()
        val collected = mutableListOf<String>()

        fun visitInlines(inlines: List<MarkdownInline>) {
            for (inline in inlines) {
                when (inline) {
                    is MarkdownInline.WikiLink -> {
                        val trimmed = inline.targetTitle.trim()
                        if (trimmed.isNotEmpty() && seenLower.add(trimmed.lowercase())) {
                            collected += trimmed
                        }
                    }
                    is MarkdownInline.Bold -> visitInlines(inline.children)
                    is MarkdownInline.Italic -> visitInlines(inline.children)
                    is MarkdownInline.Strikethrough -> visitInlines(inline.children)
                    is MarkdownInline.Link -> visitInlines(inline.label)
                    else -> Unit
                }
            }
        }

        fun visitBlocks(blocks: List<MarkdownBlock>) {
            for (block in blocks) {
                when (block) {
                    is MarkdownBlock.Heading -> visitInlines(block.inlines)
                    is MarkdownBlock.Paragraph -> visitInlines(block.inlines)
                    is MarkdownBlock.Table -> {
                        block.headers.forEach(::visitInlines)
                        block.rows.forEach { row -> row.forEach(::visitInlines) }
                    }
                    is MarkdownBlock.BulletList -> block.items.forEach { visitBlocks(it.children) }
                    is MarkdownBlock.OrderedList -> block.items.forEach { visitBlocks(it.children) }
                    is MarkdownBlock.TaskList -> block.items.forEach {
                        visitInlines(it.inlines)
                        visitBlocks(it.children)
                    }
                    is MarkdownBlock.Blockquote -> visitBlocks(block.children)
                    else -> Unit
                }
            }
        }

        visitBlocks(parse(markdown))
        return collected
    }

    /**
     * Toggles the `[ ]` / `[x]` token at [sourceLineIndex] in [rawContent].
     */
    fun toggleTaskCheckboxAtLine(rawContent: String, sourceLineIndex: Int): String {
        val normalized = rawContent.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n').toMutableList()
        if (sourceLineIndex !in lines.indices) return rawContent
        val line = lines[sourceLineIndex]
        val match = taskItemRegex.matchEntire(line) ?: return rawContent
        val indent = match.groupValues[1]
        val wasChecked = match.groupValues[2].equals("x", ignoreCase = true)
        val rest = match.groupValues[3]
        val nextMark = if (wasChecked) " " else "x"
        lines[sourceLineIndex] = "$indent- [$nextMark] $rest"
        return lines.joinToString("\n")
    }

    private fun mapBlockChildren(
        parent: Node,
        extracted: ExtractedMathText,
        depth: Int
    ): List<MarkdownBlock> {
        if (depth >= MAX_AST_DEPTH) {
            val fallback = collectTextFallback(parent, extracted).trim()
            return if (fallback.isEmpty()) emptyList() else {
                listOf(MarkdownBlock.Paragraph(listOf(MarkdownInline.Text(fallback))))
            }
        }
        val blocks = mutableListOf<MarkdownBlock>()
        var node = parent.firstChild
        while (node != null) {
            mapSingleBlock(node, extracted, depth, blocks)
            node = node.next
        }
        return blocks
    }

    private fun mapSingleBlock(
        node: Node,
        extracted: ExtractedMathText,
        depth: Int,
        out: MutableList<MarkdownBlock>
    ) {
        when (node) {
            is Heading -> {
                out += MarkdownBlock.Heading(
                    level = node.level.coerceIn(1, 6),
                    inlines = mapInlineChildren(node, extracted, insideExplicitLink = false, depth = 0)
                )
            }
            is Paragraph -> {
                appendParagraphOrDisplayMath(node, extracted, out)
            }
            is FencedCodeBlock -> {
                val lang = node.info.orEmpty().trim()
                    .split(whitespaceRegex)
                    .firstOrNull()
                    .orEmpty()
                out += MarkdownBlock.CodeBlock(
                    language = lang,
                    code = node.literal.orEmpty().removeSuffix("\n")
                )
            }
            is IndentedCodeBlock -> {
                out += MarkdownBlock.CodeBlock(
                    language = "",
                    code = node.literal.orEmpty().removeSuffix("\n")
                )
            }
            is ThematicBreak -> {
                out += MarkdownBlock.HorizontalRule
            }
            is BlockQuote -> {
                val children = mapBlockChildren(node, extracted, depth + 1)
                if (children.isNotEmpty()) {
                    out += MarkdownBlock.Blockquote(children)
                }
            }
            is OrderedList -> {
                val startNumber = node.markerStartNumber ?: 1
                val items = mutableListOf<ListItem>()
                var itemNode = node.firstChild
                while (itemNode != null) {
                    if (itemNode is CmListItem) {
                        items += ListItem(mapBlockChildren(itemNode, extracted, depth + 1))
                    }
                    itemNode = itemNode.next
                }
                if (items.isNotEmpty()) {
                    out += MarkdownBlock.OrderedList(startNumber = startNumber, items = items)
                }
            }
            is BulletList -> {
                appendBulletOrTaskLists(node, extracted, depth, out)
            }
            is TableBlock -> {
                mapTableBlock(node, extracted)?.let { out += it }
            }
            is HtmlBlock -> {
                val raw = node.literal.orEmpty().trim()
                if (raw.isNotEmpty() && !htmlBrRegex.matches(raw)) {
                    val plain = raw.replace(htmlTagRegex, "").trim()
                    if (plain.isNotEmpty()) {
                        out += MarkdownBlock.Paragraph(listOf(MarkdownInline.Text(plain)))
                    }
                }
            }
            else -> {
                if (node.firstChild != null) {
                    out += mapBlockChildren(node, extracted, depth + 1)
                }
            }
        }
    }

    private fun appendParagraphOrDisplayMath(
        paragraph: Paragraph,
        extracted: ExtractedMathText,
        out: MutableList<MarkdownBlock>
    ) {
        val inlines = mapInlineChildren(paragraph, extracted, insideExplicitLink = false, depth = 0)
        if (inlines.isEmpty()) return

        if (extracted.displayMath.isEmpty()) {
            out += MarkdownBlock.Paragraph(inlines)
            return
        }

        val tokenRegex = Regex("${Regex.escape(extracted.tokenPrefix)}DM(\\d+)Z")
        val currentParagraphInlines = mutableListOf<MarkdownInline>()

        fun flushParagraph() {
            val cleaned = trimEdgeBlankText(currentParagraphInlines)
            if (cleaned.isNotEmpty()) {
                out += MarkdownBlock.Paragraph(cleaned)
            }
            currentParagraphInlines.clear()
        }

        for (inline in inlines) {
            if (inline is MarkdownInline.Text && tokenRegex.containsMatchIn(inline.text)) {
                var cursor = 0
                val raw = inline.text
                for (m in tokenRegex.findAll(raw)) {
                    if (m.range.first > cursor) {
                        val before = raw.substring(cursor, m.range.first)
                        if (before.isNotBlank() || currentParagraphInlines.isNotEmpty()) {
                            currentParagraphInlines += MarkdownInline.Text(before)
                        }
                    }
                    flushParagraph()
                    val idx = m.groupValues[1].toIntOrNull()
                    val latex = if (idx != null) extracted.displayMath.getOrNull(idx) else null
                    if (!latex.isNullOrBlank()) {
                        out += MarkdownBlock.DisplayMath(latex)
                    }
                    cursor = m.range.last + 1
                }
                if (cursor < raw.length) {
                    val after = raw.substring(cursor)
                    if (after.isNotBlank()) {
                        currentParagraphInlines += MarkdownInline.Text(after)
                    }
                }
            } else {
                currentParagraphInlines += inline
            }
        }
        flushParagraph()
    }

    private fun trimEdgeBlankText(nodes: List<MarkdownInline>): List<MarkdownInline> {
        if (nodes.isEmpty()) return nodes
        val mutable = nodes.toMutableList()
        while (mutable.isNotEmpty()) {
            val first = mutable.first()
            if (first is MarkdownInline.Text && first.text.isBlank()) {
                mutable.removeAt(0)
            } else {
                break
            }
        }
        while (mutable.isNotEmpty()) {
            val last = mutable.last()
            if (last is MarkdownInline.Text && last.text.isBlank()) {
                mutable.removeAt(mutable.lastIndex)
            } else {
                break
            }
        }
        return mutable
    }

    private fun appendBulletOrTaskLists(
        bulletList: BulletList,
        extracted: ExtractedMathText,
        depth: Int,
        out: MutableList<MarkdownBlock>
    ) {
        val pendingTasks = mutableListOf<TaskListItem>()
        val pendingBullets = mutableListOf<ListItem>()

        fun flushTasks() {
            if (pendingTasks.isNotEmpty()) {
                out += MarkdownBlock.TaskList(pendingTasks.toList())
                pendingTasks.clear()
            }
        }

        fun flushBullets() {
            if (pendingBullets.isNotEmpty()) {
                out += MarkdownBlock.BulletList(pendingBullets.toList())
                pendingBullets.clear()
            }
        }

        var itemNode = bulletList.firstChild
        while (itemNode != null) {
            if (itemNode is CmListItem) {
                val marker = itemNode.firstChild as? TaskListItemMarker
                if (marker != null) {
                    flushBullets()
                    val lineIndex = itemNode.sourceSpans.firstOrNull()?.lineIndex ?: 0
                    val firstContent = marker.next
                    val taskInlines: List<MarkdownInline>
                    val remainingBlocks = mutableListOf<MarkdownBlock>()

                    if (firstContent is Paragraph) {
                        taskInlines = mapInlineChildren(firstContent, extracted, insideExplicitLink = false, depth = 0)
                        var sib = firstContent.next
                        while (sib != null) {
                            mapSingleBlock(sib, extracted, depth + 1, remainingBlocks)
                            sib = sib.next
                        }
                    } else {
                        taskInlines = emptyList()
                        var sib = firstContent
                        while (sib != null) {
                            mapSingleBlock(sib, extracted, depth + 1, remainingBlocks)
                            sib = sib.next
                        }
                    }
                    pendingTasks += TaskListItem(
                        checked = marker.isChecked,
                        sourceLineIndex = lineIndex,
                        inlines = taskInlines,
                        children = remainingBlocks
                    )
                } else {
                    flushTasks()
                    pendingBullets += ListItem(mapBlockChildren(itemNode, extracted, depth + 1))
                }
            }
            itemNode = itemNode.next
        }
        flushTasks()
        flushBullets()
    }

    private fun mapTableBlock(
        tableBlock: TableBlock,
        extracted: ExtractedMathText
    ): MarkdownBlock.Table? {
        val headerCells = mutableListOf<List<MarkdownInline>>()
        val alignments = mutableListOf<TableAlignment>()
        val bodyRows = mutableListOf<List<List<MarkdownInline>>>()

        var section = tableBlock.firstChild
        while (section != null) {
            when (section) {
                is TableHead -> {
                    val headerRow = section.firstChild as? TableRow
                    if (headerRow != null) {
                        var cell = headerRow.firstChild
                        while (cell != null) {
                            if (cell is TableCell) {
                                headerCells += mapInlineChildren(cell, extracted, insideExplicitLink = false, depth = 0)
                                alignments += when (cell.alignment) {
                                    TableCell.Alignment.CENTER -> TableAlignment.CENTER
                                    TableCell.Alignment.RIGHT -> TableAlignment.RIGHT
                                    TableCell.Alignment.LEFT, null -> TableAlignment.LEFT
                                }
                            }
                            cell = cell.next
                        }
                    }
                }
                is TableBody -> {
                    var row = section.firstChild
                    while (row != null) {
                        if (row is TableRow) {
                            val cells = mutableListOf<List<MarkdownInline>>()
                            var cell = row.firstChild
                            while (cell != null) {
                                if (cell is TableCell) {
                                    cells += mapInlineChildren(cell, extracted, insideExplicitLink = false, depth = 0)
                                }
                                cell = cell.next
                            }
                            bodyRows += cells
                        }
                        row = row.next
                    }
                }
            }
            section = section.next
        }

        val colCount = headerCells.size
        if (colCount == 0) return null

        val normalizedAlignments = (0 until colCount).map { idx ->
            alignments.getOrElse(idx) { TableAlignment.LEFT }
        }
        val normalizedBody = bodyRows.map { row ->
            (0 until colCount).map { idx -> row.getOrElse(idx) { emptyList() } }
        }
        return MarkdownBlock.Table(
            headers = headerCells,
            alignments = normalizedAlignments,
            rows = normalizedBody
        )
    }

    private fun mapInlineChildren(
        parent: Node,
        extracted: ExtractedMathText,
        insideExplicitLink: Boolean,
        depth: Int
    ): List<MarkdownInline> {
        if (depth >= MAX_INLINE_DEPTH) {
            val txt = collectTextFallback(parent, extracted)
            return if (txt.isEmpty()) emptyList() else listOf(MarkdownInline.Text(txt))
        }
        val out = mutableListOf<MarkdownInline>()
        var node = parent.firstChild
        while (node != null) {
            when (node) {
                is Text -> {
                    val literal = node.literal.orEmpty()
                    if (literal.isNotEmpty()) {
                        appendTextWithMathAndLinks(literal, extracted, insideExplicitLink, out)
                    }
                }
                is StrongEmphasis -> {
                    out += MarkdownInline.Bold(
                        mapInlineChildren(node, extracted, insideExplicitLink, depth + 1)
                    )
                }
                is Emphasis -> {
                    out += MarkdownInline.Italic(
                        mapInlineChildren(node, extracted, insideExplicitLink, depth + 1)
                    )
                }
                is Strikethrough -> {
                    out += MarkdownInline.Strikethrough(
                        mapInlineChildren(node, extracted, insideExplicitLink, depth + 1)
                    )
                }
                is Code -> {
                    out += MarkdownInline.InlineCode(node.literal.orEmpty().trim())
                }
                is Link -> {
                    val label = mapInlineChildren(node, extracted, insideExplicitLink = true, depth + 1)
                    val dest = node.destination.orEmpty()
                    out += MarkdownInline.Link(
                        label = label.ifEmpty { listOf(MarkdownInline.Text(dest)) },
                        url = dest
                    )
                }
                is Image -> {
                    val alt = collectTextFallback(node, extracted).trim()
                    val dest = node.destination.orEmpty()
                    out += if (dest.startsWith("http://", true) || dest.startsWith("https://", true)) {
                        MarkdownInline.Link(
                            label = listOf(MarkdownInline.Text(alt.ifBlank { dest })),
                            url = dest
                        )
                    } else {
                        MarkdownInline.Text(alt.ifBlank { "[image]" })
                    }
                }
                is SoftLineBreak -> out += MarkdownInline.Text(" ")
                is HardLineBreak -> out += MarkdownInline.Text("\n")
                is HtmlInline -> {
                    val raw = node.literal.orEmpty().trim()
                    if (htmlBrRegex.matches(raw)) {
                        out += MarkdownInline.Text("\n")
                    }
                }
                else -> {
                    if (node.firstChild != null) {
                        out += mapInlineChildren(node, extracted, insideExplicitLink, depth + 1)
                    }
                }
            }
            node = node.next
        }
        return out
    }

    private fun appendTextWithMathAndLinks(
        raw: String,
        extracted: ExtractedMathText,
        insideExplicitLink: Boolean,
        out: MutableList<MarkdownInline>
    ) {
        if (extracted.inlineMath.isEmpty() || !raw.contains(extracted.tokenPrefix)) {
            appendTextWithAutoLinks(raw, insideExplicitLink, out)
            return
        }
        val inlineTokenRegex = Regex("${Regex.escape(extracted.tokenPrefix)}IM(\\d+)Z")
        var cursor = 0
        for (m in inlineTokenRegex.findAll(raw)) {
            if (m.range.first > cursor) {
                appendTextWithAutoLinks(raw.substring(cursor, m.range.first), insideExplicitLink, out)
            }
            val idx = m.groupValues[1].toIntOrNull()
            val latex = if (idx != null) extracted.inlineMath.getOrNull(idx) else null
            if (!latex.isNullOrBlank()) {
                out += MarkdownInline.InlineMath(latex)
            } else {
                out += MarkdownInline.Text(m.value)
            }
            cursor = m.range.last + 1
        }
        if (cursor < raw.length) {
            appendTextWithAutoLinks(raw.substring(cursor), insideExplicitLink, out)
        }
    }

    private fun appendTextWithAutoLinks(
        raw: String,
        insideExplicitLink: Boolean,
        out: MutableList<MarkdownInline>
    ) {
        if (raw.isEmpty()) return
        val hasUrl = !insideExplicitLink &&
            (raw.contains("http://", ignoreCase = true) || raw.contains("https://", ignoreCase = true))
        val hasWiki = raw.contains("[[")
        if (!hasUrl && !hasWiki) {
            out += MarkdownInline.Text(raw)
            return
        }

        val matches = mutableListOf<Triple<Int, Int, MarkdownInline>>()
        if (hasWiki) {
            for (m in wikiLinkRegex.findAll(raw)) {
                val target = m.groupValues[1].trim()
                if (target.isEmpty()) continue
                matches += Triple(m.range.first, m.range.last + 1, MarkdownInline.WikiLink(target))
            }
        }
        if (hasUrl) {
            for (m in autoLinkRegex.findAll(raw)) {
                val start = m.range.first
                if (start > 0 && !raw[start - 1].isWhitespace() && raw[start - 1] != '(') continue
                val trimmedUrl = trimTrailingUrlPunctuation(m.value)
                if (trimmedUrl.length <= "https://".length) continue
                matches += Triple(
                    start,
                    start + trimmedUrl.length,
                    MarkdownInline.Link(label = listOf(MarkdownInline.Text(trimmedUrl)), url = trimmedUrl)
                )
            }
        }
        if (matches.isEmpty()) {
            out += MarkdownInline.Text(raw)
            return
        }

        matches.sortWith(compareBy<Triple<Int, Int, MarkdownInline>> { it.first }
            .thenBy { if (it.third is MarkdownInline.WikiLink) 0 else 1 })

        var cursor = 0
        for ((start, end, node) in matches) {
            if (start < cursor) continue
            if (start > cursor) {
                out += MarkdownInline.Text(raw.substring(cursor, start))
            }
            out += node
            cursor = end
        }
        if (cursor < raw.length) {
            out += MarkdownInline.Text(raw.substring(cursor))
        }
    }

    private fun trimTrailingUrlPunctuation(rawUrl: String): String {
        var end = rawUrl.length
        while (end > 0) {
            val last = rawUrl[end - 1]
            if (last in charArrayOf('.', ',', ';', ':', '!', '?')) {
                end--
            } else if (last == ')') {
                val slice = rawUrl.substring(0, end)
                if (slice.count { it == '(' } >= slice.count { it == ')' }) break
                end--
            } else {
                break
            }
        }
        return rawUrl.substring(0, end)
    }

    private fun collectTextFallback(node: Node, extracted: ExtractedMathText): String {
        val sb = StringBuilder()
        fun walk(n: Node) {
            when (n) {
                is Text -> sb.append(n.literal.orEmpty())
                is Code -> sb.append(n.literal.orEmpty())
                is SoftLineBreak -> sb.append(' ')
                is HardLineBreak -> sb.append('\n')
                else -> {
                    var c = n.firstChild
                    while (c != null) {
                        walk(c)
                        c = c.next
                    }
                }
            }
        }
        walk(node)
        var text = sb.toString()
        if (extracted.inlineMath.isNotEmpty() && text.contains(extracted.tokenPrefix)) {
            text = Regex("${Regex.escape(extracted.tokenPrefix)}IM(\\d+)Z").replace(text) { m ->
                val idx = m.groupValues[1].toIntOrNull()
                val latex = if (idx != null) extracted.inlineMath.getOrNull(idx) else null
                if (latex != null) "\$$latex\$" else m.value
            }
        }
        if (extracted.displayMath.isNotEmpty() && text.contains(extracted.tokenPrefix)) {
            text = Regex("${Regex.escape(extracted.tokenPrefix)}DM(\\d+)Z").replace(text) { m ->
                val idx = m.groupValues[1].toIntOrNull()
                val latex = if (idx != null) extracted.displayMath.getOrNull(idx) else null
                if (latex != null) "\$\$$latex\$\$" else m.value
            }
        }
        return text
    }

    /**
     * Shields fenced code blocks and inline code spans while extracting `$$...$$` display math
     * and `$...$` inline math into alphanumeric sentinel placeholders before CommonMark parsing.
     * Preserves exact line counts for multi-line display math blocks so `SourceSpan.lineIndex`
     * remains aligned with the original raw Markdown.
     */
    private fun extractMathOutsideCode(input: String): ExtractedMathText {
        var prefix = "ZXQNM"
        while (input.contains(prefix)) {
            prefix += "X"
        }

        val displayMath = mutableListOf<String>()
        val inlineMath = mutableListOf<String>()
        val out = StringBuilder(input.length + 32)
        val len = input.length

        var i = 0
        var activeFenceChar: Char? = null
        var activeFenceLen = 0
        var atLineStart = true

        while (i < len) {
            // 1. Fenced code block lines (``` or ~~~)
            if (atLineStart) {
                val fenceProbe = matchFenceLine(input, i)
                if (fenceProbe != null) {
                    val (fenceChar, fenceLen, lineEnd) = fenceProbe
                    if (activeFenceChar == null) {
                        activeFenceChar = fenceChar
                        activeFenceLen = fenceLen
                    } else if (fenceChar == activeFenceChar && fenceLen >= activeFenceLen &&
                        isOnlyWhitespaceUntil(input, i + fenceLen, lineEnd)
                    ) {
                        activeFenceChar = null
                        activeFenceLen = 0
                    }
                    out.append(input, i, lineEnd)
                    i = lineEnd
                    if (i < len && input[i] == '\n') {
                        out.append('\n')
                        i++
                        atLineStart = true
                    } else {
                        atLineStart = false
                    }
                    continue
                }
            }

            if (activeFenceChar != null) {
                val nextNl = input.indexOf('\n', i)
                if (nextNl == -1) {
                    out.append(input, i, len)
                    break
                } else {
                    out.append(input, i, nextNl + 1)
                    i = nextNl + 1
                    atLineStart = true
                    continue
                }
            }

            val ch = input[i]

            // 2. Inline code spans (`...`) verbatim
            if (ch == '`') {
                var tickLen = 0
                while (i + tickLen < len && input[i + tickLen] == '`') tickLen++
                val closeIdx = findClosingBackticks(input, i + tickLen, tickLen)
                if (closeIdx != -1) {
                    val endIdx = closeIdx + tickLen
                    out.append(input, i, endIdx)
                    i = endIdx
                    atLineStart = false
                    continue
                }
            }

            // 3. Preserve backslash escapes (e.g. \$50 stays escaped for CommonMark)
            if (ch == '\\' && i + 1 < len) {
                out.append(ch).append(input[i + 1])
                i += 2
                atLineStart = false
                continue
            }

            // 4. Display Math ($$ ... $$)
            if (ch == '$' && i + 1 < len && input[i + 1] == '$') {
                val closeIdx = findClosingDoubleDollar(input, i + 2)
                if (closeIdx != -1) {
                    val rawInner = input.substring(i + 2, closeIdx)
                    val trimmed = rawInner.trim()
                    if (trimmed.isNotEmpty()) {
                        val idx = displayMath.size
                        displayMath += trimmed
                        val newlineCount = rawInner.count { it == '\n' }
                        out.append(prefix).append("DM").append(idx).append('Z')
                        repeat(newlineCount) { out.append('\n') }
                        i = closeIdx + 2
                        atLineStart = false
                        continue
                    }
                }
            }

            // 5. Inline Math ($ ... $) within the same paragraph/block
            if (ch == '$' && (i + 1 >= len || input[i + 1] != '$')) {
                val closeIdx = findClosingSingleDollar(input, i + 1)
                if (closeIdx != -1) {
                    val rawBetween = input.substring(i + 1, closeIdx)
                    val trimmed = rawBetween.trim()
                    if (looksLikeInlineMath(trimmed, rawBetween)) {
                        val idx = inlineMath.size
                        inlineMath += trimmed
                        out.append(prefix).append("IM").append(idx).append('Z')
                        i = closeIdx + 1
                        atLineStart = false
                        continue
                    }
                }
            }

            out.append(ch)
            atLineStart = (ch == '\n')
            i++
        }

        return ExtractedMathText(
            text = out.toString(),
            tokenPrefix = prefix,
            displayMath = displayMath,
            inlineMath = inlineMath
        )
    }

    private fun matchFenceLine(text: String, lineStart: Int): Triple<Char, Int, Int>? {
        var pos = lineStart
        var spaces = 0
        while (pos < text.length && spaces < 3 && text[pos] == ' ') {
            pos++
            spaces++
        }
        if (pos >= text.length) return null
        val ch = text[pos]
        if (ch != '`' && ch != '~') return null
        var count = 0
        while (pos + count < text.length && text[pos + count] == ch) count++
        if (count < 3) return null
        val lineEnd = text.indexOf('\n', pos + count).let { if (it == -1) text.length else it }
        return Triple(ch, count, lineEnd)
    }

    private fun isOnlyWhitespaceUntil(text: String, start: Int, end: Int): Boolean {
        for (idx in start until end) {
            if (!text[idx].isWhitespace()) return false
        }
        return true
    }

    private fun findClosingBackticks(text: String, from: Int, len: Int): Int {
        var idx = from
        while (idx < text.length) {
            if (text[idx] == '\n') return -1
            if (text[idx] == '`') {
                var run = 0
                while (idx + run < text.length && text[idx + run] == '`') run++
                if (run == len) return idx
                idx += run
            } else {
                idx++
            }
        }
        return -1
    }

    private fun findClosingDoubleDollar(text: String, from: Int): Int {
        var i = from
        while (i < text.length - 1) {
            if (text[i] == '\\') {
                i += 2
                continue
            }
            if (text[i] == '$' && text[i + 1] == '$') {
                return i
            }
            i++
        }
        return -1
    }

    private fun findClosingSingleDollar(text: String, from: Int): Int {
        var i = from
        while (i < text.length) {
            val c = text[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '\n') {
                // Do not cross paragraph boundaries (blank lines)
                if (i + 1 < text.length && text[i + 1] == '\n') return -1
            }
            if (c == '$') {
                if (i + 1 < text.length && text[i + 1] == '$') return -1
                return i
            }
            i++
        }
        return -1
    }

    /**
     * A currency marker such as `$50 and formula $x_1$` must not consume the opening delimiter
     * for the following equation. Plain language between two dollar signs is not a math span;
     * recognizable TeX syntax, operators, or a compact variable expression still is.
     */
    private fun looksLikeInlineMath(value: String, rawBetween: String): Boolean {
        if (value.isBlank()) return false
        val hasMathSyntax = value.any { it in "\\_^=+*/<>|{}[]()+-" }
        if (hasMathSyntax) {
            // Currency amount spanning across plain English words to a later equation
            // (e.g. "$50 / yr and formula $x_1$") starts with digits and ends with whitespace.
            if (
                rawBetween.endsWith(" ") &&
                rawBetween.firstOrNull()?.isDigit() == true &&
                !value.contains('\\') &&
                multiLetterWordRegex.findAll(value).count() >= 2
            ) {
                return false
            }
            return true
        }

        if (rawBetween.any { it.isWhitespace() }) {
            return false
        }
        val words = multiLetterWordRegex.findAll(value).count()
        return words <= 1
    }
}
