package com.wingman.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {

    private fun plain(text: String) = MdSpan(text)
    private fun bold(text: String) = MdSpan(text, bold = true)
    private fun italic(text: String) = MdSpan(text, italic = true)
    private fun code(text: String) = MdSpan(text, code = true)

    @Test
    fun `bold italics and inline code`() {
        assertEquals(
            listOf(plain("A "), bold("SIP"), plain(" is "), italic("monthly"), plain(", an "), code("FD"), plain(" is not.")),
            Markdown.inline("A **SIP** is *monthly*, an `FD` is not."),
        )
        assertEquals(listOf(bold("both")), Markdown.inline("__both__"))
        assertEquals(listOf(italic("this")), Markdown.inline("_this_"))
        assertEquals(listOf(MdSpan("x", bold = true, italic = true)), Markdown.inline("***x***"))
    }

    @Test
    fun `stray markers stay as written`() {
        assertEquals(listOf(plain("2 * 3 * 4 = 24")), Markdown.inline("2 * 3 * 4 = 24"))
        assertEquals(listOf(plain("use snake_case_names here")), Markdown.inline("use snake_case_names here"))
        assertEquals(listOf(plain("**not closed yet")), Markdown.inline("**not closed yet"))
        assertEquals(listOf(plain("a ` tick")), Markdown.inline("a ` tick"))
        assertEquals(listOf(plain("*literal*")), Markdown.inline("\\*literal\\*"))
    }

    @Test
    fun `nothing is styled inside code`() {
        assertEquals(listOf(code("**x** _y_")), Markdown.inline("`**x** _y_`"))
    }

    @Test
    fun `paragraphs keep single line breaks and split on blank lines`() {
        assertEquals(
            listOf(MdBlock.Paragraph(listOf(plain("one\ntwo"))), MdBlock.Paragraph(listOf(plain("three")))),
            Markdown.parse("one\ntwo\n\nthree"),
        )
    }

    @Test
    fun `bullet and numbered lists`() {
        val blocks = Markdown.parse("Options:\n- **SIP**: monthly\n* FD: lump sum\n\n1. Pick one\n2) Start")
        assertEquals(
            listOf(
                MdBlock.Paragraph(listOf(plain("Options:"))),
                MdBlock.ListBlock(
                    ordered = false,
                    items = listOf(MdItem("•", listOf(bold("SIP"), plain(": monthly"))), MdItem("•", listOf(plain("FD: lump sum")))),
                ),
                MdBlock.ListBlock(ordered = true, items = listOf(MdItem("1.", listOf(plain("Pick one"))), MdItem("2.", listOf(plain("Start"))))),
            ),
            blocks,
        )
    }

    @Test
    fun `a blank line between items keeps one list, nested items are indented`() {
        val blocks = Markdown.parse("1. first\n\n2. second\n  - detail")
        assertEquals(
            listOf(
                MdBlock.ListBlock(true, listOf(MdItem("1.", listOf(plain("first"))), MdItem("2.", listOf(plain("second"))))),
                MdBlock.ListBlock(false, listOf(MdItem("•", listOf(plain("detail")), level = 1))),
            ),
            blocks,
        )
    }

    @Test
    fun `an indented line continues the item above`() {
        assertEquals(
            listOf(MdBlock.ListBlock(false, listOf(MdItem("•", listOf(plain("first\nmore about it")))))),
            Markdown.parse("- first\n   more about it"),
        )
    }

    @Test
    fun `code blocks, closed or still streaming`() {
        assertEquals(
            listOf(MdBlock.Paragraph(listOf(plain("Try:"))), MdBlock.Code("val x = 1\n  **y**"), MdBlock.Paragraph(listOf(plain("Done.")))),
            Markdown.parse("Try:\n```kotlin\nval x = 1\n  **y**\n```\nDone."),
        )
        assertEquals(listOf(MdBlock.Code("print(1)")), Markdown.parse("```\nprint(1)"))
    }

    @Test
    fun `headings are bold lines`() {
        assertEquals(listOf(MdBlock.Heading(listOf(plain("SIP vs FD"))), MdBlock.Paragraph(listOf(plain("body")))), Markdown.parse("## SIP vs FD\nbody"))
    }

    @Test
    fun `bold at the start of a line is not a bullet`() {
        assertEquals(listOf(MdBlock.Paragraph(listOf(bold("Note:"), plain(" check it")))), Markdown.parse("**Note:** check it"))
    }

    @Test
    fun `plain text for copy`() {
        val text = "**SIP** is *monthly*.\n\n- one\n- `two`\n\n```\ncode\n```"
        assertEquals("SIP is monthly.\n\n• one\n• two\n\ncode", Markdown.plainText(Markdown.parse(text)))
        assertEquals("", Markdown.plainText(Markdown.parse("")))
    }

    @Test
    fun `windows line endings`() {
        assertEquals(listOf(MdBlock.Paragraph(listOf(plain("a\nb")))), Markdown.parse("a\r\nb"))
    }
}
