package com.notebringer.app.ui.editor.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorHistoryManagerTest {

    private data class FakeCommand(
        override val pageId: String,
        val seq: Int
    ) : EditorCommand

    @Test
    fun `record undo redo and branch truncation behave accurately`() {
        val manager = EditorHistoryManager()
        assertFalse(manager.canUndo.value)
        assertFalse(manager.canRedo.value)

        val c1 = FakeCommand("p1", 1)
        val c2 = FakeCommand("p1", 2)
        val c3 = FakeCommand("p1", 3)

        manager.record(c1)
        manager.record(c2)
        assertTrue(manager.canUndo.value)
        assertFalse(manager.canRedo.value)

        assertEquals(c2, manager.popUndo())
        assertTrue(manager.canUndo.value)
        assertTrue(manager.canRedo.value)

        assertEquals(c2, manager.popRedo())
        assertFalse(manager.canRedo.value)

        assertEquals(c2, manager.popUndo())
        // Recording a new edit after undo must truncate redo branch
        manager.record(c3)
        assertFalse(manager.canRedo.value)
        assertNull(manager.popRedo())
        assertEquals(c3, manager.popUndo())
        assertEquals(c1, manager.popUndo())
        assertNull(manager.popUndo())
    }

    @Test
    fun `evicts oldest commands beyond 100 steps`() {
        val manager = EditorHistoryManager(maxSteps = 100)
        for (i in 1..105) {
            manager.record(FakeCommand("p1", i))
        }

        val popped = mutableListOf<Int>()
        while (true) {
            val cmd = manager.popUndo() as? FakeCommand ?: break
            popped += cmd.seq
        }

        assertEquals(100, popped.size)
        assertEquals(105, popped.first())
        assertEquals(6, popped.last())
    }

    @Test
    fun `purgeForPage removes only commands targeting deleted page`() {
        val manager = EditorHistoryManager()
        manager.record(FakeCommand("p1", 1))
        manager.record(FakeCommand("p2", 2))
        manager.record(FakeCommand("p1", 3))

        manager.purgeForPage("p1")

        val remaining = manager.popUndo() as FakeCommand
        assertEquals("p2", remaining.pageId)
        assertEquals(2, remaining.seq)
        assertNull(manager.popUndo())
    }
}
