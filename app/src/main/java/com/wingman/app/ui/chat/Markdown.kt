package com.wingman.app.ui.chat

// Light markdown for chat replies: bold, italics, bullet and numbered lists, headings (shown bold), inline code and
// code blocks. Plain Kotlin so it's unit tested; ChatMarkdown.kt draws it. Anything else stays as written. It runs on
// every streamed chunk, so an unclosed marker shows as is until its closer arrives (an open code fence is a code block).

/** A run of text with one style. */
data class MdSpan(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false)

/** One list item: [marker] is "•" or the number as written ("3."), [level] 0 or 1 (indented). */
data class MdItem(val marker: String, val spans: List<MdSpan>, val level: Int = 0)

sealed interface MdBlock {
    /** Lines joined with "\n" (chat replies use single line breaks on purpose). */
    data class Paragraph(val spans: List<MdSpan>) : MdBlock

    data class Heading(val spans: List<MdSpan>) : MdBlock

    data class ListBlock(val ordered: Boolean, val items: List<MdItem>) : MdBlock

    data class Code(val text: String) : MdBlock
}

object Markdown {
    private val FENCE = Regex("""^\s*```.*$""")
    private val BULLET = Regex("""^(\s*)[-*+•]\s+(.*)$""")
    private val NUMBERED = Regex("""^(\s*)(\d{1,3})[.)]\s+(.*)$""")
    private val HEADING = Regex("""^\s*#{1,6}\s+(.*)$""")

    fun parse(text: String): List<MdBlock> {
        val blocks = mutableListOf<MdBlock>()
        val paragraph = mutableListOf<String>()
        var list: Pair<Boolean, MutableList<MdItem>>? = null
        var code: MutableList<String>? = null

        fun flushParagraph() {
            if (paragraph.isNotEmpty()) blocks += MdBlock.Paragraph(inline(paragraph.joinToString("\n")))
            paragraph.clear()
        }
        fun flushList() {
            list?.let { (ordered, items) -> blocks += MdBlock.ListBlock(ordered, items.toList()) }
            list = null
        }
        fun addItem(ordered: Boolean, item: MdItem) {
            flushParagraph()
            val open = list
            if (open == null || open.first != ordered) {
                flushList()
                list = ordered to mutableListOf(item)
            } else {
                open.second += item
            }
        }

        for (line in text.replace("\r\n", "\n").split('\n')) {
            val fence = code
            if (fence != null) {
                if (FENCE.matches(line)) {
                    blocks += MdBlock.Code(fence.joinToString("\n"))
                    code = null
                } else {
                    fence += line
                }
                continue
            }
            if (FENCE.matches(line)) {
                flushParagraph()
                flushList()
                code = mutableListOf()
                continue
            }
            if (line.isBlank()) {
                // A blank line ends a paragraph; a list carries on if the next line is another item of it.
                flushParagraph()
                continue
            }
            val bullet = BULLET.matchEntire(line)
            val numbered = NUMBERED.matchEntire(line)
            val heading = HEADING.matchEntire(line)
            when {
                bullet != null -> addItem(false, MdItem("•", inline(bullet.groupValues[2].trim()), level(bullet.groupValues[1])))
                numbered != null -> addItem(
                    true,
                    MdItem("${numbered.groupValues[2]}.", inline(numbered.groupValues[3].trim()), level(numbered.groupValues[1])),
                )
                heading != null -> {
                    flushParagraph()
                    flushList()
                    blocks += MdBlock.Heading(inline(heading.groupValues[1].trim().trimEnd('#').trim()))
                }
                else -> {
                    val open = list
                    if (open != null && line.startsWith(" ") && paragraph.isEmpty()) {
                        // An indented line under an item continues it.
                        val last = open.second.removeAt(open.second.lastIndex)
                        open.second += last.copy(spans = merge(last.spans + MdSpan("\n") + inline(line.trim())))
                    } else {
                        flushList()
                        paragraph += line.trimEnd()
                    }
                }
            }
        }
        code?.let { blocks += MdBlock.Code(it.joinToString("\n")) } // still streaming, or never closed
        flushParagraph()
        flushList()
        return blocks
    }

    private fun level(indent: String): Int = if (indent.replace("\t", "    ").length >= 2) 1 else 0

    /** Inline styles: `code` first (nothing inside it is styled), then **bold** / __bold__ and *italic* / _italic_. */
    fun inline(text: String): List<MdSpan> {
        val out = mutableListOf<MdSpan>()
        val buf = StringBuilder()
        var bold = false
        var italic = false
        fun emit() {
            if (buf.isNotEmpty()) out += MdSpan(buf.toString(), bold = bold, italic = italic)
            buf.clear()
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < text.length && text[i + 1] in ESCAPABLE -> {
                    buf.append(text[i + 1])
                    i += 2
                }
                c == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i + 1) {
                        emit()
                        out += MdSpan(text.substring(i + 1, end), code = true)
                        i = end + 1
                    } else {
                        buf.append(c)
                        i++
                    }
                }
                (c == '*' || c == '_') && text.startsWith("$c$c", i) && (bold || closes(text, i + 2, "$c$c")) -> {
                    emit()
                    bold = !bold
                    i += 2
                }
                c == '*' && (if (italic) i > 0 && !text[i - 1].isWhitespace() else opensItalic(text, i, '*')) -> {
                    emit()
                    italic = !italic
                    i++
                }
                c == '_' && (if (italic) closesUnderscore(text, i) else opensUnderscore(text, i)) -> {
                    emit()
                    italic = !italic
                    i++
                }
                else -> {
                    buf.append(c)
                    i++
                }
            }
        }
        emit()
        return merge(out)
    }

    /** The reply as plain text (for Copy): markers dropped, list markers and line breaks kept. */
    fun plainText(blocks: List<MdBlock>): String = blocks.joinToString("\n\n") { block ->
        when (block) {
            is MdBlock.Paragraph -> block.spans.joinToString("") { it.text }
            is MdBlock.Heading -> block.spans.joinToString("") { it.text }
            is MdBlock.Code -> block.text
            is MdBlock.ListBlock -> block.items.joinToString("\n") { item ->
                "  ".repeat(item.level) + item.marker + " " + item.spans.joinToString("") { it.text }
            }
        }
    }

    private const val ESCAPABLE = "\\`*_#-+.!"

    private fun closes(text: String, from: Int, marker: String): Boolean {
        val end = text.indexOf(marker, from)
        return end > from
    }

    /** "*word*" opens: something non-blank follows, and a closing "*" (not part of "**") comes after it. */
    private fun opensItalic(text: String, i: Int, c: Char): Boolean {
        if (i + 1 >= text.length || text[i + 1].isWhitespace() || text[i + 1] == c) return false
        var j = i + 2
        while (j < text.length) {
            if (text[j] == c && !text[j - 1].isWhitespace()) return true
            j++
        }
        return false
    }

    /** "_word_" only at word edges, so snake_case stays as it is. */
    private fun opensUnderscore(text: String, i: Int): Boolean {
        if (i > 0 && text[i - 1].isLetterOrDigit()) return false
        if (!opensItalic(text, i, '_')) return false
        var j = i + 2
        while (j < text.length) {
            if (text[j] == '_' && closesUnderscore(text, j)) return true
            j++
        }
        return false
    }

    private fun closesUnderscore(text: String, i: Int): Boolean =
        i > 0 && !text[i - 1].isWhitespace() && (i + 1 >= text.length || !text[i + 1].isLetterOrDigit())

    /** Adjacent spans with the same style become one. */
    private fun merge(spans: List<MdSpan>): List<MdSpan> {
        val out = mutableListOf<MdSpan>()
        for (s in spans) {
            if (s.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.bold == s.bold && last.italic == s.italic && last.code == s.code) {
                out[out.lastIndex] = last.copy(text = last.text + s.text)
            } else {
                out += s
            }
        }
        return out
    }
}
