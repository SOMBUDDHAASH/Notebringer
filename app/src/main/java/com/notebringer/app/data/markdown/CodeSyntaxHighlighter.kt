package com.notebringer.app.data.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

enum class SyntaxTokenKind {
    KEYWORD,
    STRING,
    NUMBER,
    COMMENT,
    PREPROCESSOR,
    TYPE_OR_KEY
}

data class SyntaxToken(
    val start: Int,
    val end: Int,
    val kind: SyntaxTokenKind
)

private enum class LanguageFamily {
    C_LIKE,
    KOTLIN_JAVA,
    PYTHON,
    JS_TS,
    SQL,
    BASH,
    JSON,
    PLAIN
}

object CodeSyntaxHighlighter {

    fun normalizeBadgeLabel(rawLang: String): String {
        val cleaned = rawLang.trim().lowercase()
        return when (cleaned) {
            "", "txt", "plaintext" -> "TEXT"
            "cpp", "c++", "cc", "cxx", "hpp" -> "C++"
            "c", "h" -> "C"
            "kt", "kts", "kotlin" -> "KOTLIN"
            "java" -> "JAVA"
            "py", "python" -> "PYTHON"
            "js", "javascript", "mjs" -> "JS"
            "ts", "tsx", "typescript" -> "TS"
            "sh", "bash", "zsh", "shell" -> "BASH"
            "sql" -> "SQL"
            "json" -> "JSON"
            else -> cleaned.uppercase()
        }
    }

    fun highlight(
        code: String,
        language: String,
        isDarkPaper: Boolean
    ): AnnotatedString {
        val cappedCode = if (code.length > 50_000) code.substring(0, 50_000) else code
        val codeLen = cappedCode.length
        val tokens = tokenize(cappedCode, language)
        val palette = if (isDarkPaper) DarkSyntaxPalette else LightSyntaxPalette
        return buildAnnotatedString {
            append(cappedCode)
            for (token in tokens) {
                val safeStart = token.start.coerceIn(0, codeLen)
                val safeEnd = token.end.coerceIn(safeStart, codeLen)
                if (safeStart >= safeEnd) continue
                val style = when (token.kind) {
                    SyntaxTokenKind.KEYWORD -> SpanStyle(
                        color = palette.keyword,
                        fontWeight = FontWeight.SemiBold
                    )
                    SyntaxTokenKind.STRING -> SpanStyle(color = palette.string)
                    SyntaxTokenKind.NUMBER -> SpanStyle(color = palette.number)
                    SyntaxTokenKind.COMMENT -> SpanStyle(color = palette.comment)
                    SyntaxTokenKind.PREPROCESSOR -> SpanStyle(color = palette.preprocessor)
                    SyntaxTokenKind.TYPE_OR_KEY -> SpanStyle(color = palette.typeOrKey)
                }
                addStyle(style, safeStart, safeEnd)
            }
        }
    }

    fun syntaxColorArgb(kind: SyntaxTokenKind, isDarkPaper: Boolean): Int {
        val palette = if (isDarkPaper) DarkSyntaxPalette else LightSyntaxPalette
        val color = when (kind) {
            SyntaxTokenKind.KEYWORD -> palette.keyword
            SyntaxTokenKind.STRING -> palette.string
            SyntaxTokenKind.NUMBER -> palette.number
            SyntaxTokenKind.COMMENT -> palette.comment
            SyntaxTokenKind.PREPROCESSOR -> palette.preprocessor
            SyntaxTokenKind.TYPE_OR_KEY -> palette.typeOrKey
        }
        return color.toArgb()
    }

    fun tokenize(code: String, language: String): List<SyntaxToken> {
        if (code.isEmpty()) return emptyList()
        val family = resolveFamily(language)
        if (family == LanguageFamily.PLAIN) return emptyList()

        val tokens = mutableListOf<SyntaxToken>()
        val len = code.length
        var i = 0

        while (i < len) {
            val ch = code[i]

            // Preprocessor directives in C/C++ (#include, #define, etc.)
            if (family == LanguageFamily.C_LIKE && ch == '#' && isLineLeadingWhitespace(code, i)) {
                val lineEnd = code.indexOf('\n', i).let { if (it == -1) len else it }
                tokens += SyntaxToken(i, lineEnd, SyntaxTokenKind.PREPROCESSOR)
                i = lineEnd
                continue
            }

            // Line comments (//, #, or -- for SQL)
            if ((family in setOf(LanguageFamily.C_LIKE, LanguageFamily.KOTLIN_JAVA, LanguageFamily.JS_TS) &&
                    ch == '/' && i + 1 < len && code[i + 1] == '/') ||
                ((family == LanguageFamily.PYTHON || family == LanguageFamily.BASH) && ch == '#') ||
                (family == LanguageFamily.SQL && ch == '-' && i + 1 < len && code[i + 1] == '-')
            ) {
                val lineEnd = code.indexOf('\n', i).let { if (it == -1) len else it }
                tokens += SyntaxToken(i, lineEnd, SyntaxTokenKind.COMMENT)
                i = lineEnd
                continue
            }

            // Block comments /* ... */
            if (family in setOf(
                    LanguageFamily.C_LIKE,
                    LanguageFamily.KOTLIN_JAVA,
                    LanguageFamily.JS_TS,
                    LanguageFamily.SQL
                ) && ch == '/' && i + 1 < len && code[i + 1] == '*'
            ) {
                val close = code.indexOf("*/", i + 2).let { if (it == -1) len else it + 2 }
                tokens += SyntaxToken(i, close, SyntaxTokenKind.COMMENT)
                i = close
                continue
            }

            // Triple-quoted strings in Python / Kotlin
            if ((family == LanguageFamily.PYTHON || family == LanguageFamily.KOTLIN_JAVA) &&
                (code.regionMatches(i, "\"\"\"", 0, 3) ||
                    (family == LanguageFamily.PYTHON && code.regionMatches(i, "'''", 0, 3)))
            ) {
                val delim = code.substring(i, i + 3)
                val close = code.indexOf(delim, i + 3).let { if (it == -1) len else it + 3 }
                tokens += SyntaxToken(i, close, SyntaxTokenKind.STRING)
                i = close
                continue
            }

            // String literals "...", '...', `...`
            if (ch == '"' || ch == '\'' || (family == LanguageFamily.JS_TS && ch == '`')) {
                val start = i
                i++
                while (i < len) {
                    if (code[i] == '\\') {
                        i = (i + 2).coerceAtMost(len)
                        continue
                    }
                    if (code[i] == ch) {
                        i++
                        break
                    }
                    if (code[i] == '\n' && ch != '`') break
                    i++
                }
                val isJsonKey = family == LanguageFamily.JSON && ch == '"' && isFollowedByColon(code, i)
                tokens += SyntaxToken(
                    start = start,
                    end = i,
                    kind = if (isJsonKey) SyntaxTokenKind.TYPE_OR_KEY else SyntaxTokenKind.STRING
                )
                continue
            }

            // Numbers (hex, binary, decimal, float)
            if (ch.isDigit() && (i == 0 || !isIdentPart(code[i - 1]))) {
                val start = i
                i = consumeNumber(code, i)
                tokens += SyntaxToken(start, i, SyntaxTokenKind.NUMBER)
                continue
            }

            // Identifiers & keywords
            if (isIdentStart(ch)) {
                val start = i
                while (i < len && isIdentPart(code[i])) i++
                val word = code.substring(start, i)
                val kind = classifyWord(word, family)
                if (kind != null) {
                    tokens += SyntaxToken(start, i, kind)
                }
                continue
            }

            i++
        }

        return tokens
    }

    private fun resolveFamily(raw: String): LanguageFamily = when (raw.trim().lowercase()) {
        "c", "h", "cpp", "c++", "cc", "cxx", "hpp" -> LanguageFamily.C_LIKE
        "kt", "kts", "kotlin", "java" -> LanguageFamily.KOTLIN_JAVA
        "py", "python" -> LanguageFamily.PYTHON
        "js", "javascript", "mjs", "ts", "tsx", "typescript" -> LanguageFamily.JS_TS
        "sql" -> LanguageFamily.SQL
        "sh", "bash", "zsh", "shell" -> LanguageFamily.BASH
        "json" -> LanguageFamily.JSON
        else -> LanguageFamily.PLAIN
    }

    private fun classifyWord(word: String, family: LanguageFamily): SyntaxTokenKind? {
        val lookup = if (family == LanguageFamily.SQL) word.lowercase() else word
        val keywords = when (family) {
            LanguageFamily.C_LIKE -> C_KEYWORDS
            LanguageFamily.KOTLIN_JAVA -> KOTLIN_JAVA_KEYWORDS
            LanguageFamily.PYTHON -> PYTHON_KEYWORDS
            LanguageFamily.JS_TS -> JS_TS_KEYWORDS
            LanguageFamily.SQL -> SQL_KEYWORDS
            LanguageFamily.BASH -> BASH_KEYWORDS
            LanguageFamily.JSON -> JSON_KEYWORDS
            LanguageFamily.PLAIN -> emptySet()
        }
        if (lookup in keywords) return SyntaxTokenKind.KEYWORD
        if (family != LanguageFamily.SQL && family != LanguageFamily.JSON && word.first().isUpperCase()) {
            return SyntaxTokenKind.TYPE_OR_KEY
        }
        return null
    }

    private fun isLineLeadingWhitespace(code: String, index: Int): Boolean {
        var i = index - 1
        while (i >= 0) {
            val c = code[i]
            if (c == '\n') return true
            if (c != ' ' && c != '\t') return false
            i--
        }
        return true
    }

    private fun isFollowedByColon(code: String, index: Int): Boolean {
        var i = index
        while (i < code.length && code[i].isWhitespace()) i++
        return i < code.length && code[i] == ':'
    }

    private fun consumeNumber(code: String, start: Int): Int {
        var i = start
        val len = code.length
        if (i + 1 < len && code[i] == '0' && (code[i + 1] == 'x' || code[i + 1] == 'X' ||
                code[i + 1] == 'b' || code[i + 1] == 'B')
        ) {
            i += 2
            while (i < len && (code[i].isLetterOrDigit() || code[i] == '_')) i++
            return i
        }
        while (i < len && (code[i].isDigit() || code[i] == '.' || code[i] == '_')) i++
        if (i < len && (code[i] == 'e' || code[i] == 'E')) {
            i++
            if (i < len && (code[i] == '+' || code[i] == '-')) i++
            while (i < len && code[i].isDigit()) i++
        }
        while (i < len && code[i] in charArrayOf('f', 'F', 'l', 'L', 'u', 'U')) i++
        return i
    }

    private fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_'
    private fun isIdentPart(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    private data class SyntaxPalette(
        val keyword: Color,
        val string: Color,
        val number: Color,
        val comment: Color,
        val preprocessor: Color,
        val typeOrKey: Color
    )

    private val LightSyntaxPalette = SyntaxPalette(
        keyword = Color(0xFF7C3AED),
        string = Color(0xFF047857),
        number = Color(0xFFD97706),
        comment = Color(0xFF6B7280),
        preprocessor = Color(0xFFDB2777),
        typeOrKey = Color(0xFF0369A1)
    )

    private val DarkSyntaxPalette = SyntaxPalette(
        keyword = Color(0xFFC084FC),
        string = Color(0xFF34D399),
        number = Color(0xFFFBBF24),
        comment = Color(0xFF9CA3AF),
        preprocessor = Color(0xFFF472B6),
        typeOrKey = Color(0xFF38BDF8)
    )

    private val C_KEYWORDS = setOf(
        "auto", "break", "case", "char", "const", "continue", "default", "do", "double",
        "else", "enum", "extern", "float", "for", "goto", "if", "inline", "int", "long",
        "register", "restrict", "return", "short", "signed", "sizeof", "static", "struct",
        "switch", "typedef", "union", "unsigned", "void", "volatile", "while",
        "bool", "class", "constexpr", "delete", "false", "namespace", "new", "nullptr",
        "private", "protected", "public", "template", "this", "true", "typename", "using",
        "virtual", "override", "uint8_t", "uint16_t", "uint32_t", "uint64_t", "size_t"
    )

    private val KOTLIN_JAVA_KEYWORDS = setOf(
        "abstract", "actual", "annotation", "as", "break", "by", "catch", "class",
        "companion", "const", "constructor", "continue", "crossinline", "data", "do",
        "else", "enum", "expect", "extends", "false", "final", "finally", "for", "fun",
        "if", "implements", "import", "in", "infix", "init", "inline", "inner", "interface",
        "internal", "is", "lateinit", "new", "null", "object", "open", "operator", "out",
        "override", "package", "private", "protected", "public", "reified", "return",
        "sealed", "static", "super", "suspend", "this", "throw", "true", "try", "typealias",
        "val", "var", "vararg", "void", "when", "where", "while"
    )

    private val PYTHON_KEYWORDS = setOf(
        "False", "None", "True", "and", "as", "assert", "async", "await", "break",
        "class", "continue", "def", "del", "elif", "else", "except", "finally", "for",
        "from", "global", "if", "import", "in", "is", "lambda", "nonlocal", "not", "or",
        "pass", "raise", "return", "try", "while", "with", "yield", "self"
    )

    private val JS_TS_KEYWORDS = setOf(
        "async", "await", "break", "case", "catch", "class", "const", "continue",
        "debugger", "default", "delete", "do", "else", "enum", "export", "extends",
        "false", "finally", "for", "from", "function", "if", "implements", "import",
        "in", "instanceof", "interface", "let", "new", "null", "of", "package",
        "private", "protected", "public", "readonly", "return", "static", "super",
        "switch", "this", "throw", "true", "try", "type", "typeof", "undefined",
        "var", "void", "while", "with", "yield"
    )

    private val SQL_KEYWORDS = setOf(
        "add", "all", "alter", "and", "as", "asc", "between", "by", "case", "check",
        "column", "constraint", "create", "default", "delete", "desc", "distinct", "drop",
        "else", "end", "exists", "from", "full", "group", "having", "in", "index",
        "inner", "insert", "into", "is", "join", "key", "left", "like", "limit", "not",
        "null", "on", "or", "order", "outer", "primary", "references", "right", "select",
        "set", "table", "then", "union", "unique", "update", "values", "when", "where"
    )

    private val BASH_KEYWORDS = setOf(
        "case", "do", "done", "elif", "else", "esac", "export", "fi", "for", "function",
        "if", "in", "local", "return", "select", "then", "until", "while", "echo", "cd", "set"
    )

    private val JSON_KEYWORDS = setOf("true", "false", "null")
}
