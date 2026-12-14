package com.notebringer.app.data.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownMathParserTest {

    @Test
    fun `parses headings blockquotes horizontal rules code blocks and display math`() {
        val md = """
            # Title One
            ### Subtitle

            > Quoted **bold** text
            > Second line

            ---

            ```kotlin
            fun add(a: Int, b: Int) = a + b
            ```

            $$
            \int_0^1 x^2 \, dx = \frac{1}{3}
            $$
        """.trimIndent()

        val blocks = MarkdownMathParser.parse(md)

        assertEquals(6, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals(1, (blocks[0] as MarkdownBlock.Heading).level)
        assertEquals(3, (blocks[1] as MarkdownBlock.Heading).level)
        assertTrue(blocks[2] is MarkdownBlock.Blockquote)
        assertTrue(blocks[3] is MarkdownBlock.HorizontalRule)
        assertTrue(blocks[4] is MarkdownBlock.CodeBlock)
        assertEquals("kotlin", (blocks[4] as MarkdownBlock.CodeBlock).language)
        assertTrue(blocks[5] is MarkdownBlock.DisplayMath)
        assertTrue((blocks[5] as MarkdownBlock.DisplayMath).latex.contains("\\int_0^1"))
    }

    @Test
    fun `parses gfm pipe table with alignments inline formatting and inline math`() {
        val md = """
            | Pin | Direction | Formula |
            | :--- | :---: | ---: |
            | **CLK** | In | ${'$'}f = 1/T${'$'} |
            | `ALE` | Out | ~~old~~ |
        """.trimIndent()

        val blocks = MarkdownMathParser.parse(md)
        assertEquals(1, blocks.size)
        val table = blocks.first() as MarkdownBlock.Table
        assertEquals(listOf(TableAlignment.LEFT, TableAlignment.CENTER, TableAlignment.RIGHT), table.alignments)
        assertEquals(3, table.headers.size)
        assertEquals(2, table.rows.size)
        assertTrue(table.rows[0][0].first() is MarkdownInline.Bold)
        assertTrue(table.rows[0][2].first() is MarkdownInline.InlineMath)
        assertTrue(table.rows[1][0].first() is MarkdownInline.InlineCode)
        assertTrue(table.rows[1][2].first() is MarkdownInline.Strikethrough)
    }

    @Test
    fun `parses nested lists and toggles task checkboxes by source line index`() {
        val md = """
            - [ ] First task
            - [x] Second task
            - Bullet one
              - Nested bullet
              1. Nested ordered
        """.trimIndent()

        val blocks = MarkdownMathParser.parse(md)
        val taskList = blocks[0] as MarkdownBlock.TaskList
        assertEquals(2, taskList.items.size)
        assertEquals(0, taskList.items[0].sourceLineIndex)
        assertEquals(false, taskList.items[0].checked)
        assertEquals(1, taskList.items[1].sourceLineIndex)
        assertEquals(true, taskList.items[1].checked)

        val toggled = MarkdownMathParser.toggleTaskCheckboxAtLine(md, 0)
        assertTrue(toggled.startsWith("- [x] First task"))

        val bulletList = blocks[1] as MarkdownBlock.BulletList
        assertEquals(1, bulletList.items.size)
        assertEquals(3, bulletList.items[0].children.size)
    }

    @Test
    fun `parses inline links and auto-linked urls`() {
        val inlines = MarkdownMathParser.parseInlines(
            "See [Docs](https://developer.android.com) and https://kotlinlang.org."
        )
        val links = inlines.filterIsInstance<MarkdownInline.Link>()
        assertEquals(2, links.size)
        assertEquals("https://developer.android.com", links[0].url)
        assertEquals("https://kotlinlang.org", links[1].url)
    }

    @Test
    fun `handles malformed markdown unclosed fences unclosed dollars deep nesting and huge inputs safely`() {
        val sb = StringBuilder()
        sb.append("Cost is ${'$'}50 and formula ${'$'}\\overline{x_1} + x_2${'$'} remains math.\n\n")
        repeat(45) { sb.append("> ") }
        sb.append("Deep quote\n\n")
        sb.append("```python\nunclosed = 'hello\n")
        sb.append("a".repeat(120_000))

        val blocks = MarkdownMathParser.parse(sb.toString())
        assertTrue(blocks.isNotEmpty())
        val firstPara = blocks.first() as MarkdownBlock.Paragraph
        assertTrue(
            "Expected the formula to survive malformed surrounding Markdown; got ${firstPara.inlines}",
            firstPara.inlines.any { it is MarkdownInline.InlineMath && it.latex.contains("x_1") }
        )
    }

    @Test
    fun `parses wiki links across blocks while ignoring code and empty brackets`() {
        val md = """
            # Overview of [[Signals and Systems]]

            Review [[ Fourier Transform ]] and [[fourier transform]] before Friday.
            Do not link `[[InlineCodeNote]]` or empty [[]].

            - [ ] Read [[Z Transform]]
            - Item with [[Laplace Transform]]

            | Topic | Target |
            | --- | --- |
            | Notes | [[Table Note]] |

            ```kotlin
            val ignored = "[[CodeBlockNote]]"
            ```
        """.trimIndent()

        val blocks = MarkdownMathParser.parse(md)
        val heading = blocks[0] as MarkdownBlock.Heading
        assertTrue(heading.inlines.any {
            it is MarkdownInline.WikiLink && it.targetTitle == "Signals and Systems"
        })

        val targets = MarkdownMathParser.extractWikiLinkTargets(md)
        assertEquals(
            listOf(
                "Signals and Systems",
                "Fourier Transform",
                "Z Transform",
                "Laplace Transform",
                "Table Note"
            ),
            targets
        )
        assertTrue(targets.none { it.contains("Code") })
    }

    @Test
    fun `parseInlines parses wiki links alongside URLs and inline math`() {
        val inlines = MarkdownMathParser.parseInlines(
            "Open [[DSP Lecture 1]] or https://example.com with ${'$'}x_0 = 1${'$'}."
        )
        val wikiLinks = inlines.filterIsInstance<MarkdownInline.WikiLink>()
        val webLinks = inlines.filterIsInstance<MarkdownInline.Link>()
        val math = inlines.filterIsInstance<MarkdownInline.InlineMath>()

        assertEquals(listOf("DSP Lecture 1"), wikiLinks.map { it.targetTitle })
        assertEquals(listOf("https://example.com"), webLinks.map { it.url })
        assertEquals(listOf("x_0 = 1"), math.map { it.latex })
    }
}
