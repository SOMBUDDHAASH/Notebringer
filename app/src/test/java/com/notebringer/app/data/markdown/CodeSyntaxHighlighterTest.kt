package com.notebringer.app.data.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeSyntaxHighlighterTest {

    @Test
    fun `highlights preprocessor keywords strings numbers and comments in C`() {
        val code = """
            #include <stdio.h>
            // greet caller
            int main() {
                const int count = 42;
                printf("hi\n");
                return 0;
            }
        """.trimIndent()

        val tokens = CodeSyntaxHighlighter.tokenize(code, "c")

        assertTrue(tokens.any { it.kind == SyntaxTokenKind.PREPROCESSOR && code.substring(it.start, it.end).startsWith("#include") })
        assertTrue(tokens.any { it.kind == SyntaxTokenKind.COMMENT && code.substring(it.start, it.end).contains("greet caller") })
        assertTrue(tokens.any { it.kind == SyntaxTokenKind.KEYWORD && code.substring(it.start, it.end) == "return" })
        assertTrue(tokens.any { it.kind == SyntaxTokenKind.NUMBER && code.substring(it.start, it.end) == "42" })
        assertTrue(tokens.any { it.kind == SyntaxTokenKind.STRING && code.substring(it.start, it.end) == "\"hi\\n\"" })
    }

    @Test
    fun `highlights kotlin keywords types strings and block comments`() {
        val code = """
            /* Sum helper */
            fun compute(items: List<Int>): Int {
                val label = "done"
                return items.size + 0x10
            }
        """.trimIndent()

        val tokens = CodeSyntaxHighlighter.tokenize(code, "kotlin")

        assertTrue(tokens.any { it.kind == SyntaxTokenKind.COMMENT })
        assertTrue(tokens.any { it.kind == SyntaxTokenKind.KEYWORD && code.substring(it.start, it.end) == "fun" })
        assertTrue(tokens.any { it.kind == SyntaxTokenKind.TYPE_OR_KEY && code.substring(it.start, it.end) == "List" })
        assertTrue(tokens.any { it.kind == SyntaxTokenKind.STRING && code.substring(it.start, it.end) == "\"done\"" })
        assertTrue(tokens.any { it.kind == SyntaxTokenKind.NUMBER && code.substring(it.start, it.end) == "0x10" })
        assertEquals("KOTLIN", CodeSyntaxHighlighter.normalizeBadgeLabel("kt"))
    }

    @Test
    fun `trailing backslash in unclosed string literal stays strictly within bounds`() {
        val malformed = "val s = \"unclosed\\"
        val tokens = CodeSyntaxHighlighter.tokenize(malformed, "kotlin")
        assertTrue(tokens.all { it.start >= 0 && it.end <= malformed.length && it.start <= it.end })
        val highlighted = CodeSyntaxHighlighter.highlight(malformed, "kotlin", isDarkPaper = true)
        assertEquals(malformed, highlighted.text)
    }
}
