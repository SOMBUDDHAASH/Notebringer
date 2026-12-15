package com.notebringer.app.data.markdown

import com.notebringer.app.data.local.entity.NoteEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlashCommandEngineTest {

    @Test
    fun `detectActiveQuery triggers at start or whitespace boundary and stops on invalid chars`() {
        val atStart = SlashCommandEngine.detectActiveQuery("/ma", cursorIndex = 3)
        assertNotNull(atStart)
        assertEquals(0, atStart!!.startIndex)
        assertEquals(3, atStart.endIndex)
        assertEquals("ma", atStart.query)

        val afterSpace = SlashCommandEngine.detectActiveQuery("Notes /tod next", cursorIndex = 10)
        assertNotNull(afterSpace)
        assertEquals(6, afterSpace!!.startIndex)
        assertEquals(10, afterSpace.endIndex)
        assertEquals("tod", afterSpace.query)

        val bareSlash = SlashCommandEngine.detectActiveQuery("Line 1\n/", cursorIndex = 8)
        assertNotNull(bareSlash)
        assertEquals("", bareSlash!!.query)

        // URL slashes must never trigger slash menu
        assertNull(SlashCommandEngine.detectActiveQuery("https://example.com/ma", cursorIndex = 22))
        // Whitespace closes the active slash query
        assertNull(SlashCommandEngine.detectActiveQuery("/math ", cursorIndex = 6))
        // Overly long query > 16 chars ignored
        assertNull(SlashCommandEngine.detectActiveQuery("/abcdefghijklmnopq", cursorIndex = 18))
    }

    @Test
    fun `filterCommands ranks prefix matches cleanly`() {
        assertEquals(SlashCommandEngine.allCommands, SlashCommandEngine.filterCommands(""))

        val headingMatches = SlashCommandEngine.filterCommands("h")
        assertTrue(headingMatches.take(3).map { it.id } == listOf(SlashCommandId.H1, SlashCommandId.H2, SlashCommandId.H3))

        val mathMatches = SlashCommandEngine.filterCommands("ma")
        assertEquals(SlashCommandId.MATH, mathMatches.first().id)

        val checkboxByTitle = SlashCommandEngine.filterCommands("check")
        assertEquals(SlashCommandId.TODO, checkboxByTitle.first().id)
    }

    @Test
    fun `applyCommand inserts snippets and places cursor inside content area`() {
        // Heading at start preserving trailing text
        val h2Input = "/h2Summary"
        val h2Query = SlashCommandEngine.detectActiveQuery(h2Input, 3)!!
        val h2Result = SlashCommandEngine.applyCommand(
            text = h2Input,
            activeQuery = h2Query,
            commandId = SlashCommandId.H2,
            todayIsoDate = "2026-12-15"
        )
        assertEquals("## Summary", h2Result.newText)
        assertEquals(3, h2Result.newCursorIndex)

        // Display math places cursor on inner blank line
        val mathInput = "Before /math"
        val mathQuery = SlashCommandEngine.detectActiveQuery(mathInput, mathInput.length)!!
        val mathResult = SlashCommandEngine.applyCommand(
            text = mathInput,
            activeQuery = mathQuery,
            commandId = SlashCommandId.MATH,
            todayIsoDate = "2026-12-15"
        )
        assertEquals("Before \n$$\n\n$$", mathResult.newText)
        assertEquals("Before \n$$\n".length, mathResult.newCursorIndex)

        // Code block places cursor inside fence
        val codeInput = "/code"
        val codeResult = SlashCommandEngine.applyCommand(
            text = codeInput,
            activeQuery = SlashCommandEngine.detectActiveQuery(codeInput, 5)!!,
            commandId = SlashCommandId.CODE,
            todayIsoDate = "2026-12-15"
        )
        assertEquals("```\n\n```", codeResult.newText)
        assertEquals(4, codeResult.newCursorIndex)

        // Table places cursor inside first body cell
        val tableInput = "/table"
        val tableResult = SlashCommandEngine.applyCommand(
            text = tableInput,
            activeQuery = SlashCommandEngine.detectActiveQuery(tableInput, 6)!!,
            commandId = SlashCommandId.TABLE,
            todayIsoDate = "2026-12-15"
        )
        assertTrue(tableResult.newText.contains("| Column 1 | Column 2 |"))
        assertEquals(tableResult.newText.indexOf("|  |") + 2, tableResult.newCursorIndex)

        // Todo, divider, and date
        val todoResult = SlashCommandEngine.applyCommand(
            text = "/todo",
            activeQuery = ActiveSlashQuery(0, 5, "todo"),
            commandId = SlashCommandId.TODO,
            todayIsoDate = "2026-12-15"
        )
        assertEquals("- [ ] ", todoResult.newText)
        assertEquals(6, todoResult.newCursorIndex)

        val dateResult = SlashCommandEngine.applyCommand(
            text = "Due: /da",
            activeQuery = ActiveSlashQuery(5, 8, "da"),
            commandId = SlashCommandId.DATE,
            todayIsoDate = "2026-12-15"
        )
        assertEquals("Due: 2026-12-15", dateResult.newText)
        assertEquals("Due: 2026-12-15".length, dateResult.newCursorIndex)

        // Link with chosen target and fallback empty target
        val linkWithTarget = SlashCommandEngine.applyCommand(
            text = "See /lin",
            activeQuery = ActiveSlashQuery(4, 8, "lin"),
            commandId = SlashCommandId.LINK,
            todayIsoDate = "2026-12-15",
            wikiTargetTitle = "Digital Signal Processing"
        )
        assertEquals("See [[Digital Signal Processing]]", linkWithTarget.newText)
        assertEquals(linkWithTarget.newText.length, linkWithTarget.newCursorIndex)

        val linkEmptyTarget = SlashCommandEngine.applyCommand(
            text = "/link",
            activeQuery = ActiveSlashQuery(0, 5, "link"),
            commandId = SlashCommandId.LINK,
            todayIsoDate = "2026-12-15",
            wikiTargetTitle = null
        )
        assertEquals("[[]]", linkEmptyTarget.newText)
        assertEquals(2, linkEmptyTarget.newCursorIndex)
    }

    @Test
    fun `detectActiveWikiLinkQuery filters candidates cleanly and replaces token preserving cursor`() {
        val openAtStart = SlashCommandEngine.detectActiveWikiLinkQuery("[[Fourier", cursorIndex = 9)
        assertNotNull(openAtStart)
        assertEquals(0, openAtStart!!.startIndex)
        assertEquals(9, openAtStart.endIndex)
        assertEquals("Fourier", openAtStart.query)

        val openInlineEmpty = SlashCommandEngine.detectActiveWikiLinkQuery("See [[", cursorIndex = 6)
        assertNotNull(openInlineEmpty)
        assertEquals(4, openInlineEmpty!!.startIndex)
        assertEquals("", openInlineEmpty.query)

        // Single bracket, completed link, or newline must not trigger wiki-link autocomplete
        assertNull(SlashCommandEngine.detectActiveWikiLinkQuery("[link", cursorIndex = 5))
        assertNull(SlashCommandEngine.detectActiveWikiLinkQuery("[[Done]] next", cursorIndex = 13))
        assertNull(SlashCommandEngine.detectActiveWikiLinkQuery("[[\nFourier", cursorIndex = 10))

        val candidates = listOf(
            NoteEntity(id = "n_cur", title = "Current Signal Note"),
            NoteEntity(id = "n_locked", title = "Signal Secret", isLocked = true),
            NoteEntity(id = "n_trashed", title = "Signal Trash", isTrashed = true),
            NoteEntity(id = "f_dir", title = "Signal Folder", isFolder = true),
            NoteEntity(id = "n_sig", title = "Signal Processing"),
            NoteEntity(id = "n_dsp", title = "Digital Signals")
        )
        val filtered = SlashCommandEngine.filterWikiLinkCandidates(
            notes = candidates,
            currentNoteId = "n_cur",
            query = "sig"
        )
        assertEquals(listOf("n_sig", "n_dsp"), filtered.map { it.id })

        // Replacing `[[sig` inside plain prose
        val inlineText = "Review [[sig tomorrow"
        val inlineQuery = SlashCommandEngine.detectActiveWikiLinkQuery(inlineText, cursorIndex = 12)!!
        val inlineReplaced = SlashCommandEngine.applyWikiLinkSelection(
            text = inlineText,
            activeQuery = inlineQuery,
            targetTitle = "Signal Processing"
        )
        assertEquals("Review [[Signal Processing]] tomorrow", inlineReplaced.newText)
        assertEquals("Review [[Signal Processing]]".length, inlineReplaced.newCursorIndex)

        // Replacing `[[sig]]` when closing brackets already exist after cursor
        val autoClosedText = "Review [[sig]]!"
        val autoClosedQuery = SlashCommandEngine.detectActiveWikiLinkQuery(autoClosedText, cursorIndex = 12)!!
        val autoClosedReplaced = SlashCommandEngine.applyWikiLinkSelection(
            text = autoClosedText,
            activeQuery = autoClosedQuery,
            targetTitle = "Digital Signals"
        )
        assertEquals("Review [[Digital Signals]]!", autoClosedReplaced.newText)
        assertEquals("Review [[Digital Signals]]".length, autoClosedReplaced.newCursorIndex)
    }
}
