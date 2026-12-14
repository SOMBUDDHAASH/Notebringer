package com.notebringer.app.domain.model

import com.notebringer.app.data.local.entity.NoteWithTags
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

sealed interface DateBucket {
    val label: String

    data object Pinned : DateBucket {
        override val label: String = "Pinned"
    }

    data object Today : DateBucket {
        override val label: String = "Today"
    }

    data object Yesterday : DateBucket {
        override val label: String = "Yesterday"
    }

    data object ThisWeek : DateBucket {
        override val label: String = "This Week"
    }

    data object ThisMonth : DateBucket {
        override val label: String = "This Month"
    }

    data class MonthYear(val yearMonth: YearMonth) : DateBucket {
        override val label: String = buildString {
            append(yearMonth.month.getDisplayName(TextStyle.FULL, Locale.getDefault()))
            append(' ')
            append(yearMonth.year)
        }
    }
}

data class NoteDateSection(
    val bucket: DateBucket,
    val notes: List<NoteWithTags>
)

object DateGroupMapper {

    fun groupNotes(
        notes: List<NoteWithTags>,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<NoteDateSection> {
        if (notes.isEmpty()) return emptyList()

        val pinned = mutableListOf<NoteWithTags>()
        val unpinnedBuckets = linkedMapOf<DateBucket, MutableList<NoteWithTags>>()

        val sorted = notes.sortedWith(
            compareByDescending<NoteWithTags> { it.note.isPinned }
                .thenByDescending { it.note.updatedAt }
        )

        val currentWeekFields = WeekFields.of(Locale.getDefault())
        val currentWeek = today.get(currentWeekFields.weekOfWeekBasedYear())
        val currentWeekYear = today.get(currentWeekFields.weekBasedYear())
        val currentYearMonth = YearMonth.from(today)

        for (item in sorted) {
            if (item.note.isPinned) {
                pinned += item
                continue
            }

            val noteDate = Instant.ofEpochMilli(item.note.updatedAt)
                .atZone(zoneId)
                .toLocalDate()

            val bucket = classifyDate(
                noteDate = noteDate,
                today = today,
                currentWeek = currentWeek,
                currentWeekYear = currentWeekYear,
                currentYearMonth = currentYearMonth,
                weekFields = currentWeekFields
            )
            unpinnedBuckets.getOrPut(bucket) { mutableListOf() }.add(item)
        }

        return buildList {
            if (pinned.isNotEmpty()) {
                add(NoteDateSection(DateBucket.Pinned, pinned))
            }
            unpinnedBuckets.forEach { (bucket, items) ->
                add(NoteDateSection(bucket, items))
            }
        }
    }

    internal fun classifyDate(
        noteDate: LocalDate,
        today: LocalDate,
        currentWeek: Int,
        currentWeekYear: Int,
        currentYearMonth: YearMonth,
        weekFields: WeekFields
    ): DateBucket = when {
        !noteDate.isBefore(today) -> DateBucket.Today
        noteDate == today.minusDays(1) -> DateBucket.Yesterday
        noteDate.get(weekFields.weekOfWeekBasedYear()) == currentWeek &&
            noteDate.get(weekFields.weekBasedYear()) == currentWeekYear -> DateBucket.ThisWeek
        YearMonth.from(noteDate) == currentYearMonth -> DateBucket.ThisMonth
        else -> DateBucket.MonthYear(YearMonth.from(noteDate))
    }
}
