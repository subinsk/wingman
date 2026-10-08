package com.wingman.app.sync.gmail

// HTML email bodies to plain text, good enough for the bill extractor: blocks and table rows become lines, cells
// are separated by a space, entities are decoded, and scripts, styles and comments go. Plain Kotlin, unit tested.

// Tags are handled by a single forward scan (no regex over the markup): hostile mail like 4 MB of "<!--<!--…" or
// "<<<<…" can't make it rescan from every opener. Each lookahead either jumps the cursor past what it found or, when
// nothing is found, ends the scan, so the work is linear in the input.

/** Elements whose content is never shown: dropped up to their closing tag (or the end, if it never closes). */
private val DROPPED = setOf("script", "style", "head", "title", "noscript", "template", "svg")

/** Elements that start a new line. */
private val BLOCKS = setOf(
    "p", "div", "tr", "li", "ul", "ol", "h1", "h2", "h3", "h4", "h5", "h6", "table", "tbody", "thead", "tfoot",
    "section", "article", "header", "footer", "blockquote", "center", "hr", "dt", "dd", "dl", "pre", "address",
    "form", "main", "nav", "aside", "br",
)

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

    /** Only this much of an HTML part is read: bills say what matters near the top. */
    const val MAX_HTML = 256 * 1024

    /**
     * Visible text of [html] (its first [MAX_HTML] characters), one line per block or table row, blank lines
     * dropped. Linear time whatever the input.
     */
    fun toText(html: String): String =
        // Entities after tags, so an escaped "&lt;b&gt;" stays text instead of becoming a tag.
        tidyLines(decodeEntities(stripTags(html.take(MAX_HTML))))

    /**
     * Removes tags in one pass: comments and [DROPPED] elements go with their content, [BLOCKS] become line breaks,
     * a closing cell becomes a space, other tags vanish. A `<` that can't start a tag ("a < b") stays as text. An
     * unclosed comment or dropped element hides the rest (as a browser does); a tag that never closes leaves the
     * rest as text.
     */
    fun stripTags(html: String): String {
        val n = html.length
        val out = StringBuilder(minOf(n, 64 * 1024))
        var i = 0
        while (i < n) {
            val lt = html.indexOf('<', i)
            if (lt < 0) {
                out.append(html, i, n)
                break
            }
            out.append(html, i, lt)
            if (html.startsWith("<!--", lt)) {
                val end = html.indexOf("-->", lt + 4)
                if (end < 0) break
                out.append(' ')
                i = end + 3
                continue
            }
            // Check the next character before looking for '>': "<<<<…" must not search the rest once per '<'.
            val next = if (lt + 1 < n) html[lt + 1] else ' '
            if (!(next.isLetter() || next == '/' || next == '!' || next == '?')) {
                out.append('<')
                i = lt + 1
                continue
            }
            val gt = html.indexOf('>', lt + 1)
            if (gt < 0) {
                out.append(html, lt, n)
                break
            }
            var j = lt + 1
            val closing = html[j] == '/'
            if (closing) j++
            val start = j
            while (j < gt && html[j].isLetterOrDigit()) j++
            val name = html.substring(start, j).lowercase()
            if (!closing && name in DROPPED && html[gt - 1] != '/') {
                val close = findClosing(html, name, gt + 1)
                if (close < 0) break
                val closeEnd = html.indexOf('>', close)
                if (closeEnd < 0) break
                out.append(' ')
                i = closeEnd + 1
                continue
            }
            when {
                name in BLOCKS -> out.append('\n')
                closing && (name == "td" || name == "th") -> out.append(' ')
            }
            i = gt + 1
        }
        return out.toString()
    }

    /** Where `</name` starts (case-insensitive, whole name) at or after [from], or -1. One forward scan. */
    private fun findClosing(html: String, name: String, from: Int): Int {
        var j = from
        while (true) {
            val lt = html.indexOf("</", j)
            if (lt < 0) return -1
            val after = lt + 2 + name.length
            if (html.regionMatches(lt + 2, name, 0, name.length, ignoreCase = true) &&
                (after >= html.length || !html[after].isLetterOrDigit())
            ) {
                return lt
            }
            j = lt + 2
        }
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
