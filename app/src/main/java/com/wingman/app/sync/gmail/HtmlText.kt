package com.wingman.app.sync.gmail

// HTML email bodies to plain text, good enough for the bill extractor: blocks and table rows become lines, cells
// are separated by a space, entities are decoded, and scripts, styles and comments go. Plain Kotlin, unit tested.

private val OPT = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

private val COMMENT = Regex("""<!--.*?-->""", OPT)
private val DROPPED_BLOCKS = Regex("""<(script|style|head|title|noscript|template|svg)\b[^>]*>.*?</\1\s*>""", OPT)
private val BREAK = Regex("""<br\b[^>]*>""", OPT)
private val BLOCK_TAG = Regex(
    """</?(?:p|div|tr|li|ul|ol|h[1-6]|table|tbody|thead|tfoot|section|article|header|footer|blockquote|center|hr|dt|dd|dl|pre|address|form|main|nav|aside)\b[^>]*>""",
    OPT,
)
private val CELL_END = Regex("""</t[dh]\s*>""", OPT)
private val ANY_TAG = Regex("""<[^>]*>""", OPT)
private val NUMERIC_ENTITY = Regex("""&#(x[0-9a-f]{1,6}|[0-9]{1,7});?""", RegexOption.IGNORE_CASE)
private val NAMED_ENTITY = Regex("""&([a-z][a-z0-9]{1,10});""", RegexOption.IGNORE_CASE)
private val INVISIBLE = Regex("""[​-‍⁠﻿­͏]""")
private val SPACES = Regex("""[ \t  -   　]+""")

private val NAMED = mapOf(
    "nbsp" to " ", "ensp" to " ", "emsp" to " ", "thinsp" to " ",
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
    "rsquo" to "'", "lsquo" to "'", "sbquo" to "'", "rdquo" to "\"", "ldquo" to "\"", "bdquo" to "\"",
    "ndash" to "-", "mdash" to "-", "minus" to "-", "hellip" to "...", "bull" to "•", "middot" to "·",
    "copy" to "©", "reg" to "®", "trade" to "™", "deg" to "°", "times" to "×", "rarr" to "→", "raquo" to "»",
    "laquo" to "«", "pound" to "£", "euro" to "€", "cent" to "¢", "inr" to "₹", "rupee" to "₹",
    "zwnj" to "", "zwj" to "", "shy" to "", "lrm" to "", "rlm" to "",
    "eacute" to "é", "egrave" to "è", "aacute" to "á", "agrave" to "à", "iacute" to "í", "oacute" to "ó",
    "uacute" to "ú", "ccedil" to "ç", "ntilde" to "ñ", "auml" to "ä", "ouml" to "ö", "uuml" to "ü",
)

object HtmlText {

    /** Visible text of [html], one line per block or table row, blank lines dropped. */
    fun toText(html: String): String {
        var s = COMMENT.replace(html, " ")
        s = DROPPED_BLOCKS.replace(s, " ")
        s = BREAK.replace(s, "\n")
        s = BLOCK_TAG.replace(s, "\n")
        s = CELL_END.replace(s, " ")
        s = ANY_TAG.replace(s, "")
        // Entities last, so an escaped "&lt;b&gt;" stays text instead of becoming a tag.
        s = decodeEntities(s)
        return tidyLines(s)
    }

    /** Decodes `&amp;`, `&#8377;`, `&#x20B9;` and the common named entities; unknown ones are left as they are. */
    fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        val numeric = NUMERIC_ENTITY.replace(text) { m ->
            val v = m.groupValues[1]
            val code = if (v.startsWith("x", ignoreCase = true)) v.drop(1).toIntOrNull(16) else v.toIntOrNull()
            if (code == null || code == 0 || code > 0x10FFFF || code in 0xD800..0xDFFF) {
                m.value
            } else {
                String(Character.toChars(code))
            }
        }
        return NAMED_ENTITY.replace(numeric) { m -> NAMED[m.groupValues[1].lowercase()] ?: m.value }
    }

    /** Collapses spaces in each line, trims, drops invisible characters and empty lines. */
    fun tidyLines(text: String): String = text
        .replace("\r\n", "\n").replace('\r', '\n')
        .replace(INVISIBLE, "")
        .lineSequence()
        .map { SPACES.replace(it, " ").trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
}
