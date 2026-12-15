package com.notebringer.app.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object LibraryRoute

@Serializable
data object TrashRoute

@Serializable
data class EditorRoute(
    val noteId: String,
    val branchId: String? = null
)
