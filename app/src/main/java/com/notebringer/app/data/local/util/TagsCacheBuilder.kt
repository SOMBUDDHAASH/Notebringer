package com.notebringer.app.data.local.util

import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType

/**
 * Formats assigned tag names and effective `#label` attributes (`LABEL` only; `RELATION` UUIDs are
 * omitted) into a single FTS4-indexed `tags_cache` string for `NoteEntity`.
 */
object TagsCacheBuilder {

    fun build(tagNames: List<String>, attributes: List<AttributeEntity>): String {
        val parts = LinkedHashSet<String>()
        for (tag in tagNames) {
            val trimmed = tag.trim()
            if (trimmed.isNotEmpty()) {
                parts += trimmed
            }
        }
        for (attr in attributes) {
            if (attr.type != AttributeType.LABEL) continue
            val k = attr.name.trim().removePrefix("#")
            if (k.equals("savedSearch", ignoreCase = true) ||
                k.equals("searchString", ignoreCase = true) ||
                k.equals("viewType", ignoreCase = true) ||
                k.equals("kanbanGroupBy", ignoreCase = true) ||
                k.equals("calendarRoot", ignoreCase = true)
            ) {
                continue
            }
            val v = attr.value.trim()
            if (k.isNotEmpty() && v.isNotEmpty()) {
                parts += "$k=$v"
            } else if (k.isNotEmpty()) {
                parts += k
            }
        }
        return parts.joinToString(" ")
    }
}
