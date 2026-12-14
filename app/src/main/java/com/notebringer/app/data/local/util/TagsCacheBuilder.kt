package com.notebringer.app.data.local.util

import com.notebringer.app.data.local.entity.NoteAttributeEntity

/**
 * Formats assigned tag names and custom `key=value` attributes into a single FTS4-indexed
 * `tags_cache` string for [com.notebringer.app.data.local.entity.NoteEntity].
 */
object TagsCacheBuilder {

    fun build(tagNames: List<String>, attributes: List<NoteAttributeEntity>): String {
        val parts = LinkedHashSet<String>()
        for (tag in tagNames) {
            val trimmed = tag.trim()
            if (trimmed.isNotEmpty()) {
                parts += trimmed
            }
        }
        for (attr in attributes) {
            val k = attr.attrKey.trim()
            val v = attr.attrValue.trim()
            if (k.isNotEmpty() && v.isNotEmpty()) {
                parts += "$k=$v"
            } else if (k.isNotEmpty()) {
                parts += k
            }
        }
        return parts.joinToString(" ")
    }
}
