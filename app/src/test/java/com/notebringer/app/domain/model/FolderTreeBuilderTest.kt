package com.notebringer.app.domain.model

import com.notebringer.app.data.local.entity.FolderEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class FolderTreeBuilderTest {

    @Test
    fun `builds deep nested tree and safely promotes orphaned folders`() {
        val root = FolderEntity(id = "f1", parentId = null, name = "Lectures", colorArgb = 0)
        val child = FolderEntity(id = "f2", parentId = "f1", name = "Math", colorArgb = 0)
        val grandChild = FolderEntity(id = "f3", parentId = "f2", name = "Linear Algebra", colorArgb = 0)
        val orphan = FolderEntity(id = "f4", parentId = "missing", name = "Orphan", colorArgb = 0)

        val tree = FolderTreeBuilder.build(listOf(grandChild, orphan, child, root))

        assertEquals(listOf("f1", "f4"), tree.map { it.folder.id })
        assertEquals(0, tree[0].depth)
        assertEquals(1, tree[0].children[0].depth)
        assertEquals(2, tree[0].children[0].children[0].depth)
        assertEquals("f3", tree[0].children[0].children[0].folder.id)
    }
}
