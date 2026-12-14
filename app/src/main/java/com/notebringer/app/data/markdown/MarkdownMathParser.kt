package com.notebringer.app.data.markdown

/**
 * Pure-Kotlin GitHub-Flavored Markdown & LaTeX AST parser.
 */
object MarkdownMathParser {

    private val headingRegex = Regex("^\\s{0,3}(#{1,6})(?:\\s+(.*))?$")
    private val hrRegex = Regex("^\\s{0,3}(?:([-*_])\\s*){3,}$")
    private val fenceOpenRegex = Regex("^\\s{0,3}(`{3,}|~{3,})\\s*([^`~\\s]*).*$")
    private val tableAlignCellRegex = Regex("^:?-{1,}:?$")
    private val taskItemRegex = Regex("^(\\s*)[-*+]\\s+\\[([ xX])]\\s*(.*)$")
    private val bulletItemRegex = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val orderedItemRegex = Regex("^(\\s*)(\\d{1,9})[.)]\\s+(.*)$")
    private val blockquoteRegex = Regex("^\\s{0,3}>\\s?(.*)$")

    fun parse(markdown: String): List<MarkdownBlock> {
        if (markdown.isBlank()) return emptyList()
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        return parseLines(lines, baseLineOffset = 0)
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

    private fun parseLines(lines: List<String>, baseLineOffset: Int): List<MarkdownBlock> {
        val blocks = mutableListOf<MarkdownBlock>()
        var i = 0

        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) {
                i++
                continue
            }

            // 1. Fenced Code Block (```lang or ~~~lang)
            val fenceMatch = fenceOpenRegex.matchEntire(line)
            if (fenceMatch != null) {
                val fence = fenceMatch.groupValues[1]
                val fenceChar = fence[0]
                val fenceLen = fence.length
                val language = fenceMatch.groupValues[2].trim()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size) {
                    val candidate = lines[i].trim()
                    if (candidate.length >= fenceLen &&
                        candidate.all { it == fenceChar }
                    ) {
                        i++
                        break
                    }
                    codeLines += lines[i]
                    i++
                }
                blocks += MarkdownBlock.CodeBlock(
                    language = language,
                    code = codeLines.joinToString("\n")
                )
                continue
            }

            // 2. Display Math Block ($$ ... $$ single-line or multi-line)
            val trimmed = line.trim()
            if (trimmed.startsWith("$$")) {
                if (trimmed.length > 4 && trimmed.endsWith("$$")) {
                    val inner = trimmed.substring(2, trimmed.length - 2).trim()
                    blocks += MarkdownBlock.DisplayMath(inner)
                    i++
                    continue
                } else {
                    val mathLines = mutableListOf<String>()
                    val firstRemainder = trimmed.removePrefix("$$").trim()
                    if (firstRemainder.isNotEmpty()) mathLines += firstRemainder
                    i++
                    while (i < lines.size) {
                        val cur = lines[i]
                        val curTrimmed = cur.trim()
                        val endIdx = curTrimmed.indexOf("$$")
                        if (endIdx != -1) {
                            val before = curTrimmed.substring(0, endIdx).trim()
                            if (before.isNotEmpty()) mathLines += before
                            i++
                            break
                        } else {
                            mathLines += cur
                            i++
                        }
                    }
                    blocks += MarkdownBlock.DisplayMath(mathLines.joinToString("\n").trim())
                    continue
                }
            }

            // 3. Heading (# .. ######)
            val headingMatch = headingRegex.matchEntire(line)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                val content = headingMatch.groupValues[2].trim().trimEnd('#').trimEnd()
                blocks += MarkdownBlock.Heading(level, parseInlines(content))
                i++
                continue
            }

            // 4. Horizontal Rule (---, ***, ___)
            if (hrRegex.matches(line)) {
                blocks += MarkdownBlock.HorizontalRule
                i++
                continue
            }

            // 5. Blockquote (>)
            if (blockquoteRegex.matches(line)) {
                val quoteLines = mutableListOf<String>()
                val startOffset = baseLineOffset + i
                while (i < lines.size) {
                    val qMatch = blockquoteRegex.matchEntire(lines[i]) ?: break
                    quoteLines += qMatch.groupValues[1]
                    i++
                }
                blocks += MarkdownBlock.Blockquote(parseLines(quoteLines, startOffset))
                continue
            }

            // 6. GFM Pipe Table
            if (i + 1 < lines.size && looksLikeTableRow(line) && isTableDelimiterRow(lines[i + 1])) {
                val headerCells = splitTableRow(line)
                val alignments = parseTableAlignments(lines[i + 1], headerCells.size)
                val rows = mutableListOf<List<List<MarkdownInline>>>()
                i += 2
                while (i < lines.size && lines[i].isNotBlank() && looksLikeTableRow(lines[i])) {
                    val cells = splitTableRow(lines[i])
                    val normalizedRow = (0 until headerCells.size).map { idx ->
                        parseInlines(cells.getOrElse(idx) { "" })
                    }
                    rows += normalizedRow
                    i++
                }
                blocks += MarkdownBlock.Table(
                    headers = headerCells.map(::parseInlines),
                    alignments = alignments,
                    rows = rows
                )
                continue
            }

            // 7. Task List (- [ ] / - [x])
            if (taskItemRegex.matches(line)) {
                val (taskList, consumed) = parseTaskList(lines, i, baseLineOffset)
                blocks += taskList
                i += consumed
                continue
            }

            // 8. Bullet List (- / * / +)
            if (bulletItemRegex.matches(line)) {
                val (bulletList, consumed) = parseBulletList(lines, i, baseLineOffset)
                blocks += bulletList
                i += consumed
                continue
            }

            // 9. Ordered List (1. / 1))
            if (orderedItemRegex.matches(line)) {
                val (orderedList, consumed) = parseOrderedList(lines, i, baseLineOffset)
                blocks += orderedList
                i += consumed
                continue
            }

            // 10. Paragraph (collect until blank line or another block opener)
            val paraLines = mutableListOf<String>()
            while (i < lines.size) {
                val cur = lines[i]
                if (cur.isBlank()) break
                if (paraLines.isNotEmpty() && isBlockStarter(lines, i)) break
                paraLines += cur.trim()
                i++
            }
            if (paraLines.isNotEmpty()) {
                blocks += MarkdownBlock.Paragraph(parseInlines(paraLines.joinToString(" ")))
            }
        }

        return blocks
    }

    private fun parseTaskList(
        lines: List<String>,
        startIndex: Int,
        baseLineOffset: Int
    ): Pair<MarkdownBlock.TaskList, Int> {
        val baseIndent = leadingIndentWidth(lines[startIndex])
        val items = mutableListOf<TaskListItem>()
        var i = startIndex

        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) {
                if (i + 1 < lines.size && taskItemRegex.matches(lines[i + 1]) &&
                    leadingIndentWidth(lines[i + 1]) == baseIndent
                ) {
                    i++
                    continue
                }
                break
            }
            val m = taskItemRegex.matchEntire(line)
            val indent = leadingIndentWidth(line)
            if (m == null || indent != baseIndent) break

            val checked = m.groupValues[2].equals("x", ignoreCase = true)
            val firstLine = m.groupValues[3]
            val lineNum = baseLineOffset + i
            i++

            val nestedLines = collectIndentedItemContinuation(lines, i, baseIndent)
            val childBlocks = if (nestedLines.isNotEmpty()) {
                val nestedOffset = baseLineOffset + i
                i += nestedLines.size
                parseLines(nestedLines, nestedOffset)
            } else {
                emptyList()
            }

            items += TaskListItem(
                checked = checked,
                sourceLineIndex = lineNum,
                inlines = parseInlines(firstLine),
                children = childBlocks
            )
        }

        return MarkdownBlock.TaskList(items) to (i - startIndex)
    }

    private fun parseBulletList(
        lines: List<String>,
        startIndex: Int,
        baseLineOffset: Int
    ): Pair<MarkdownBlock.BulletList, Int> {
        val baseIndent = leadingIndentWidth(lines[startIndex])
        val items = mutableListOf<ListItem>()
        var i = startIndex

        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) {
                if (i + 1 < lines.size && bulletItemRegex.matches(lines[i + 1]) &&
                    !taskItemRegex.matches(lines[i + 1]) &&
                    leadingIndentWidth(lines[i + 1]) == baseIndent
                ) {
                    i++
                    continue
                }
                break
            }
            if (taskItemRegex.matches(line)) break
            val m = bulletItemRegex.matchEntire(line)
            val indent = leadingIndentWidth(line)
            if (m == null || indent != baseIndent) break

            val itemLines = mutableListOf(m.groupValues[2])
            val itemBaseOffset = baseLineOffset + i
            i++
            val continuation = collectIndentedItemContinuation(lines, i, baseIndent)
            itemLines += continuation
            i += continuation.size

            items += ListItem(parseLines(itemLines, itemBaseOffset))
        }

        return MarkdownBlock.BulletList(items) to (i - startIndex)
    }

    private fun parseOrderedList(
        lines: List<String>,
        startIndex: Int,
        baseLineOffset: Int
    ): Pair<MarkdownBlock.OrderedList, Int> {
        val firstMatch = orderedItemRegex.matchEntire(lines[startIndex])
        val startNum = firstMatch?.groupValues?.get(2)?.toIntOrNull() ?: 1
        val baseIndent = leadingIndentWidth(lines[startIndex])
        val items = mutableListOf<ListItem>()
        var i = startIndex

        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) {
                if (i + 1 < lines.size && orderedItemRegex.matches(lines[i + 1]) &&
                    leadingIndentWidth(lines[i + 1]) == baseIndent
                ) {
                    i++
                    continue
                }
                break
            }
            val m = orderedItemRegex.matchEntire(line)
            val indent = leadingIndentWidth(line)
            if (m == null || indent != baseIndent) break

            val itemLines = mutableListOf(m.groupValues[3])
            val itemBaseOffset = baseLineOffset + i
            i++
            val continuation = collectIndentedItemContinuation(lines, i, baseIndent)
            itemLines += continuation
            i += continuation.size

            items += ListItem(parseLines(itemLines, itemBaseOffset))
        }

        return MarkdownBlock.OrderedList(startNum, items) to (i - startIndex)
    }

    private fun collectIndentedItemContinuation(
        lines: List<String>,
        startIndex: Int,
        parentIndent: Int
    ): List<String> {
        val collected = mutableListOf<String>()
        var i = startIndex
        while (i < lines.size) {
            val cur = lines[i]
            if (cur.isBlank()) {
                // Keep blank line only if next non-blank line is indented strictly deeper
                var lookAhead = i + 1
                while (lookAhead < lines.size && lines[lookAhead].isBlank()) lookAhead++
                if (lookAhead < lines.size && leadingIndentWidth(lines[lookAhead]) > parentIndent) {
                    collected += ""
                    i++
                    continue
                }
                break
            }
            val curIndent = leadingIndentWidth(cur)
            if (curIndent > parentIndent) {
                collected += stripIndent(cur, parentIndent + 2)
                i++
            } else {
                break
            }
        }
        return collected
    }

    private fun leadingIndentWidth(line: String): Int {
        var width = 0
        for (ch in line) {
            when (ch) {
                ' ' -> width++
                '\t' -> width += 2
                else -> return width
            }
        }
        return width
    }

    private fun stripIndent(line: String, maxSpaces: Int): String {
        var idx = 0
        var removed = 0
        while (idx < line.length && removed < maxSpaces) {
            when (line[idx]) {
                ' ' -> {
                    idx++
                    removed++
                }
                '\t' -> {
                    idx++
                    removed += 2
                }
                else -> break
            }
        }
        return line.substring(idx)
    }

    private fun isBlockStarter(lines: List<String>, index: Int): Boolean {
        val line = lines[index]
        return fenceOpenRegex.matches(line) ||
            line.trimStart().startsWith("$$") ||
            headingRegex.matches(line) ||
            hrRegex.matches(line) ||
            blockquoteRegex.matches(line) ||
            taskItemRegex.matches(line) ||
            bulletItemRegex.matches(line) ||
            orderedItemRegex.matches(line) ||
            (index + 1 < lines.size && looksLikeTableRow(line) && isTableDelimiterRow(lines[index + 1]))
    }

    private fun looksLikeTableRow(line: String): Boolean {
        val t = line.trim()
        return t.contains('|') && (t.startsWith('|') || t.split('|').size >= 2)
    }

    private fun isTableDelimiterRow(line: String): Boolean {
        val cells = splitTableRow(line)
        return cells.isNotEmpty() && cells.all { tableAlignCellRegex.matches(it.trim()) }
    }

    private fun splitTableRow(line: String): List<String> {
        var trimmed = line.trim()
        if (trimmed.startsWith('|')) trimmed = trimmed.substring(1)
        if (trimmed.endsWith('|') && !trimmed.endsWith("\\|")) {
            trimmed = trimmed.substring(0, trimmed.length - 1)
        }
        val cells = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < trimmed.length) {
            val ch = trimmed[i]
            if (ch == '\\' && i + 1 < trimmed.length && trimmed[i + 1] == '|') {
                cur.append('|')
                i += 2
            } else if (ch == '|') {
                cells += cur.toString().trim()
                cur.clear()
                i++
            } else {
                cur.append(ch)
                i++
            }
        }
        cells += cur.toString().trim()
        return cells
    }

    private fun parseTableAlignments(delimiterLine: String, expectedCols: Int): List<TableAlignment> {
        val rawCells = splitTableRow(delimiterLine)
        return (0 until expectedCols).map { idx ->
            val cell = rawCells.getOrElse(idx) { "---" }.trim()
            when {
                cell.startsWith(':') && cell.endsWith(':') -> TableAlignment.CENTER
                cell.endsWith(':') -> TableAlignment.RIGHT
                else -> TableAlignment.LEFT
            }
        }
    }

    fun parseInlines(input: String): List<MarkdownInline> {
        if (input.isEmpty()) return emptyList()
        val result = mutableListOf<MarkdownInline>()
        val plainBuf = StringBuilder()
        var i = 0
        val len = input.length

        fun flushPlain() {
            if (plainBuf.isNotEmpty()) {
                result += MarkdownInline.Text(plainBuf.toString())
                plainBuf.clear()
            }
        }

        while (i < len) {
            val ch = input[i]

            // Escaped character (including \$ currency)
            if (ch == '\\' && i + 1 < len) {
                val next = input[i + 1]
                if (next == '$' || next == '*' || next == '_' || next == '~' ||
                    next == '[' || next == ']' || next == '`' || next == '\\'
                ) {
                    plainBuf.append(next)
                    i += 2
                    continue
                }
            }

            // Inline Code (`...` or ``...``)
            if (ch == '`') {
                var tickLen = 0
                while (i + tickLen < len && input[i + tickLen] == '`') tickLen++
                val closeIdx = findClosingBackticks(input, i + tickLen, tickLen)
                if (closeIdx != -1) {
                    flushPlain()
                    val code = input.substring(i + tickLen, closeIdx).trim()
                    result += MarkdownInline.InlineCode(code)
                    i = closeIdx + tickLen
                    continue
                }
            }

            // Inline Math ($...$)
            if (ch == '$' && (i + 1 >= len || input[i + 1] != '$')) {
                val closeIdx = findClosingDollar(input, i + 1)
                if (closeIdx != -1) {
                    val latex = input.substring(i + 1, closeIdx).trim()
                    if (latex.isNotEmpty()) {
                        flushPlain()
                        result += MarkdownInline.InlineMath(latex)
                        i = closeIdx + 1
                        continue
                    }
                }
            }

            // Markdown Link [label](url)
            if (ch == '[') {
                val linkMatch = matchMarkdownLink(input, i)
                if (linkMatch != null) {
                    val (labelText, url, nextIdx) = linkMatch
                    flushPlain()
                    result += MarkdownInline.Link(parseInlines(labelText), url)
                    i = nextIdx
                    continue
                }
            }

            // Auto-link https:// or http://
            if ((ch == 'h' || ch == 'H') &&
                (input.regionMatches(i, "https://", 0, 8, ignoreCase = true) ||
                    input.regionMatches(i, "http://", 0, 7, ignoreCase = true)) &&
                (i == 0 || input[i - 1].isWhitespace() || input[i - 1] == '(')
            ) {
                var end = i
                while (end < len && !input[end].isWhitespace()) end++
                // Trim trailing punctuation like '.', ',', ')', ';'
                while (end > i && input[end - 1] in charArrayOf('.', ',', ')', ';', ':', '!')) {
                    end--
                }
                val url = input.substring(i, end)
                flushPlain()
                result += MarkdownInline.Link(listOf(MarkdownInline.Text(url)), url)
                i = end
                continue
            }

            // Strikethrough ~~...~~
            if (ch == '~' && i + 1 < len && input[i + 1] == '~') {
                val closeIdx = input.indexOf("~~", i + 2)
                if (closeIdx != -1 && closeIdx > i + 2) {
                    flushPlain()
                    result += MarkdownInline.Strikethrough(parseInlines(input.substring(i + 2, closeIdx)))
                    i = closeIdx + 2
                    continue
                }
            }

            // Bold **...** or __...__
            if ((ch == '*' || ch == '_') && i + 1 < len && input[i + 1] == ch) {
                val marker = "$ch$ch"
                val closeIdx = findClosingEmphasis(input, i + 2, marker)
                if (closeIdx != -1 && closeIdx > i + 2) {
                    flushPlain()
                    result += MarkdownInline.Bold(parseInlines(input.substring(i + 2, closeIdx)))
                    i = closeIdx + 2
                    continue
                }
            }

            // Italic *...* or _..._
            if (ch == '*' || ch == '_') {
                val validWordUnderscore = ch == '_' &&
                    i > 0 && input[i - 1].isLetterOrDigit() &&
                    i + 1 < len && input[i + 1].isLetterOrDigit()
                if (!validWordUnderscore) {
                    val closeIdx = findClosingSingleEmphasis(input, i + 1, ch)
                    if (closeIdx != -1 && closeIdx > i + 1) {
                        flushPlain()
                        result += MarkdownInline.Italic(parseInlines(input.substring(i + 1, closeIdx)))
                        i = closeIdx + 1
                        continue
                    }
                }
            }

            plainBuf.append(ch)
            i++
        }

        flushPlain()
        return result
    }

    private fun findClosingBackticks(text: String, from: Int, len: Int): Int {
        var idx = from
        while (idx < text.length) {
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

    private fun findClosingDollar(text: String, from: Int): Int {
        var i = from
        while (i < text.length) {
            val c = text[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == '$') {
                if (i + 1 < text.length && text[i + 1] == '$') return -1
                return i
            }
            i++
        }
        return -1
    }

    private fun findClosingEmphasis(text: String, from: Int, marker: String): Int {
        var i = from
        while (i < text.length - 1) {
            if (text[i] == '\\') {
                i += 2
                continue
            }
            if (text[i] == '`') {
                var run = 0
                while (i + run < text.length && text[i + run] == '`') run++
                val closeTick = findClosingBackticks(text, i + run, run)
                if (closeTick != -1) {
                    i = closeTick + run
                    continue
                }
            }
            if (text[i] == '$' && (i + 1 >= text.length || text[i + 1] != '$')) {
                val closeMath = findClosingDollar(text, i + 1)
                if (closeMath != -1) {
                    i = closeMath + 1
                    continue
                }
            }
            if (text.regionMatches(i, marker, 0, 2)) {
                return i
            }
            i++
        }
        return -1
    }

    private fun findClosingSingleEmphasis(text: String, from: Int, marker: Char): Int {
        var i = from
        while (i < text.length) {
            if (text[i] == '\\') {
                i += 2
                continue
            }
            if (text[i] == '`') {
                var run = 0
                while (i + run < text.length && text[i + run] == '`') run++
                val closeTick = findClosingBackticks(text, i + run, run)
                if (closeTick != -1) {
                    i = closeTick + run
                    continue
                }
            }
            if (text[i] == '$' && (i + 1 >= text.length || text[i + 1] != '$')) {
                val closeMath = findClosingDollar(text, i + 1)
                if (closeMath != -1) {
                    i = closeMath + 1
                    continue
                }
            }
            if (text[i] == marker) {
                val isDouble = i + 1 < text.length && text[i + 1] == marker
                val isWordUnderscore = marker == '_' &&
                    i > 0 && text[i - 1].isLetterOrDigit() &&
                    i + 1 < text.length && text[i + 1].isLetterOrDigit()
                if (!isDouble && !isWordUnderscore) {
                    return i
                }
            }
            i++
        }
        return -1
    }

    private fun matchMarkdownLink(text: String, startIndex: Int): Triple<String, String, Int>? {
        var i = startIndex + 1
        var depth = 1
        while (i < text.length && depth > 0) {
            if (text[i] == '\\') {
                i += 2
                continue
            }
            when (text[i]) {
                '[' -> depth++
                ']' -> depth--
            }
            if (depth > 0) i++
        }
        if (depth != 0 || i + 1 >= text.length || text[i + 1] != '(') return null
        val label = text.substring(startIndex + 1, i)
        var urlIdx = i + 2
        var parenDepth = 1
        while (urlIdx < text.length && parenDepth > 0) {
            if (text[urlIdx] == '\\') {
                urlIdx += 2
                continue
            }
            when (text[urlIdx]) {
                '(' -> parenDepth++
                ')' -> parenDepth--
            }
            if (parenDepth > 0) urlIdx++
        }
        if (parenDepth != 0) return null
        val url = text.substring(i + 2, urlIdx).trim()
        return Triple(label, url, urlIdx + 1)
    }
}
