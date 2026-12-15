package com.notebringer.app.data.markdown

/**
 * Normalizes clipboard payloads copied from AI chat assistants (ChatGPT, Gemini, Claude)
 * into clean GFM Markdown with `$ ... $` and `$$ ... $$` LaTeX delimiters while shielding
 * fenced code blocks and inline code spans from unintended delimiter conversions.
 */
data class NormalizedClipboardResult(
    val markdown: String,
    val sourceApp: String?,
    val displayMathCount: Int,
    val inlineMathCount: Int,
    val codeBlockCount: Int,
    val tableCount: Int
)

object AiClipboardNormalizer {

    const val MAX_INPUT_CHARS = 100_000
    private const val MAX_HTML_CHARS = 250_000

    private val invisibleUnicodeRegex = Regex("[\u200B\u200C\u200D\uFEFF\u2060]")
    private val collapseWhitespaceRegex = Regex("\\s+")
    private val collapseBlankLinesRegex = Regex("\n{3,}")
    private val searchableMarkdownLinkRegex = Regex("\\[([^\\]]+)\\]\\(([^)]+)\\)")
    private val searchableLatexEnvRegex = Regex("\\\\(?:begin|end)\\{[^\\}]+\\}")
    private val latexCommandRegex = Regex("\\\\([a-zA-Z]+)\\*?")
    private val searchableCodeFenceRegex = Regex("```[a-zA-Z0-9_+-]*")
    private val searchableStripPunctRegex = Regex("[`$\\\\\\{\\}()\\[\\]#>*|~_=^/]+")

    private val htmlHeadingDetectRegex = Regex("<h[1-6]\\b", RegexOption.IGNORE_CASE)
    private val plainHeadingDetectRegex = Regex("(?m)^#{1,6}\\s+")
    private val dropNonContentTagsRegex = Regex("(?is)<(script|style|head)\\b[^>]*>.*?</\\1>")
    private val katexDisplaySpanRegex = Regex(
        "(?is)<span[^>]*class=[\"'][^\"']*katex-display[^\"']*[\"'][^>]*>.*?<annotation[^>]*encoding=[\"']application/x-tex[\"'][^>]*>(.*?)</annotation>.*?</span>\\s*</span>"
    )
    private val katexAnnotationRegex = Regex("(?is)<annotation[^>]*encoding=[\"']application/x-tex[\"'][^>]*>(.*?)</annotation>")
    private val preCodeLangRegex = Regex(
        "(?is)<pre[^>]*>\\s*<code(?:[^>]*class=[\"'][^\"']*language-([a-zA-Z0-9_+#-]+)[^\"']*[\"'])?[^>]*>(.*?)</code>\\s*</pre>"
    )
    private val preTagRegex = Regex("(?is)<pre[^>]*>(.*?)</pre>")
    private val tableTagRegex = Regex("(?is)<table[^>]*>(.*?)</table>")
    private val headingTagRegexes: List<Regex> = (1..6).map { level ->
        Regex("(?is)<h$level\\b[^>]*>(.*?)</h$level>")
    }
    private val blockquoteTagRegex = Regex("(?is)<blockquote[^>]*>(.*?)</blockquote>")
    private val hrTagRegex = Regex("(?is)<hr\\s*/?>")
    private val brTagRegex = Regex("(?is)<br\\s*/?>")
    private val pTagRegex = Regex("(?is)<p\\b[^>]*>(.*?)</p>")
    private val blockContainerTagRegex = Regex("(?is)</?(?:div|section|article|main|span)[^>]*>")
    private val tableRowTagRegex = Regex("(?is)<tr[^>]*>(.*?)</tr>")
    private val tableCellTagRegex = Regex("(?is)<(th|td)\\b[^>]*>(.*?)</\\1>")
    private val innerListTagRegex = Regex("(?is)<(ul|ol)\\b[^>]*>((?:(?!</?(?:ul|ol)\\b).)*)</\\1>")
    private val listItemTagRegex = Regex("(?is)<li\\b[^>]*>(.*?)</li>")
    private val anchorTagRegex = Regex("(?is)<a\\b[^>]*href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>")
    private val inlineCodeTagRegex = Regex("(?is)<code\\b[^>]*>(.*?)</code>")
    private val boldTagRegex = Regex("(?is)<(strong|b)\\b[^>]*>(.*?)</\\1>")
    private val italicTagRegex = Regex("(?is)<(em|i)\\b[^>]*>(.*?)</\\1>")
    private val strikeTagRegex = Regex("(?is)<(del|s)\\b[^>]*>(.*?)</\\1>")
    private val anyHtmlTagRegex = Regex("<[^>]+>")
    private val hexEntityRegex = Regex("&#x([0-9a-fA-F]+);")
    private val decEntityRegex = Regex("&#(\\d+);")

    fun normalize(
        plainText: String?,
        htmlText: String? = null
    ): NormalizedClipboardResult {
        val sourceApp = detectSourceApp(htmlText, plainText)
        val rawPlain = plainText.orEmpty().let {
            if (it.length > MAX_INPUT_CHARS) it.substring(0, MAX_INPUT_CHARS) else it
        }
        val rawHtml = htmlText.orEmpty().let {
            if (it.length > MAX_HTML_CHARS) it.substring(0, MAX_HTML_CHARS) else it
        }

        val chosenRaw = if (shouldPreferHtmlConversion(rawPlain, rawHtml)) {
            runCatching { convertHtmlToMarkdown(rawHtml) }
                .getOrElse { rawPlain }
                .ifBlank { rawPlain }
        } else {
            rawPlain
        }.let {
            if (it.length > MAX_INPUT_CHARS) it.substring(0, MAX_INPUT_CHARS) else it
        }

        val cleaned = cleanWhitespaceAndArtifacts(chosenRaw)
        val normalized = runCatching { normalizeMathDelimitersOutsideCode(cleaned) }
            .getOrElse { cleaned }

        val blocks = MarkdownMathParser.parse(normalized)
        val displayCount = countDisplayMath(blocks)
        val inlineCount = countInlineMath(blocks)
        val codeCount = countCodeBlocks(blocks)
        val tableCount = countTables(blocks)

        return NormalizedClipboardResult(
            markdown = normalized,
            sourceApp = sourceApp,
            displayMathCount = displayCount,
            inlineMathCount = inlineCount,
            codeBlockCount = codeCount,
            tableCount = tableCount
        )
    }

    fun detectSourceApp(htmlText: String?, plainText: String?): String? {
        val html = htmlText?.lowercase().orEmpty()
        val plain = plainText?.lowercase().orEmpty()
        return when {
            html.contains("chatgpt.com") ||
                html.contains("chat.openai.com") ||
                html.contains("data-message-author-role") ||
                html.contains("data-start=") -> "CHATGPT"
            html.contains("gemini.google.com") ||
                html.contains("bard.google.com") ||
                html.contains("model-response") ||
                html.contains("message-content") -> "GEMINI"
            html.contains("claude.ai") ||
                html.contains("font-claude") ||
                html.contains("data-is-streaming") ||
                (html.contains("anthropic") && plain.isNotEmpty()) -> "CLAUDE"
            else -> null
        }
    }

    internal fun cleanWhitespaceAndArtifacts(input: String): String =
        input
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(invisibleUnicodeRegex, "")
            .replace('\u00A0', ' ')
            .trim()

    internal fun normalizeMathDelimitersOutsideCode(input: String): String {
        if (input.isEmpty()) return ""

        val out = StringBuilder(input.length + 32)
        val len = input.length
        var i = 0
        var activeFenceChar: Char? = null
        var activeFenceLen = 0
        var atLineStart = true

        while (i < len) {
            // 1. Detect opening or closing fenced code block at start of line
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

            // Inside fenced code block: copy verbatim until line end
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

            val c = input[i]

            // 2. Inline code span (`...` or ``...``) — copy verbatim
            if (c == '`') {
                var tickLen = 0
                while (i + tickLen < len && input[i + tickLen] == '`') tickLen++
                val closingIdx = findMatchingBacktickRun(input, i + tickLen, tickLen)
                if (closingIdx != -1) {
                    val endIdx = closingIdx + tickLen
                    out.append(input, i, endIdx)
                    i = endIdx
                    atLineStart = false
                    continue
                }
            }

            // 3. Preserve escaped dollar signs (\$50, \$100) verbatim
            if (c == '\\' && i + 1 < len && input[i + 1] == '$') {
                out.append("\\$")
                i += 2
                atLineStart = false
                continue
            }

            // 4. Display math \[ ... \] -> $$ ... $$
            if (c == '\\' && i + 1 < len && input[i + 1] == '[') {
                val closeIdx = findClosingLatexDelimiter(input, i + 2, ']')
                if (closeIdx != -1) {
                    val inner = input.substring(i + 2, closeIdx)
                    val isMultiline = inner.contains('\n')
                    val trimmedInner = inner.trim()
                    if (isMultiline) {
                        if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
                        out.append("$$\n")
                        out.append(trimmedInner)
                        out.append("\n$$")
                    } else {
                        out.append("$$")
                        out.append(trimmedInner)
                        out.append("$$")
                    }
                    i = closeIdx + 2
                    atLineStart = false
                    continue
                }
            }

            // 5. Inline math \( ... \) -> $ ... $
            if (c == '\\' && i + 1 < len && input[i + 1] == '(') {
                val closeIdx = findClosingLatexDelimiter(input, i + 2, ')')
                if (closeIdx != -1) {
                    val inner = input.substring(i + 2, closeIdx).trim()
                    out.append('$').append(inner).append('$')
                    i = closeIdx + 2
                    atLineStart = false
                    continue
                }
            }

            out.append(c)
            atLineStart = (c == '\n')
            i++
        }

        return out.toString()
    }

    /**
     * Projects Markdown + LaTeX into clean searchable words/identifiers for Room FTS4 `plain_text_cache`.
     * Example: `\text{IO}/\overline{\text{M}}` -> `"IO M"`.
     */
    fun toSearchablePlainText(markdown: String): String {
        if (markdown.isBlank()) return ""
        return runCatching {
            var text = cleanWhitespaceAndArtifacts(markdown)

            // Replace Markdown links [label](url) -> label url
            text = text.replace(searchableMarkdownLinkRegex, "$1 $2")

            // Unwrap common LaTeX wrapper commands while keeping arguments
            text = text.replace(searchableLatexEnvRegex, " ")
            text = text.replace(latexCommandRegex) { match ->
                val cmd = match.groupValues[1]
                if (cmd in GREEK_AND_SYMBOL_WORDS) " $cmd " else " "
            }

            // Remove Markdown/LaTeX structural punctuation while keeping letters, digits, underscores
            text
                .replace(searchableCodeFenceRegex, " ")
                .replace(searchableStripPunctRegex, " ")
                .replace(collapseWhitespaceRegex, " ")
                .trim()
        }.getOrElse {
            cleanWhitespaceAndArtifacts(markdown)
                .replace(collapseWhitespaceRegex, " ")
                .trim()
        }
    }

    private fun shouldPreferHtmlConversion(plain: String, html: String): Boolean {
        if (html.isBlank()) return false
        if (plain.isBlank()) return true

        val htmlHasTable = html.contains("<table", ignoreCase = true)
        val plainHasPipeTable = plain.contains("\n|") && plain.contains("---")
        if (htmlHasTable && !plainHasPipeTable) return true

        val htmlHasPre = html.contains("<pre", ignoreCase = true)
        val plainHasFences = plain.contains("```") || plain.contains("~~~")
        if (htmlHasPre && !plainHasFences) return true

        val htmlHasHeading = htmlHeadingDetectRegex.containsMatchIn(html)
        val plainHasHeading = plainHeadingDetectRegex.containsMatchIn(plain)
        return htmlHasHeading && !plainHasHeading
    }

    internal fun convertHtmlToMarkdown(html: String): String {
        var doc = html
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        // Drop non-content style/script blocks
        doc = doc.replace(dropNonContentTagsRegex, "")

        // Prefer KaTeX TeX annotation if clipboard HTML embeds rendered KaTeX spans
        doc = doc.replace(katexDisplaySpanRegex) { m ->
            "\n$$\n${decodeHtmlEntities(m.groupValues[1]).trim()}\n$$\n"
        }
        doc = doc.replace(katexAnnotationRegex) { m ->
            "\$${decodeHtmlEntities(m.groupValues[1]).trim()}\$"
        }

        // Code blocks <pre><code class="language-xx">...</code></pre>
        doc = doc.replace(preCodeLangRegex) { m ->
            val lang = m.groupValues[1]
            val body = decodeHtmlEntities(stripAllTags(m.groupValues[2])).trim('\n')
            "\n```$lang\n$body\n```\n\n"
        }
        doc = doc.replace(preTagRegex) { m ->
            val body = decodeHtmlEntities(stripAllTags(m.groupValues[1])).trim('\n')
            "\n```\n$body\n```\n\n"
        }

        // Tables
        doc = doc.replace(tableTagRegex) { m ->
            convertHtmlTableToGfm(m.groupValues[1])
        }

        // Headings
        headingTagRegexes.forEachIndexed { idx, regex ->
            val prefix = "#".repeat(idx + 1)
            doc = doc.replace(regex) { m ->
                "\n$prefix ${convertInlineHtml(m.groupValues[1]).trim()}\n\n"
            }
        }

        // Blockquotes
        doc = doc.replace(blockquoteTagRegex) { m ->
            val inner = convertInlineHtml(m.groupValues[1]).trim()
            val quoted = inner.lines().joinToString("\n") { "> $it" }
            "\n$quoted\n\n"
        }

        // Lists (supports nested ul/ol cleanly via iterative inner-to-outer pass)
        doc = convertHtmlLists(doc)

        // Horizontal rules & breaks
        doc = doc.replace(hrTagRegex, "\n---\n\n")
        doc = doc.replace(brTagRegex, "\n")

        // Paragraphs & divs
        doc = doc.replace(pTagRegex) { m ->
            "${convertInlineHtml(m.groupValues[1]).trim()}\n\n"
        }
        doc = doc.replace(blockContainerTagRegex, "\n")

        doc = convertInlineHtml(doc)
        doc = stripAllTags(doc)
        doc = decodeHtmlEntities(doc)

        return doc.replace(collapseBlankLinesRegex, "\n\n").trim()
    }

    private fun convertHtmlTableToGfm(tableHtml: String): String {
        val rows = tableRowTagRegex.findAll(tableHtml).map { rowMatch ->
            tableCellTagRegex.findAll(rowMatch.groupValues[1]).map { cell ->
                convertInlineHtml(stripAllTags(cell.groupValues[2]))
                    .replace('\n', ' ')
                    .replace("|", "\\|")
                    .trim()
            }.toList()
        }.filter { it.isNotEmpty() }.toList()

        if (rows.isEmpty()) return ""
        val colCount = rows.maxOf { it.size }
        val sb = StringBuilder("\n")
        val header = rows.first()
        sb.append("| ")
        for (c in 0 until colCount) {
            sb.append(header.getOrElse(c) { "" }).append(" | ")
        }
        sb.append("\n| ")
        for (c in 0 until colCount) {
            sb.append("--- | ")
        }
        sb.append('\n')
        for (r in 1 until rows.size) {
            val row = rows[r]
            sb.append("| ")
            for (c in 0 until colCount) {
                sb.append(row.getOrElse(c) { "" }).append(" | ")
            }
            sb.append('\n')
        }
        sb.append('\n')
        return sb.toString()
    }

    private fun convertHtmlLists(input: String): String {
        var doc = input
        // Replace innermost lists first so nested lists render with proper indentation
        var guard = 0
        while (guard++ < 12 && innerListTagRegex.containsMatchIn(doc)) {
            doc = innerListTagRegex.replace(doc) { match ->
                val isOrdered = match.groupValues[1].equals("ol", ignoreCase = true)
                val body = match.groupValues[2]
                var index = 1
                val items = listItemTagRegex.findAll(body).map { li ->
                    val rawItem = convertInlineHtml(li.groupValues[1]).trim()
                    val lines = rawItem.lines()
                    val bullet = if (isOrdered) "${index++}. " else "- "
                    buildString {
                        append(bullet).append(lines.firstOrNull().orEmpty().trim())
                        lines.drop(1).forEach { sub ->
                            if (sub.isNotBlank()) append("\n  ").append(sub)
                        }
                    }
                }.toList()
                if (items.isEmpty()) "" else "\n" + items.joinToString("\n") + "\n\n"
            }
        }
        return doc
    }

    private fun convertInlineHtml(html: String): String {
        var out = html
        out = out.replace(anchorTagRegex) { m ->
            val href = decodeHtmlEntities(m.groupValues[1]).trim()
            val label = stripAllTags(m.groupValues[2]).trim().ifEmpty { href }
            "[$label]($href)"
        }
        out = out.replace(inlineCodeTagRegex) { m ->
            "`${decodeHtmlEntities(stripAllTags(m.groupValues[1])).trim()}`"
        }
        out = out.replace(boldTagRegex) { m ->
            "**${m.groupValues[2].trim()}**"
        }
        out = out.replace(italicTagRegex) { m ->
            "*${m.groupValues[2].trim()}*"
        }
        out = out.replace(strikeTagRegex) { m ->
            "~~${m.groupValues[2].trim()}~~"
        }
        return out
    }

    private fun stripAllTags(input: String): String =
        input.replace(anyHtmlTagRegex, "")

    private fun decodeHtmlEntities(input: String): String {
        var s = input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        s = hexEntityRegex.replace(s) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
        }
        s = decEntityRegex.replace(s) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
        }
        return s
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

    private fun findMatchingBacktickRun(text: String, from: Int, targetLen: Int): Int {
        var idx = from
        while (idx < text.length) {
            if (text[idx] == '\n') return -1
            if (text[idx] == '`') {
                var run = 0
                while (idx + run < text.length && text[idx + run] == '`') run++
                if (run == targetLen) return idx
                idx += run
            } else {
                idx++
            }
        }
        return -1
    }

    private fun findClosingLatexDelimiter(text: String, from: Int, closeBracket: Char): Int {
        var i = from
        while (i < text.length - 1) {
            if (text[i] == '\\' && text[i + 1] == closeBracket) {
                return i
            }
            i++
        }
        return -1
    }

    private fun countDisplayMath(blocks: List<MarkdownBlock>): Int = blocks.sumOf { block ->
        when (block) {
            is MarkdownBlock.DisplayMath -> 1
            is MarkdownBlock.Blockquote -> countDisplayMath(block.children)
            is MarkdownBlock.BulletList -> block.items.sumOf { countDisplayMath(it.children) }
            is MarkdownBlock.OrderedList -> block.items.sumOf { countDisplayMath(it.children) }
            is MarkdownBlock.TaskList -> block.items.sumOf { countDisplayMath(it.children) }
            else -> 0
        }
    }

    private fun countInlineMath(blocks: List<MarkdownBlock>): Int {
        fun countInlines(inlines: List<MarkdownInline>): Int = inlines.sumOf { node ->
            when (node) {
                is MarkdownInline.InlineMath -> 1
                is MarkdownInline.Bold -> countInlines(node.children)
                is MarkdownInline.Italic -> countInlines(node.children)
                is MarkdownInline.Strikethrough -> countInlines(node.children)
                is MarkdownInline.Link -> countInlines(node.label)
                is MarkdownInline.WikiLink -> 0
                else -> 0
            }
        }

        return blocks.sumOf { block ->
            when (block) {
                is MarkdownBlock.Heading -> countInlines(block.inlines)
                is MarkdownBlock.Paragraph -> countInlines(block.inlines)
                is MarkdownBlock.Table -> block.headers.sumOf(::countInlines) +
                    block.rows.sumOf { row -> row.sumOf(::countInlines) }
                is MarkdownBlock.Blockquote -> countInlineMath(block.children)
                is MarkdownBlock.BulletList -> block.items.sumOf { countInlineMath(it.children) }
                is MarkdownBlock.OrderedList -> block.items.sumOf { countInlineMath(it.children) }
                is MarkdownBlock.TaskList -> block.items.sumOf {
                    countInlines(it.inlines) + countInlineMath(it.children)
                }
                else -> 0
            }
        }
    }

    private fun countCodeBlocks(blocks: List<MarkdownBlock>): Int = blocks.sumOf { block ->
        when (block) {
            is MarkdownBlock.CodeBlock -> 1
            is MarkdownBlock.Blockquote -> countCodeBlocks(block.children)
            is MarkdownBlock.BulletList -> block.items.sumOf { countCodeBlocks(it.children) }
            is MarkdownBlock.OrderedList -> block.items.sumOf { countCodeBlocks(it.children) }
            is MarkdownBlock.TaskList -> block.items.sumOf { countCodeBlocks(it.children) }
            else -> 0
        }
    }

    private fun countTables(blocks: List<MarkdownBlock>): Int = blocks.sumOf { block ->
        when (block) {
            is MarkdownBlock.Table -> 1
            is MarkdownBlock.Blockquote -> countTables(block.children)
            is MarkdownBlock.BulletList -> block.items.sumOf { countTables(it.children) }
            is MarkdownBlock.OrderedList -> block.items.sumOf { countTables(it.children) }
            is MarkdownBlock.TaskList -> block.items.sumOf { countTables(it.children) }
            else -> 0
        }
    }

    private val GREEK_AND_SYMBOL_WORDS = setOf(
        "alpha", "beta", "gamma", "delta", "epsilon", "zeta", "eta", "theta", "iota",
        "kappa", "lambda", "mu", "nu", "xi", "pi", "rho", "sigma", "tau", "upsilon",
        "phi", "chi", "psi", "omega", "Gamma", "Delta", "Theta", "Lambda", "Xi",
        "Pi", "Sigma", "Phi", "Psi", "Omega", "sum", "int", "prod", "lim", "infty"
    )
}
