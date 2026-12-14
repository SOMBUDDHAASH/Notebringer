package com.notebringer.app.data.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory session store of private note IDs unlocked during the active foreground session.
 *
 * Cleared automatically when the app moves to the background via [NotebringerApplication],
 * while allowing explicit single-note re-locking and transient external OS transitions (e.g.
 * `BiometricPrompt`, document scanner, or file pickers) without accidental lockouts.
 */
@Singleton
class NoteLockSessionStore @Inject constructor() {

    private val _unlockedNoteIds = MutableStateFlow<Set<String>>(emptySet())
    val unlockedNoteIds: StateFlow<Set<String>> = _unlockedNoteIds.asStateFlow()

    @Volatile
    private var suppressNextBackgroundClear: Boolean = false

    fun isUnlocked(noteId: String): Boolean = noteId in _unlockedNoteIds.value

    fun unlockNote(noteId: String) {
        _unlockedNoteIds.update { it + noteId }
    }

    fun lockNote(noteId: String) {
        _unlockedNoteIds.update { it - noteId }
    }

    fun clearAll() {
        _unlockedNoteIds.value = emptySet()
    }

    /**
     * Marks that the app is temporarily launching an external system activity (credential prompt,
     * scanner, photo picker, SAF dialog) so returning from it does not clear session unlocks.
     */
    fun markExternalTransition() {
        suppressNextBackgroundClear = true
    }

    internal fun onAppMovedToBackground() {
        if (suppressNextBackgroundClear) {
            suppressNextBackgroundClear = false
            return
        }
        clearAll()
    }

    internal fun clearExternalTransitionFlag() {
        suppressNextBackgroundClear = false
    }
}
