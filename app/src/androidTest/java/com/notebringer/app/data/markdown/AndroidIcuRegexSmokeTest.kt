package com.notebringer.app.data.markdown

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.notebringer.app.data.local.util.FtsQuerySanitizer
import com.notebringer.app.data.pdf.PdfFilenameSanitizer
import com.notebringer.app.data.pkm.TriliumDateResolver
import com.notebringer.app.data.pkm.TriliumSearchParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

/**
 * Verifies every regex-heavy parser and search utility against Android's native ICU regex engine
 * (`com.android.icu.util.regex.PatternNative`), catching literal `{` / `}` or character-class
 * differences that desktop JVM unit tests accept silently.
 */
@RunWith(AndroidJUnit4::class)
class AndroidIcuRegexSmokeTest {

    @Test
    fun parsersCompileAndExecuteCleanlyUnderAndroidIcuRegexEngine() {
        val sampleMarkdown = """
            # 8085 Control Bus Timing
            - [ ] Verify \(\overline{\text{RD}}\) and \[\begin{bmatrix} 1 & 0 \\ 0 & 1 \end{bmatrix}\]
            Cost is \$50 and equation $\text{IO}/\overline{\text{M}}$.
            Visit https://en.wikipedia.org/wiki/Signal_(electronics) or call 800-555-0140 on Dec 15, 2026.
            Jump to [[Digital Signal Processing]] for details.

            ```kotlin
            val regexTrap = "\\{keep[verbatim]}"
            ```
        """.trimIndent()

        val sampleHtml = """
            <div data-message-author-role="assistant">
              <h2>Timing Summary</h2>
              <ul><li>Item <strong>One</strong></li></ul>
              <table><tr><th>Pin</th><th>Level</th></tr><tr><td>RD</td><td>Low</td></tr></table>
              <pre><code class="language-c">int rd = 0;</code></pre>
            </div>
        """.trimIndent()

        val normalized = AiClipboardNormalizer.normalize(plainText = sampleMarkdown, htmlText = null)
        assertTrue(normalized.markdown.contains("$$"))
        assertTrue(normalized.inlineMathCount >= 2)

        val htmlNormalized = AiClipboardNormalizer.normalize(plainText = "Timing Summary", htmlText = sampleHtml)
        assertTrue(htmlNormalized.markdown.contains("| Pin | Level |"))
        assertEquals("CHATGPT", htmlNormalized.sourceApp)

        val searchable = AiClipboardNormalizer.toSearchablePlainText(normalized.markdown)
        assertTrue(searchable.contains("8085 Control Bus Timing"))
        assertTrue(searchable.contains("RD"))
        assertFalse(searchable.contains("bmatrix"))

        val ast = MarkdownMathParser.parse(normalized.markdown)
        assertTrue(ast.any { it is MarkdownBlock.Heading })
        assertTrue(ast.any { it is MarkdownBlock.TaskList })
        assertTrue(ast.any { it is MarkdownBlock.CodeBlock })

        val links = SmartLinkDetector.detect(normalized.markdown)
        assertTrue(links.any { it.kind == SmartLinkKind.URL && it.targetUri.endsWith("Signal_(electronics)") })
        assertTrue(links.any { it.kind == SmartLinkKind.PHONE })
        assertTrue(links.any { it.kind == SmartLinkKind.DATE })

        val parsedQuery = TriliumSearchParser.parse("#course=DSP dateModified>=TODAY-7 \"control bus\"")
        assertNotNull(parsedQuery.expression)
        assertTrue(parsedQuery.requiredPositiveFtsTerms.containsAll(listOf("control", "bus")))
        assertNotNull(TriliumDateResolver.parseDateRange("TODAY-7"))

        val fts = FtsQuerySanitizer.toPrefixQuery("IO/M \\overline{RD}")
        assertNotNull(fts)
    }

    @Test
    fun inlineLatexTokensRemainUnescapedOnAndroid() {
        val input = """$\text{bits}$, $2^{20}$, $\overline{\text{RD}}$, and I/O."""
        val normalized = AiClipboardNormalizer.normalize(input).markdown

        assertTrue(normalized.contains("$\\text{bits}$"))
        assertTrue(normalized.contains("$2^{20}$"))
        assertTrue(normalized.contains("$\\overline{\\text{RD}}$"))
        assertTrue(normalized.contains("I/O"))
        assertFalse(normalized.contains("\\backslash"))
        assertFalse(normalized.contains("\\{"))
        val math = MarkdownMathParser.parseInlines(normalized)
            .filterIsInstance<MarkdownInline.InlineMath>()
            .map { it.latex }
        assertTrue(math.contains("\\text{bits}"))
        assertTrue(math.contains("2^{20}"))
        assertTrue(math.contains("\\overline{\\text{RD}}"))
    }

    @Test
    fun allHoistedRegexPatternsRecompileUnderAndroidPatternNative() {
        val holders: List<Any> = listOf(
            AiClipboardNormalizer,
            MarkdownMathParser,
            SmartLinkDetector,
            FtsQuerySanitizer,
            PdfFilenameSanitizer,
            TriliumDateResolver,
            TriliumSearchParser
        )
        var compiledCount = 0
        for (holder in holders) {
            for (field in holder::class.java.declaredFields) {
                field.isAccessible = true
                when (val value = field.get(holder)) {
                    is Regex -> {
                        Pattern.compile(value.pattern)
                        compiledCount++
                    }
                    is Iterable<*> -> {
                        value.filterIsInstance<Regex>().forEach {
                            Pattern.compile(it.pattern)
                            compiledCount++
                        }
                    }
                }
            }
        }
        assertTrue("Expected hoisted regex constants to recompile cleanly", compiledCount >= 30)
    }
}
