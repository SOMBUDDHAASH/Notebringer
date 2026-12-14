package com.notebringer.app.domain.model

import com.notebringer.app.data.local.entity.FolderEntity

data class FolderTreeNode(
    val folder: FolderEntity,
    val depth: Int,
    val children: List<FolderTreeNode>
)

object FolderTreeBuilder {

    fun build(folders: List<FolderEntity>): List<FolderTreeNode> {
        if (folders.isEmpty()) return emptyList()

        val byId = folders.associateBy { it.id }
        val childrenByParent = folders.groupBy { folder ->
            // Treat folders whose parent is missing or trashed as roots
            folder.parentId?.takeIf { it in byId }
        }

        val visited = HashSet<String>(folders.size)

        fun buildSubtree(parentId: String?, depth: Int): List<FolderTreeNode> {
            val siblings = childrenByParent[parentId].orEmpty()
                .sortedWith(compareBy<FolderEntity> { it.sortOrder }.thenBy { it.name.lowercase() })

            return siblings.mapNotNull { folder ->
                if (!visited.add(folder.id)) return@mapNotNull null
                FolderTreeNode(
                    folder = folder,
                    depth = depth,
                    children = buildSubtree(folder.id, depth + 1)
                )
            }
        }

        return buildSubtree(parentId = null, depth = 0)
    }

    fun flatten(nodes: List<FolderTreeNode>): List<FolderTreeNode> = buildList {
        fun visit(list: List<FolderTreeNode>) {
            for (node in list) {
                add(node)
                visit(node.children)
            }
        }
        visit(nodes)
    }
}
