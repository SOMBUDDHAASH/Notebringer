package com.notebringer.app.data.markdown

import com.notebringer.app.data.local.entity.NoteEntity

enum class SlashCommandId {
    H1,
    H2,
    H3,
    MATH,
    CODE,
    TABLE,
    TODO,
    DIVIDER,
    DATE,
    LINK
}

data class SlashCommandItem(
    val id: SlashCommandId,
    val trigger: String,
    val title: String,
    val subtitle: String
)

data class ActiveSlashQuery(
    val startIndex: Int,
    val endIndex: Int,
    val query: String
)

data class ActiveWikiLinkQuery(
    val startIndex: Int,
    val endIndex: Int,
    val query: String
)

data class SlashReplacementResult(
    val newText: String,
    val newCursorIndex: Int
)

/**
 * Pure-Kotlin `/` command detector, filter, and cursor-preserving snippet inserter for
 * `TEXT_BOX` and `AI_MARKDOWN` editors.
 */
object SlashCommandEngine {

    val allCommands: List<SlashCommandItem> = listOf(
        SlashCommandItem(SlashCommandId.H1, "h1", "Heading 1", "Large section title (#)"),
        SlashCommandItem(SlashCommandId.H2, "h2", "Heading 2", "Sub-section heading (##)"),
        SlashCommandItem(SlashCommandId.H3, "h3", "Heading 3", "Compact heading (###)"),
        SlashCommandItem(SlashCommandId.MATH, "math", "Display Math", "Centered KaTeX block ($$)"),
        SlashCommandItem(SlashCommandId.CODE, "code", "Code Block", "Fenced monospace block (```)"),
        SlashCommandItem(SlashCommandId.TABLE, "table", "Table 2×2", "Bordered GFM pipe table"),
        SlashCommandItem(SlashCommandId.TODO, "todo", "To-Do Checkbox", "Interactive checklist (- [ ])"),
        SlashCommandItem(SlashCommandId.DIVIDER, "divider", "Divider", "Horizontal rule (---)"),
        SlashCommandItem(SlashCommandId.DATE, "date", "Today's Date", "Insert ISO date YYYY-MM-DD"),
        SlashCommandItem(SlashCommandId.LINK, "link", "Link Note", "Insert [[Note Title]] wiki link")
    )

    fun detectActiveQuery(text: String, cursorIndex: Int): ActiveSlashQuery? {
        val safeCursor = cursorIndex.coerceIn(0, text.length)
        var scan = safeCursor - 1
        while (scan >= 0) {
            val ch = text[scan]
            if (ch == '/') {
                val validBoundary = scan == 0 || text[scan - 1].isWhitespace()
                if (!validBoundary) return null
                val query = text.substring(scan + 1, safeCursor)
                if (query.length > 16) return null
                if (query.all { it.isLetterOrDigit() || it == '_' || it == '-' }) {
                    return ActiveSlashQuery(
                        startIndex = scan,
                        endIndex = safeCursor,
                        query = query
                    )
                }
                return null
            }
            if (ch.isWhitespace()) {
                return null
            }
            if (!(ch.isLetterOrDigit() || ch == '_' || ch == '-')) {
                return null
            }
            scan--
        }
        return null
    }

    fun filterCommands(query: String): List<SlashCommandItem> {
        val cleaned = query.trim().lowercase()
        if (cleaned.isEmpty()) return allCommands
        val startsWithMatches = allCommands.filter {
            it.trigger.startsWith(cleaned) || it.title.lowercase().startsWith(cleaned)
        }
        val containsMatches = allCommands.filter {
            it !in startsWithMatches &&
                (it.trigger.contains(cleaned) || it.title.lowercase().contains(cleaned))
        }
        return startsWithMatches + containsMatches
    }

    fun applyCommand(
        text: String,
        activeQuery: ActiveSlashQuery,
        commandId: SlashCommandId,
        todayIsoDate: String,
        wikiTargetTitle: String? = null
    ): SlashReplacementResult {
        val safeStart = activeQuery.startIndex.coerceIn(0, text.length)
        val safeEnd = activeQuery.endIndex.coerceIn(safeStart, text.length)
        val atLineStart = safeStart == 0 || text[safeStart - 1] == '\n'

        val (snippet, cursorOffsetInSnippet) = when (commandId) {
            SlashCommandId.H1 -> "# " to 2
            SlashCommandId.H2 -> "## " to 3
            SlashCommandId.H3 -> "### " to 4
            SlashCommandId.MATH -> {
                val block = if (atLineStart) "$$\n\n$$" else "\n$$\n\n$$"
                val offset = if (atLineStart) 3 else 4
                block to offset
            }
            SlashCommandId.CODE -> {
                val block = if (atLineStart) "```\n\n```" else "\n```\n\n```"
                val offset = if (atLineStart) 4 else 5
                block to offset
            }
            SlashCommandId.TABLE -> {
                val table = "| Column 1 | Column 2 |\n| --- | --- |\n|  |  |"
                val full = if (atLineStart) table else "\n$table"
                val cellOffset = full.indexOf("|  |") + 2
                full to cellOffset
            }
            SlashCommandId.TODO -> {
                val line = if (atLineStart) "- [ ] " else "\n- [ ] "
                line to line.length
            }
            SlashCommandId.DIVIDER -> {
                val hr = if (atLineStart) "---\n" else "\n---\n"
                hr to hr.length
            }
            SlashCommandId.DATE -> {
                todayIsoDate to todayIsoDate.length
            }
            SlashCommandId.LINK -> {
                val cleanTitle = wikiTargetTitle?.trim().orEmpty()
                if (cleanTitle.isNotEmpty()) {
                    val token = "[[$cleanTitle]]"
                    token to token.length
                } else {
                    "[[]]" to 2
                }
            }
        }

        val updated = buildString(text.length + snippet.length) {
            append(text, 0, safeStart)
            append(snippet)
            append(text, safeEnd, text.length)
        }
        return SlashReplacementResult(
            newText = updated,
            newCursorIndex = (safeStart + cursorOffsetInSnippet).coerceIn(0, updated.length)
        )
    }

    /**
     * Detects an open `[[query` wiki-link autocomplete token immediately preceding [cursorIndex].
     * Stops scanning on newline or closing `]` so completed `[[Note]]` links do not re-trigger.
     */
    fun detectActiveWikiLinkQuery(text: String, cursorIndex: Int): ActiveWikiLinkQuery? {
        val safeCursor = cursorIndex.coerceIn(0, text.length)
        var scan = safeCursor - 1
        while (scan >= 0) {
            val ch = text[scan]
            if (ch == '\n' || ch == '\r' || ch == ']') {
                return null
            }
            if (ch == '[') {
                if (scan > 0 && text[scan - 1] == '[') {
                    val bracketStart = scan - 1
                    val query = text.substring(scan + 1, safeCursor)
                    if (query.length > 100 || query.contains('[')) return null
                    return ActiveWikiLinkQuery(
                        startIndex = bracketStart,
                        endIndex = safeCursor,
                        query = query
                    )
                }
                return null
            }
            scan--
        }
        return null
    }

    fun filterWikiLinkCandidates(
        notes: List<NoteEntity>,
        currentNoteId: String,
        query: String,
        limit: Int = 12
    ): List<NoteEntity> {
        val eligible = notes.filter { note ->
            !note.isTrashed && !note.isLocked && !note.isFolder && note.id != currentNoteId
        }
        val cleaned = query.trim()
        val ordered = if (cleaned.isEmpty()) {
            eligible.sortedBy { it.title.lowercase() }
        } else {
            val startsWith = eligible.filter { it.title.startsWith(cleaned, ignoreCase = true) }
                .sortedBy { it.title.lowercase() }
            val contains = eligible.filter {
                !it.title.startsWith(cleaned, ignoreCase = true) &&
                    it.title.contains(cleaned, ignoreCase = true)
            }.sortedBy { it.title.lowercase() }
            startsWith + contains
        }
        return ordered.take(limit)
    }

    fun applyWikiLinkSelection(
        text: String,
        activeQuery: ActiveWikiLinkQuery,
        targetTitle: String
    ): SlashReplacementResult {
        val safeStart = activeQuery.startIndex.coerceIn(0, text.length)
        var safeEnd = activeQuery.endIndex.coerceIn(safeStart, text.length)
        // Consume auto-closed ']]' immediately after cursor if present
        if (safeEnd + 1 < text.length && text[safeEnd] == ']' && text[safeEnd + 1] == ']') {
            safeEnd += 2
        } else if (safeEnd < text.length && text[safeEnd] == ']') {
            safeEnd += 1
        }
        val cleanTitle = targetTitle.trim()
        val token = "[[$cleanTitle]]"
        val updated = buildString(text.length + token.length) {
            append(text, 0, safeStart)
            append(token)
            append(text, safeEnd, text.length)
        }
        return SlashReplacementResult(
            newText = updated,
            newCursorIndex = (safeStart + token.length).coerceIn(0, updated.length)
        )
    }
}
