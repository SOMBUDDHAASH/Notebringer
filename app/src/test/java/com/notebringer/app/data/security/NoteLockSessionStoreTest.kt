package com.notebringer.app.data.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteLockSessionStoreTest {

    @Test
    fun `unlock single lock and clearAll background behavior`() {
        val store = NoteLockSessionStore()

        assertFalse(store.isUnlocked("note-1"))
        store.unlockNote("note-1")
        store.unlockNote("note-2")

        assertTrue(store.isUnlocked("note-1"))
        assertTrue(store.isUnlocked("note-2"))
        assertEquals(setOf("note-1", "note-2"), store.unlockedNoteIds.value)

        // Explicit single-note re-lock leaves others unlocked
        store.lockNote("note-1")
        assertFalse(store.isUnlocked("note-1"))
        assertTrue(store.isUnlocked("note-2"))

        // App moving to background without an external transition clears all unlocked notes
        store.onAppMovedToBackground()
        assertFalse(store.isUnlocked("note-2"))
        assertTrue(store.unlockedNoteIds.value.isEmpty())
    }

    @Test
    fun `external transition flag prevents clearing unlocks when launching OS prompts`() {
        val store = NoteLockSessionStore()
        store.unlockNote("note-private")

        store.markExternalTransition()
        store.onAppMovedToBackground()
        assertTrue(store.isUnlocked("note-private"))

        // Subsequent normal background transition without marker clears session cleanly
        store.onAppMovedToBackground()
        assertFalse(store.isUnlocked("note-private"))
    }
}
