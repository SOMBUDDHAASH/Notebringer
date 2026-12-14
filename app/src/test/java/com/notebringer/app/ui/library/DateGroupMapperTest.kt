package com.notebringer.app.ui.library

import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteWithTags
import com.notebringer.app.domain.model.DateBucket
import com.notebringer.app.domain.model.DateGroupMapper
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class DateGroupMapperTest {

    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 16) // Wednesday

    private fun noteAt(id: String, date: LocalDate, isPinned: Boolean = false): NoteWithTags {
        val millis = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        return NoteWithTags(
            note = NoteEntity(
                id = id,
                title = id,
                isPinned = isPinned,
                createdAt = millis,
                updatedAt = millis
            ),
            tags = emptyList()
        )
    }

    @Test
    fun `groups pinned, today, yesterday, this week, this month, and older months`() {
        val notes = listOf(
            noteAt("older", LocalDate.of(2026, 11, 20)),
            noteAt("thisMonth", LocalDate.of(2026, 12, 2)),
            noteAt("thisWeek", LocalDate.of(2026, 12, 14)),
            noteAt("yesterday", LocalDate.of(2026, 12, 15)),
            noteAt("today", today),
            noteAt("pinned", LocalDate.of(2025, 1, 1), isPinned = true)
        )

        val sections = DateGroupMapper.groupNotes(notes, today = today, zoneId = zone)

        assertEquals(
            listOf(
                DateBucket.Pinned,
                DateBucket.Today,
                DateBucket.Yesterday,
                DateBucket.ThisWeek,
                DateBucket.ThisMonth,
                DateBucket.MonthYear(YearMonth.of(2026, 11))
            ),
            sections.map { it.bucket }
        )
        assertEquals(listOf("pinned"), sections[0].notes.map { it.note.id })
        assertEquals(listOf("today"), sections[1].notes.map { it.note.id })
    }
}
