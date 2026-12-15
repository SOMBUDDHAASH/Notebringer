package com.notebringer.app.domain.model

sealed interface LibraryFilter {
    data object AllNotes : LibraryFilter
    data object Uncategorized : LibraryFilter
    data object Favorites : LibraryFilter
    data class Folder(val folderId: String) : LibraryFilter
    data class Branch(val parentNoteId: String) : LibraryFilter
    data class Tag(val tagId: String) : LibraryFilter
    data class SavedSearch(val savedSearchNoteId: String) : LibraryFilter
}
