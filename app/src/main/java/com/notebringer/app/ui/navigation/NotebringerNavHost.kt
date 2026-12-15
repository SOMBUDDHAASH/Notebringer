package com.notebringer.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.notebringer.app.ui.editor.EditorScreen
import com.notebringer.app.ui.library.LibraryScreen
import com.notebringer.app.ui.library.TrashScreen

@Composable
fun NotebringerNavHost(
    navController: NavHostController = rememberNavController()
) {
    NavHost(
        navController = navController,
        startDestination = LibraryRoute
    ) {
        composable<LibraryRoute> {
            LibraryScreen(
                onOpenNote = { noteId, branchId ->
                    navController.navigate(EditorRoute(noteId = noteId, branchId = branchId))
                },
                onOpenTrash = {
                    navController.navigate(TrashRoute)
                }
            )
        }
        composable<TrashRoute> {
            TrashScreen(
                onBack = { navController.popBackStack() }
            )
        }
        composable<EditorRoute> {
            EditorScreen(
                onBack = { navController.popBackStack() },
                onOpenNote = { nextNoteId, nextBranchId ->
                    navController.navigate(EditorRoute(noteId = nextNoteId, branchId = nextBranchId))
                }
            )
        }
    }
}
