package com.wingman.app.share

import com.wingman.app.ai.MAX_INPUT_CHARS

// Plain Kotlin, no Android imports: unit tested.

/**
 * Text shared into Wingman from another app (the share sheet), cleaned up for Chat. The UI sends [message] as an
 * ordinary chat message, so the parser and the confirmation cards treat it like typed text.
 */
data class SharedMessage(val message: String)

/**
 * What another app shared, as one Chat message, or null when there's nothing usable.
 * - [subject] (an email subject, a page title) goes in front of [text] unless the text already contains it:
 *   "Electricity bill due 12 Oct: Your bill of ₹1,240 …".
 * - Control characters go (line breaks and tabs become spaces), and so do invisible format characters (bidi
 *   overrides, zero-width spaces), apart from the zero-width joiner inside emoji. Whitespace collapses to single
 *   spaces.
 * - Capped at [maxChars] (Chat's input limit), cut at a word boundary near the end when there is one, with "…".
 */
fun sharedMessage(text: CharSequence?, subject: CharSequence?, maxChars: Int = MAX_INPUT_CHARS): SharedMessage? {
    val body = clean(text?.toString().orEmpty())
    val title = clean(subject?.toString().orEmpty())
    val joined = when {
        body.isEmpty() -> title
        title.isEmpty() || body.contains(title, ignoreCase = true) -> body
        else -> "$title: $body"
    }
    if (joined.isEmpty()) return null
    return SharedMessage(cap(joined, maxChars))
}

private fun clean(raw: String): String {
    val out = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        val cp = raw.codePointAt(i)
        i += Character.charCount(cp)
        when {
            Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> out.append(' ')
            cp == ZERO_WIDTH_JOINER -> out.appendCodePoint(cp)
            Character.getType(cp).toByte() in DROPPED_TYPES -> Unit
            else -> out.appendCodePoint(cp)
        }
    }
    return out.toString().replace(WHITESPACE, " ").trim()
}

private fun cap(text: String, maxChars: Int): String {
    if (text.length <= maxChars) return text
    var cut = text.substring(0, maxChars - 1)
    // Don't leave half a surrogate pair at the end.
    if (cut.isNotEmpty() && Character.isHighSurrogate(cut.last())) cut = cut.dropLast(1)
    val space = cut.lastIndexOf(' ')
    if (space >= maxChars * 3 / 4) cut = cut.substring(0, space)
    return cut.trimEnd() + "…"
}

private const val ZERO_WIDTH_JOINER = 0x200D
private val WHITESPACE = Regex(" {2,}")

/** Control (Cc), format (Cf), unassigned, private-use and lone-surrogate characters. */
private val DROPPED_TYPES = setOf(
    Character.CONTROL,
    Character.FORMAT,
    Character.UNASSIGNED,
    Character.PRIVATE_USE,
    Character.SURROGATE,
)
