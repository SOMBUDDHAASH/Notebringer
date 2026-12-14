package com.notebringer.app.ui.editor.history

import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorHistoryManagerTest {

    private fun fakeCommand(pageId: String, seq: Int): BlockEditorCommand.AddBlock =
        BlockEditorCommand.AddBlock(
            pageId = pageId,
            block = ContentBlockEntity(
                id = "cmd_$seq",
                pageId = pageId,
                noteId = "note_test",
                type = ContentBlockType.TEXT_BOX,
                placement = BlockPlacement.FLOATING,
                xPt = 0f,
                yPt = 0f,
                widthPt = 120f,
                heightPt = 64f,
                zIndex = seq,
                rawContent = "seq_$seq"
            )
        )

    @Test
    fun `record undo redo and branch truncation behave accurately`() {
        val manager = EditorHistoryManager()
        assertFalse(manager.canUndo.value)
        assertFalse(manager.canRedo.value)

        val c1 = fakeCommand("p1", 1)
        val c2 = fakeCommand("p1", 2)
        val c3 = fakeCommand("p1", 3)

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
            manager.record(fakeCommand("p1", i))
        }

        val popped = mutableListOf<Int>()
        while (true) {
            val cmd = manager.popUndo() as? BlockEditorCommand.AddBlock ?: break
            popped += cmd.block.zIndex
        }

        assertEquals(100, popped.size)
        assertEquals(105, popped.first())
        assertEquals(6, popped.last())
    }

    @Test
    fun `purgeForPage removes only commands targeting deleted page`() {
        val manager = EditorHistoryManager()
        manager.record(fakeCommand("p1", 1))
        manager.record(fakeCommand("p2", 2))
        manager.record(fakeCommand("p1", 3))

        manager.purgeForPage("p1")

        val remaining = manager.popUndo() as BlockEditorCommand.AddBlock
        assertEquals("p2", remaining.pageId)
        assertEquals(2, remaining.block.zIndex)
        assertNull(manager.popUndo())
    }
}
