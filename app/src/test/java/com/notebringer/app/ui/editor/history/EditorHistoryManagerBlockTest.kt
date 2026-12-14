package com.notebringer.app.ui.editor.history

import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorHistoryManagerBlockTest {

    private fun sampleBlock(id: String = "b1", content: String = "initial"): ContentBlockEntity =
        ContentBlockEntity(
            id = id,
            pageId = "p1",
            noteId = "n1",
            type = ContentBlockType.AI_MARKDOWN,
            placement = BlockPlacement.FLOATING,
            xPt = 20f,
            yPt = 30f,
            widthPt = 280f,
            heightPt = 140f,
            zIndex = 0,
            rawContent = content
        )

    @Test
    fun `add edit transform and remove block commands undo and redo cleanly`() {
        val history = EditorHistoryManager()
        var blocks = emptyList<ContentBlockEntity>()

        val block = sampleBlock()
        val addCmd = BlockEditorCommand.AddBlock("p1", block)
        blocks = addCmd.apply(blocks)
        history.record(addCmd)
        assertEquals(1, blocks.size)

        val editCmd = BlockEditorCommand.UpdateBlockContent(
            pageId = "p1",
            blockId = "b1",
            beforeContent = "initial",
            afterContent = "updated \\overline{\\text{RD}}",
            beforeEditingRaw = true,
            afterEditingRaw = false
        )
        blocks = editCmd.apply(blocks)
        history.record(editCmd)
        assertEquals("updated \\overline{\\text{RD}}", blocks.first().rawContent)

        val transformCmd = BlockEditorCommand.TransformBlock(
            pageId = "p1",
            blockId = "b1",
            beforeXPt = 20f,
            beforeYPt = 30f,
            beforeWidthPt = 280f,
            beforeHeightPt = 140f,
            beforeZIndex = 0,
            beforePlacement = BlockPlacement.FLOATING,
            afterXPt = 80f,
            afterYPt = 120f,
            afterWidthPt = 340f,
            afterHeightPt = 200f,
            afterZIndex = 2,
            afterPlacement = BlockPlacement.FLOATING
        )
        blocks = transformCmd.apply(blocks)
        history.record(transformCmd)
        assertEquals(80f, blocks.first().xPt, 1e-4f)
        assertEquals(2, blocks.first().zIndex)

        val removeCmd = BlockEditorCommand.RemoveBlock("p1", blocks.first())
        blocks = removeCmd.apply(blocks)
        history.record(removeCmd)
        assertTrue(blocks.isEmpty())

        // Undo back through remove -> transform -> edit -> add
        blocks = (history.popUndo() as BlockEditorCommand).revert(blocks)
        assertEquals(1, blocks.size)
        assertEquals(80f, blocks.first().xPt, 1e-4f)

        blocks = (history.popUndo() as BlockEditorCommand).revert(blocks)
        assertEquals(20f, blocks.first().xPt, 1e-4f)
        assertEquals(0, blocks.first().zIndex)

        blocks = (history.popUndo() as BlockEditorCommand).revert(blocks)
        assertEquals("initial", blocks.first().rawContent)

        blocks = (history.popUndo() as BlockEditorCommand).revert(blocks)
        assertTrue(blocks.isEmpty())

        // Redo add + edit
        blocks = (history.popRedo() as BlockEditorCommand).apply(blocks)
        blocks = (history.popRedo() as BlockEditorCommand).apply(blocks)
        assertEquals("updated \\overline{\\text{RD}}", blocks.first().rawContent)
    }
}
