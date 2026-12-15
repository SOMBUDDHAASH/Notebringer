package com.notebringer.app.data.pkm

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId

enum class SearchCompareOp {
    EQ,
    NEQ,
    GT,
    GTE,
    LT,
    LTE,
    CONTAINS,
    STARTS_WITH,
    ENDS_WITH
}

enum class VirtualProperty {
    TITLE,
    DATE_CREATED,
    DATE_MODIFIED
}

data class ResolvedDateRange(
    val startDate: LocalDate,
    val endDate: LocalDate
) {
    fun matches(date: LocalDate, op: SearchCompareOp): Boolean = when (op) {
        SearchCompareOp.EQ -> !date.isBefore(startDate) && !date.isAfter(endDate)
        SearchCompareOp.NEQ -> date.isBefore(startDate) || date.isAfter(endDate)
        SearchCompareOp.GTE -> !date.isBefore(startDate)
        SearchCompareOp.GT -> date.isAfter(endDate)
        SearchCompareOp.LTE -> !date.isAfter(endDate)
        SearchCompareOp.LT -> date.isBefore(startDate)
        SearchCompareOp.CONTAINS,
        SearchCompareOp.STARTS_WITH,
        SearchCompareOp.ENDS_WITH -> !date.isBefore(startDate) && !date.isAfter(endDate)
    }
}

/**
 * Resolves Trilium dynamic date tokens (`TODAY`, `TODAY-7`, `TODAY+1`, `MONTH`, `YEAR-1`) and
 * ISO dates (`YYYY-MM-DD`, `YYYY-MM`, `YYYY`) into inclusive [ResolvedDateRange] bounds using an
 * injectable [Clock] / [ZoneId] for deterministic tests.
 */
object TriliumDateResolver {

    private val DYNAMIC_EXPR_REGEX = Regex(
        pattern = "^(today|month|year)(?:([+-])(\\d{1,5}))?$",
        option = RegexOption.IGNORE_CASE
    )
    private val ISO_DAY_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")
    private val ISO_MONTH_REGEX = Regex("^(\\d{4})-(\\d{2})$")
    private val ISO_YEAR_REGEX = Regex("^(\\d{4})$")

    fun today(clock: Clock = Clock.systemDefaultZone()): LocalDate =
        LocalDate.now(clock)

    fun toLocalDate(epochMs: Long, zoneId: ZoneId): LocalDate =
        Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate()

    fun parseDateRange(
        rawValue: String,
        clock: Clock = Clock.systemDefaultZone(),
        allowBareYear: Boolean = true
    ): ResolvedDateRange? {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty()) return null
        val baseToday = today(clock)

        DYNAMIC_EXPR_REGEX.matchEntire(trimmed)?.let { match ->
            val keyword = match.groupValues[1].lowercase()
            val sign = match.groupValues[2]
            val deltaRaw = match.groupValues[3]
            val delta = if (deltaRaw.isEmpty()) {
                0L
            } else {
                val magnitude = deltaRaw.toLongOrNull() ?: return null
                if (sign == "-") -magnitude else magnitude
            }
            return when (keyword) {
                "today" -> {
                    val target = baseToday.plusDays(delta)
                    ResolvedDateRange(target, target)
                }
                "month" -> {
                    val ym = YearMonth.from(baseToday).plusMonths(delta)
                    ResolvedDateRange(ym.atDay(1), ym.atEndOfMonth())
                }
                "year" -> {
                    val yr = Year.from(baseToday).plusYears(delta)
                    ResolvedDateRange(yr.atDay(1), yr.atMonth(12).atEndOfMonth())
                }
                else -> null
            }
        }

        ISO_DAY_REGEX.matchEntire(trimmed)?.let { m ->
            val d = runCatching {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            }.getOrNull() ?: return null
            return ResolvedDateRange(d, d)
        }

        ISO_MONTH_REGEX.matchEntire(trimmed)?.let { m ->
            val ym = runCatching {
                YearMonth.of(m.groupValues[1].toInt(), m.groupValues[2].toInt())
            }.getOrNull() ?: return null
            return ResolvedDateRange(ym.atDay(1), ym.atEndOfMonth())
        }

        if (allowBareYear) {
            ISO_YEAR_REGEX.matchEntire(trimmed)?.let { m ->
                val y = runCatching { Year.of(m.groupValues[1].toInt()) }.getOrNull() ?: return null
                return ResolvedDateRange(y.atDay(1), y.atMonth(12).atEndOfMonth())
            }
        }

        return null
    }
}

sealed interface SearchExpr {
    data class TextToken(val term: String) : SearchExpr
    data class QuotedPhrase(val phrase: String) : SearchExpr
    data class LabelExists(val name: String) : SearchExpr
    data class LabelComparison(
        val name: String,
        val op: SearchCompareOp,
        val value: String
    ) : SearchExpr
    data class RelationExists(val name: String) : SearchExpr
    data class RelationComparison(
        val name: String,
        val op: SearchCompareOp,
        val targetValue: String
    ) : SearchExpr
    data class PropertyComparison(
        val property: VirtualProperty,
        val op: SearchCompareOp,
        val value: String
    ) : SearchExpr
    data class SubtreeFilter(val parentNoteId: String) : SearchExpr
    data class Not(val inner: SearchExpr) : SearchExpr
    data class And(val children: List<SearchExpr>) : SearchExpr
    data class Or(val children: List<SearchExpr>) : SearchExpr
}

data class SearchParseResult(
    val rawQuery: String,
    val expression: SearchExpr?,
    val requiredPositiveFtsTerms: List<String>,
    val parseHints: List<String> = emptyList(),
    val usedFallbackPlainText: Boolean = false
) {
    val primaryHint: String?
        get() = parseHints.firstOrNull()
}

/**
 * Fault-tolerant lexer & recursive-descent parser for Trilium-style search queries.
 *
 * Supports:
 * - Plain text words, `"quoted phrases"`, `-term`, and `NOT expr`
 * - Labels (`#label`, `@label`, `#key=value`, `!=`, `>`, `>=`, `<`, `<=`, `*=`, `^=`, `$=`)
 * - Relations (`~rel`, `~rel=targetTitle`, comparison variants)
 * - Virtual properties (`title`, `dateCreated`, `dateModified`, `in=<noteId>`)
 * - Dynamic dates (`TODAY`, `TODAY-7`, `TODAY+1`, `MONTH`, `YEAR-1`)
 * - Boolean precedence: `( ... )` > `NOT`/`-` > implicit & explicit `AND` > `OR`
 *
 * Never throws; malformed queries collect inline hints and degrade gracefully to plain-text
 * fallback when no valid structured filter can be assembled.
 */
object TriliumSearchParser {

    private sealed interface LexToken {
        data object LParen : LexToken
        data object RParen : LexToken
        data object Negate : LexToken
        data class Op(val compareOp: SearchCompareOp, val raw: String) : LexToken
        data class Word(val text: String, val quoted: Boolean) : LexToken
    }

    private val NON_ALNUM = Regex("[^\\p{L}\\p{N}]+")

    fun parse(rawQuery: String): SearchParseResult {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) {
            return SearchParseResult(
                rawQuery = rawQuery,
                expression = null,
                requiredPositiveFtsTerms = emptyList()
            )
        }

        return runCatching {
            parseInternal(rawQuery, trimmed)
        }.getOrElse {
            fallbackPlainTextResult(
                rawQuery = rawQuery,
                hints = listOf("Adjusted malformed query to text search.")
            )
        }
    }

    private fun parseInternal(rawQuery: String, trimmed: String): SearchParseResult {
        val hints = ArrayList<String>()
        val tokens = lex(trimmed, hints)
        if (tokens.isEmpty()) {
            return SearchParseResult(
                rawQuery = rawQuery,
                expression = null,
                requiredPositiveFtsTerms = emptyList(),
                parseHints = hints.distinct()
            )
        }

        val parser = RecursiveDescentParser(tokens, hints)
        val expr = parser.parseQuery()

        if (expr == null) {
            return fallbackPlainTextResult(
                rawQuery = rawQuery,
                hints = hints.ifEmpty { listOf("Query incomplete; matching plain text.") }
            )
        }

        val requiredFts = extractRequiredFtsTerms(expr)
        return SearchParseResult(
            rawQuery = rawQuery,
            expression = expr,
            requiredPositiveFtsTerms = requiredFts,
            parseHints = hints.distinct(),
            usedFallbackPlainText = false
        )
    }

    private fun fallbackPlainTextResult(
        rawQuery: String,
        hints: List<String>
    ): SearchParseResult {
        val cleanTerms = rawQuery
            .replace(NON_ALNUM, " ")
            .split(' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val expr = when (cleanTerms.size) {
            0 -> null
            1 -> SearchExpr.TextToken(cleanTerms.first())
            else -> SearchExpr.And(cleanTerms.map { SearchExpr.TextToken(it) })
        }

        return SearchParseResult(
            rawQuery = rawQuery,
            expression = expr,
            requiredPositiveFtsTerms = cleanTerms,
            parseHints = hints.distinct(),
            usedFallbackPlainText = expr != null
        )
    }

    private fun lex(input: String, hints: MutableList<String>): List<LexToken> {
        val out = ArrayList<LexToken>()
        var i = 0
        val n = input.length

        while (i < n) {
            val ch = input[i]
            if (ch.isWhitespace()) {
                i++
                continue
            }

            if (ch == '(') {
                out += LexToken.LParen
                i++
                continue
            }
            if (ch == ')') {
                out += LexToken.RParen
                i++
                continue
            }

            // Comparison operators (longest match first)
            val opMatch = matchOperatorAt(input, i)
            if (opMatch != null) {
                out += opMatch.first
                i += opMatch.second
                continue
            }

            // Unary '-' prefix when starting a primary term (not right after a comparison operator)
            val prev = out.lastOrNull()
            if (ch == '-' && prev !is LexToken.Op) {
                val nextCh = input.getOrNull(i + 1)
                if (nextCh != null && !nextCh.isWhitespace()) {
                    out += LexToken.Negate
                    i++
                    continue
                }
                // Isolated '-' separator between words (e.g. "notes - v2") -> ignore safely
                i++
                continue
            }

            // Quoted literal or phrase
            if (ch == '"' || ch == '\'') {
                val quoteChar = ch
                i++
                val sb = StringBuilder()
                var closed = false
                while (i < n) {
                    val qch = input[i]
                    if (qch == '\\' && i + 1 < n) {
                        sb.append(input[i + 1])
                        i += 2
                        continue
                    }
                    if (qch == quoteChar) {
                        closed = true
                        i++
                        break
                    }
                    sb.append(qch)
                    i++
                }
                if (!closed) {
                    hints += "Unclosed quote in search query."
                }
                val text = sb.toString().trim()
                if (text.isNotEmpty()) {
                    out += LexToken.Word(text = text, quoted = true)
                }
                continue
            }

            // Unquoted word until whitespace, parens, or comparison operator boundary
            val sb = StringBuilder()
            while (i < n) {
                val wch = input[i]
                if (wch.isWhitespace() || wch == '(' || wch == ')') break
                if (sb.isNotEmpty() && matchOperatorAt(input, i) != null) break
                // Handle quotes attached inside word only after prefix if needed (keep literal apostrophe e.g. Newton's)
                if ((wch == '"' || wch == '\'') && sb.isNotEmpty() && wch == '"') break
                sb.append(wch)
                i++
            }
            val word = sb.toString()
            if (word.isNotEmpty()) {
                // Keep "TODAY+1" / "TODAY-7" / "MONTH+2" together even if user typed spaces around '+'/'-'
                out += LexToken.Word(text = word, quoted = false)
            }
        }
        return out
    }

    private fun matchOperatorAt(input: String, index: Int): Pair<LexToken.Op, Int>? {
        val rem = input.length - index
        if (rem >= 3 && input.startsWith("*=*", index)) {
            return LexToken.Op(SearchCompareOp.CONTAINS, "*=*") to 3
        }
        if (rem >= 2) {
            val two = input.substring(index, index + 2)
            when (two) {
                "!=" -> return LexToken.Op(SearchCompareOp.NEQ, "!=") to 2
                ">=" -> return LexToken.Op(SearchCompareOp.GTE, ">=") to 2
                "<=" -> return LexToken.Op(SearchCompareOp.LTE, "<=") to 2
                "*=" -> return LexToken.Op(SearchCompareOp.CONTAINS, "*=") to 2
                "^=" -> return LexToken.Op(SearchCompareOp.STARTS_WITH, "^=") to 2
                "$=" -> return LexToken.Op(SearchCompareOp.ENDS_WITH, "$=") to 2
            }
        }
        return when (input[index]) {
            '=' -> LexToken.Op(SearchCompareOp.EQ, "=") to 1
            '>' -> LexToken.Op(SearchCompareOp.GT, ">") to 1
            '<' -> LexToken.Op(SearchCompareOp.LT, "<") to 1
            else -> null
        }
    }

    private class RecursiveDescentParser(
        private val tokens: List<LexToken>,
        private val hints: MutableList<String>
    ) {
        private var pos = 0

        fun parseQuery(): SearchExpr? {
            val parts = ArrayList<SearchExpr>()
            while (pos < tokens.size) {
                val tok = tokens[pos]
                if (tok is LexToken.RParen) {
                    hints += "Ignored unmatched ')'."
                    pos++
                    continue
                }
                val parsed = parseOr()
                if (parsed != null) {
                    parts += parsed
                } else if (pos < tokens.size) {
                    // Advance safely if nothing consumed
                    pos++
                }
            }
            return combineAnd(parts)
        }

        private fun parseOr(): SearchExpr? {
            val branches = ArrayList<SearchExpr>()
            parseAnd()?.let { branches += it }

            while (pos < tokens.size) {
                val tok = tokens[pos]
                if (tok is LexToken.Word && !tok.quoted && tok.text.equals("OR", ignoreCase = true)) {
                    pos++
                    val rhs = parseAnd()
                    if (rhs == null) {
                        hints += "Incomplete expression after 'OR'."
                        break
                    }
                    branches += rhs
                } else {
                    break
                }
            }

            return when (branches.size) {
                0 -> null
                1 -> branches.first()
                else -> SearchExpr.Or(branches)
            }
        }

        private fun parseAnd(): SearchExpr? {
            val items = ArrayList<SearchExpr>()
            while (pos < tokens.size) {
                val tok = tokens[pos]
                if (tok is LexToken.RParen) break
                if (tok is LexToken.Word && !tok.quoted && tok.text.equals("OR", ignoreCase = true)) {
                    if (items.isEmpty()) {
                        hints += "Unexpected 'OR' at start of clause."
                    }
                    break
                }
                if (tok is LexToken.Word && !tok.quoted && tok.text.equals("AND", ignoreCase = true)) {
                    pos++
                    if (pos >= tokens.size || tokens[pos] is LexToken.RParen) {
                        hints += "Incomplete expression after 'AND'."
                        break
                    }
                    if (items.isEmpty()) {
                        hints += "Unexpected 'AND' at start of clause."
                    }
                    continue
                }

                val unary = parseUnary()
                if (unary != null) {
                    items += unary
                } else {
                    // Skip broken token safely so parser never loops
                    if (pos < tokens.size && tokens[pos] !is LexToken.RParen) {
                        pos++
                    } else {
                        break
                    }
                }
            }
            return combineAnd(items)
        }

        private fun parseUnary(): SearchExpr? {
            if (pos >= tokens.size) return null
            val tok = tokens[pos]
            if (tok is LexToken.Negate ||
                (tok is LexToken.Word && !tok.quoted && tok.text.equals("NOT", ignoreCase = true))
            ) {
                pos++
                val inner = parseUnary()
                if (inner == null) {
                    hints += if (tok is LexToken.Negate) {
                        "Incomplete negation '-'."
                    } else {
                        "Incomplete expression after 'NOT'."
                    }
                    return null
                }
                return SearchExpr.Not(inner)
            }
            return parsePrimary()
        }

        private fun parsePrimary(): SearchExpr? {
            if (pos >= tokens.size) return null
            return when (val tok = tokens[pos]) {
                is LexToken.LParen -> {
                    pos++
                    val inner = parseOr()
                    if (pos < tokens.size && tokens[pos] is LexToken.RParen) {
                        pos++
                    } else {
                        hints += "Missing closing ')'."
                    }
                    inner ?: run {
                        hints += "Empty parentheses '()' ignored."
                        null
                    }
                }
                is LexToken.RParen -> null
                is LexToken.Op -> {
                    hints += "Unexpected operator '${tok.raw}'."
                    pos++
                    null
                }
                is LexToken.Negate -> parseUnary()
                is LexToken.Word -> parseWordPrimary(tok)
            }
        }

        private fun parseWordPrimary(tok: LexToken.Word): SearchExpr? {
            pos++
            if (tok.quoted) {
                return SearchExpr.QuotedPhrase(tok.text)
            }

            val raw = tok.text

            // Inline leading '!' negation attached to attribute (e.g. #!draft / ~!parent / @!label)
            if (raw.startsWith("#!") || raw.startsWith("@!")) {
                val attrName = raw.substring(2)
                if (attrName.isEmpty()) {
                    hints += "Expected label name after '${raw.take(2)}'."
                    return null
                }
                val parsed = parseLabelCore(attrName)
                return parsed?.let { SearchExpr.Not(it) }
            }
            if (raw.startsWith("~!")) {
                val relName = raw.substring(2)
                if (relName.isEmpty()) {
                    hints += "Expected relation name after '~!'."
                    return null
                }
                val parsed = parseRelationCore(relName)
                return parsed?.let { SearchExpr.Not(it) }
            }

            if (raw.startsWith("#") || raw.startsWith("@")) {
                val attrName = raw.substring(1)
                if (attrName.isEmpty()) {
                    hints += "Expected label name after '${raw.first()}'."
                    return null
                }
                return parseLabelCore(attrName)
            }

            if (raw.startsWith("~")) {
                val relName = raw.substring(1)
                if (relName.isEmpty()) {
                    hints += "Expected relation name after '~'."
                    return null
                }
                return parseRelationCore(relName)
            }

            // Virtual properties (`title`, `dateCreated`, `dateModified`, `in`, and optional `note.` prefix)
            val normalizedPropName = raw.removePrefix("note.").removePrefix("NOTE.")
            val nextOp = tokens.getOrNull(pos) as? LexToken.Op
            if (nextOp != null) {
                when (normalizedPropName.lowercase()) {
                    "in" -> {
                        pos++
                        val target = readComparisonOperand(hintContext = "in${nextOp.raw}") ?: return null
                        if (nextOp.compareOp != SearchCompareOp.EQ) {
                            hints += "'in' only supports '=' matching; using subtree match for '$target'."
                        }
                        return SearchExpr.SubtreeFilter(parentNoteId = target)
                    }
                    "title" -> {
                        pos++
                        val operand = readComparisonOperand(hintContext = "title${nextOp.raw}") ?: return null
                        return SearchExpr.PropertyComparison(VirtualProperty.TITLE, nextOp.compareOp, operand)
                    }
                    "datecreated" -> {
                        pos++
                        val operand = readComparisonOperand(hintContext = "dateCreated${nextOp.raw}") ?: return null
                        return SearchExpr.PropertyComparison(VirtualProperty.DATE_CREATED, nextOp.compareOp, operand)
                    }
                    "datemodified" -> {
                        pos++
                        val operand = readComparisonOperand(hintContext = "dateModified${nextOp.raw}") ?: return null
                        return SearchExpr.PropertyComparison(VirtualProperty.DATE_MODIFIED, nextOp.compareOp, operand)
                    }
                }
            }

            // Plain word when not a virtual property comparison; notice stray trailing operator handled gracefully
            if (nextOp != null) {
                hints += "Unknown filter property '$raw${nextOp.raw}'; treating as text search."
                // Consume the stray operator & optional RHS as text so the whole term searches gracefully
                pos++
                val rhsWord = readComparisonOperandOrNull()
                return if (rhsWord != null) {
                    SearchExpr.And(listOf(SearchExpr.TextToken(raw), SearchExpr.TextToken(rhsWord)))
                } else {
                    SearchExpr.TextToken(raw)
                }
            }

            return SearchExpr.TextToken(raw)
        }

        private fun parseLabelCore(labelName: String): SearchExpr? {
            val nextOp = tokens.getOrNull(pos) as? LexToken.Op
            if (nextOp != null) {
                pos++
                val operand = readComparisonOperand(hintContext = "#$labelName${nextOp.raw}") ?: return null
                return SearchExpr.LabelComparison(
                    name = labelName,
                    op = nextOp.compareOp,
                    value = operand
                )
            }
            return SearchExpr.LabelExists(labelName)
        }

        private fun parseRelationCore(rawRelName: String): SearchExpr? {
            // Accept optional `.title` suffix on relation (`~ref.title=foo`) as alias for target title comparison
            val relName = rawRelName.removeSuffix(".title").removeSuffix(".TITLE")
            if (relName.isEmpty()) {
                hints += "Expected relation name before '.title'."
                return null
            }
            val nextOp = tokens.getOrNull(pos) as? LexToken.Op
            if (nextOp != null) {
                pos++
                val operand = readComparisonOperand(hintContext = "~$relName${nextOp.raw}") ?: return null
                return SearchExpr.RelationComparison(
                    name = relName,
                    op = nextOp.compareOp,
                    targetValue = operand
                )
            }
            return SearchExpr.RelationExists(relName)
        }

        private fun readComparisonOperand(hintContext: String): String? {
            val tok = tokens.getOrNull(pos)
            if (tok !is LexToken.Word) {
                hints += "Missing value after '$hintContext'."
                return null
            }
            pos++
            return tok.text
        }

        private fun readComparisonOperandOrNull(): String? {
            val tok = tokens.getOrNull(pos)
            if (tok is LexToken.Word) {
                pos++
                return tok.text
            }
            return null
        }

        private fun combineAnd(items: List<SearchExpr>): SearchExpr? = when (items.size) {
            0 -> null
            1 -> items.first()
            else -> SearchExpr.And(items)
        }
    }

    /**
     * Extracts positive text terms guaranteed to be required across every branch of [expr] so Room's
     * `notes_fts` can safely pre-filter without dropping valid `OR` or negated results.
     */
    private fun extractRequiredFtsTerms(expr: SearchExpr): List<String> = when (expr) {
        is SearchExpr.TextToken -> sanitizeWords(expr.term)
        is SearchExpr.QuotedPhrase -> sanitizeWords(expr.phrase)
        is SearchExpr.And -> expr.children.flatMap { extractRequiredFtsTerms(it) }.distinct()
        is SearchExpr.Or,
        is SearchExpr.Not,
        is SearchExpr.LabelExists,
        is SearchExpr.LabelComparison,
        is SearchExpr.RelationExists,
        is SearchExpr.RelationComparison,
        is SearchExpr.PropertyComparison,
        is SearchExpr.SubtreeFilter -> emptyList()
    }

    private fun sanitizeWords(raw: String): List<String> =
        raw.replace(NON_ALNUM, " ")
            .split(' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}
