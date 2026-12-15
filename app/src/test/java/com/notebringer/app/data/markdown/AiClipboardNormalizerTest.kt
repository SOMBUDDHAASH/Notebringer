package com.notebringer.app.data.markdown

import com.notebringer.app.data.local.util.FtsQuerySanitizer
import com.notebringer.app.data.pdf.PdfFilenameSanitizer
import com.notebringer.app.data.pkm.TriliumDateResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiClipboardNormalizerTest {

    @Test
    fun `converts inline and display delimiters while preserving latex macros and currency`() {
        val raw = """
            The read signal \( \overline{\text{RD}} \) and \(\text{IO}/\overline{\text{M}}\) cost \$50 or \$100.
            \[
            \begin{aligned}
            A &= \frac{1}{2} \begin{pmatrix} 1 & 0 \\ 0 & 1 \end{pmatrix}
            \end{aligned}
            \]
        """.trimIndent()

        val result = AiClipboardNormalizer.normalize(raw)

        assertTrue(result.markdown.contains("$\\overline{\\text{RD}}$"))
        assertTrue(result.markdown.contains("$\\text{IO}/\\overline{\\text{M}}$"))
        assertTrue(result.markdown.contains("\\$50"))
        assertTrue(result.markdown.contains("\\$100"))
        assertTrue(result.markdown.contains("$$\n\\begin{aligned}"))
        assertTrue(result.markdown.contains("\\end{aligned}\n$$"))
        assertEquals(1, result.displayMathCount)
        assertEquals(2, result.inlineMathCount)
    }

    @Test
    fun `preserves math backslashes braces and ordinary slash text without escaping`() {
        val raw = """
            $\text{bits}$ and $2^{20}$ and $\overline{\text{RD}}$; ratio I/O.
            $$\Sigma + 2^{20}$$
        """.trimIndent()

        val markdown = AiClipboardNormalizer.normalize(raw).markdown

        assertTrue(markdown.contains("$\\text{bits}$"))
        assertTrue(markdown.contains("$2^{20}$"))
        assertTrue(markdown.contains("$\\overline{\\text{RD}}$"))
        assertTrue(markdown.contains("I/O"))
        assertTrue(markdown.contains("$$\\Sigma + 2^{20}$$"))
        assertFalse(markdown.contains("\\backslash"))
        assertFalse(markdown.contains("\\{"))
    }

    @Test
    fun `shields fenced code blocks and inline code spans from delimiter conversion`() {
        val raw = """
            Use regex `\[a-z\]` and inline `\(x\)`.

            ```bash
            echo "\[not math\]"
            grep "\(foo\)" file.txt
            ```

            Actual math: \( x^2 + y^2 = z^2 \)
        """.trimIndent()

        val result = AiClipboardNormalizer.normalize(raw)

        assertTrue(result.markdown.contains("`\\[a-z\\]`"))
        assertTrue(result.markdown.contains("`\\(x\\)`"))
        assertTrue(result.markdown.contains("echo \"\\[not math\\]\""))
        assertTrue(result.markdown.contains("grep \"\\(foo\\)\" file.txt"))
        assertTrue(result.markdown.contains("\$x^2 + y^2 = z^2\$"))
        assertFalse(result.markdown.contains("echo \"\$\$"))
    }

    @Test
    fun `strips invisible unicode and normalizes non-breaking spaces`() {
        val raw = "\uFEFFHello\u200B\u00A0World\r\nNext\u200DLine"
        val result = AiClipboardNormalizer.normalize(raw)
        assertEquals("Hello World\nNextLine", result.markdown)
    }

    @Test
    fun `html fallback converts tables and code blocks when plain text lost structure`() {
        val plain = "Col1 Col2\nVal1 Val2"
        val html = """
            <div data-message-author-role="assistant">
              <h2>Summary</h2>
              <table>
                <tr><th>Signal</th><th>Active</th></tr>
                <tr><td>RD</td><td>Low</td></tr>
              </table>
              <pre><code class="language-c">int x = 1;</code></pre>
            </div>
        """.trimIndent()

        val result = AiClipboardNormalizer.normalize(plainText = plain, htmlText = html)

        assertEquals("CHATGPT", result.sourceApp)
        assertTrue(result.markdown.contains("## Summary"))
        assertTrue(result.markdown.contains("| Signal | Active |"))
        assertTrue(result.markdown.contains("| RD | Low |"))
        assertTrue(result.markdown.contains("```c\nint x = 1;\n```"))
        assertEquals(1, result.tableCount)
        assertEquals(1, result.codeBlockCount)
    }

    @Test
    fun `toSearchablePlainText extracts clean identifiers from latex and markdown`() {
        val md = "## Timing\nSignal \$\\text{IO}/\\overline{\\text{M}}\$ and [Spec](https://example.com)"
        val searchable = AiClipboardNormalizer.toSearchablePlainText(md)
        assertTrue(searchable.contains("Timing"))
        assertTrue(searchable.contains("IO M"))
        assertTrue(searchable.contains("Spec"))
        assertFalse(searchable.contains("\\overline"))
    }

    @Test
    fun `toSearchablePlainText strips begin end matrix environments without failing`() {
        val matrixMarkdown = """
            Linear transform:
            $$
            \begin{bmatrix}
            \alpha & 2 \\
            \overline{\text{WR}} & \frac{\gamma}{4}
            \end{bmatrix}
            $$
            with \begin{aligned} x_1 &= y_1 \end{aligned}
        """.trimIndent()

        val searchable = AiClipboardNormalizer.toSearchablePlainText(matrixMarkdown)

        assertTrue(searchable.contains("Linear transform"))
        assertTrue(searchable.contains("alpha"))
        assertTrue(searchable.contains("WR"))
        assertTrue(searchable.contains("gamma"))
        assertTrue(searchable.contains("x 1"))
        assertTrue(searchable.contains("y 1"))
        assertFalse(searchable.contains("bmatrix"))
        assertFalse(searchable.contains("aligned"))
        assertFalse(searchable.contains("\\begin"))
        assertFalse(searchable.contains("\\end"))
        assertFalse(searchable.contains("\\frac"))
        assertFalse(searchable.contains("\\overline"))
    }

    @Test
    fun `all hoisted regex patterns across parsers escape braces and brackets for Android ICU`() {
        val targets: List<Any> = listOf(
            AiClipboardNormalizer,
            MarkdownMathParser,
            SmartLinkDetector,
            FtsQuerySanitizer,
            PdfFilenameSanitizer,
            TriliumDateResolver
        )
        val collectedPatterns = mutableListOf<Pair<String, String>>()
        for (target in targets) {
            for (field in target::class.java.declaredFields) {
                field.isAccessible = true
                when (val value = field.get(target)) {
                    is Regex -> collectedPatterns += "${target::class.java.simpleName}.${field.name}" to value.pattern
                    is Iterable<*> -> value.forEachIndexed { idx, elem ->
                        if (elem is Regex) {
                            collectedPatterns += "${target::class.java.simpleName}.${field.name}[$idx]" to elem.pattern
                        }
                    }
                }
            }
        }

        // Sanity guard so reflection never silently collects zero patterns
        assertTrue("Expected >= 25 patterns from AiClipboardNormalizer", collectedPatterns.count {
            it.first.startsWith("AiClipboardNormalizer.")
        } >= 25)

        val violations = collectedPatterns.mapNotNull { (label, pattern) ->
            findIcuRegexViolation(pattern)?.let { msg -> "$label -> $msg (pattern: $pattern)" }
        }
        assertTrue("Android ICU regex safety violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    private fun findIcuRegexViolation(pattern: String): String? {
        var inCharClass = false
        var charClassJustOpened = false
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (ch == '\\') {
                // Skip escaped token cleanly; allow \p{...} and \P{...} property blocks outside/inside
                if (i + 1 < pattern.length && (pattern[i + 1] == 'p' || pattern[i + 1] == 'P') &&
                    i + 2 < pattern.length && pattern[i + 2] == '{'
                ) {
                    val closeProp = pattern.indexOf('}', i + 3)
                    if (closeProp == -1) return "unclosed Unicode property at index $i"
                    i = closeProp + 1
                    charClassJustOpened = false
                    continue
                }
                i += 2
                charClassJustOpened = false
                continue
            }

            if (inCharClass) {
                if (ch == '^' && charClassJustOpened) {
                    charClassJustOpened = false
                    i++
                    continue
                }
                when (ch) {
                    '[' -> return "unescaped '[' inside character class at index $i"
                    '{' -> return "unescaped literal '{' inside character class at index $i"
                    '}' -> return "unescaped literal '}' inside character class at index $i"
                    ']' -> {
                        inCharClass = false
                    }
                }
                charClassJustOpened = false
                i++
                continue
            }

            when (ch) {
                '[' -> {
                    inCharClass = true
                    charClassJustOpened = true
                    i++
                }
                ']' -> return "unescaped literal ']' outside character class at index $i"
                '{' -> {
                    val quantifierMatch = VALID_QUANTIFIER_AT.matchAt(pattern, i)
                        ?: return "unescaped literal '{' outside quantifier at index $i"
                    i = quantifierMatch.range.last + 1
                }
                '}' -> return "unescaped literal '}' outside quantifier at index $i"
                else -> i++
            }
        }
        return if (inCharClass) "unclosed character class '['" else null
    }

    companion object {
        private val VALID_QUANTIFIER_AT = Regex("\\{\\d+(?:,\\d*)?\\}")
    }

    @Test
    fun `caps oversized clipboard input safely without crashing`() {
        val huge = "x".repeat(150_000)
        val result = AiClipboardNormalizer.normalize(huge)
        assertTrue(result.markdown.length <= AiClipboardNormalizer.MAX_INPUT_CHARS)
    }
}
