package com.notebringer.app.data.markdown

enum class TableAlignment {
    LEFT,
    CENTER,
    RIGHT
}

data class ListItem(
    val children: List<MarkdownBlock>
)

data class TaskListItem(
    val checked: Boolean,
    val sourceLineIndex: Int,
    val inlines: List<MarkdownInline>,
    val children: List<MarkdownBlock> = emptyList()
)

sealed interface MarkdownBlock {
    data class Heading(
        val level: Int,
        val inlines: List<MarkdownInline>
    ) : MarkdownBlock

    data class Paragraph(
        val inlines: List<MarkdownInline>
    ) : MarkdownBlock

    data class DisplayMath(
        val latex: String
    ) : MarkdownBlock

    data class CodeBlock(
        val language: String,
        val code: String
    ) : MarkdownBlock

    data class Table(
        val headers: List<List<MarkdownInline>>,
        val alignments: List<TableAlignment>,
        val rows: List<List<List<MarkdownInline>>>
    ) : MarkdownBlock

    data class BulletList(
        val items: List<ListItem>
    ) : MarkdownBlock

    data class OrderedList(
        val startNumber: Int,
        val items: List<ListItem>
    ) : MarkdownBlock

    data class TaskList(
        val items: List<TaskListItem>
    ) : MarkdownBlock

    data class Blockquote(
        val children: List<MarkdownBlock>
    ) : MarkdownBlock

    data object HorizontalRule : MarkdownBlock
}

sealed interface MarkdownInline {
    data class Text(val text: String) : MarkdownInline
    data class Bold(val children: List<MarkdownInline>) : MarkdownInline
    data class Italic(val children: List<MarkdownInline>) : MarkdownInline
    data class Strikethrough(val children: List<MarkdownInline>) : MarkdownInline
    data class InlineCode(val code: String) : MarkdownInline
    data class InlineMath(val latex: String) : MarkdownInline
    data class Link(
        val label: List<MarkdownInline>,
        val url: String
    ) : MarkdownInline
    data class WikiLink(val targetTitle: String) : MarkdownInline
}
