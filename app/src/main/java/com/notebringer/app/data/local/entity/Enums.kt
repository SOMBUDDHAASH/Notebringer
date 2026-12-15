package com.notebringer.app.data.local.entity

enum class PageMode {
    PAGED,
    INFINITE
}

/** Standard PDF point dimensions (1 inch = 72 pt). */
enum class PageSize(val widthPt: Float, val heightPt: Float, val displayName: String) {
    A4(widthPt = 595.28f, heightPt = 841.89f, displayName = "A4"),
    LETTER(widthPt = 612.0f, heightPt = 792.0f, displayName = "US Letter"),
    A5(widthPt = 419.53f, heightPt = 595.28f, displayName = "A5"),
    CUSTOM(widthPt = 595.28f, heightPt = 841.89f, displayName = "Custom")
}

enum class PaperTemplate(val displayName: String) {
    BLANK("Blank"),
    RULED_NARROW("Narrow Ruled"),
    RULED_WIDE("Wide Ruled"),
    GRID_SQUARE("Square Grid"),
    GRID_ISOMETRIC("Isometric Grid"),
    DOTTED("Dotted"),
    CORNELL("Cornell Notes")
}

enum class PaperTheme(val displayName: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    SEPIA("Warm Sepia"),
    DARK("Dark")
}

enum class ContentBlockType {
    AI_MARKDOWN,
    TEXT_BOX,
    IMAGE,
    AUDIO_MARKER
}

enum class BlockPlacement {
    FLOW,
    FLOATING
}

enum class NoteSortOption(val displayName: String) {
    GROUP_BY_DATE("Group by date"),
    UPDATED_DESC("Last modified (newest)"),
    UPDATED_ASC("Last modified (oldest)"),
    CREATED_DESC("Created (newest)"),
    TITLE_ASC("Title (A-Z)"),
    TITLE_DESC("Title (Z-A)")
}

/** Distinguishes Trilium-style `#label` metadata from `~relation` directed note links. */
enum class AttributeType {
    LABEL,
    RELATION
}
