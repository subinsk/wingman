package com.wingman.app.sync.gmail

import java.nio.charset.Charset
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

// A Gmail `format=full` message to a plain [Email]: headers, the received time, and the body as text (the
// text/plain part, else the text/html part stripped to text). Plain Kotlin, unit tested.

/** What extraction needs from one message. No attachments, no raw HTML. */
data class Email(
    val id: String,
    val subject: String,
    /** The From header as Gmail gives it ("Airtel <ebill@airtel.com>"). */
    val from: String,
    val receivedAt: Instant,
    /** Gmail's preview, entities decoded. */
    val snippet: String,
    /** Body text, at most [EmailParser.MAX_BODY] characters. */
    val body: String,
    val labels: Set<String>,
    /** List-Unsubscribe or List-Id is set: a mailing list or newsletter (bills often have it too). */
    val isMailingList: Boolean,
)

object Base64Url {
    /**
     * Gmail's body data: base64url, padding optional. Tolerates standard-alphabet characters and line breaks too.
     * Null if it isn't base64 at all.
     */
    fun decode(data: String): ByteArray? {
        val cleaned = data.filterNot { it.isWhitespace() }.replace('+', '-').replace('/', '_').trimEnd('=')
        return try {
            Base64.getUrlDecoder().decode(cleaned)
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}

object EmailParser {
    const val MAX_BODY = 32_000

    /** A plain part shorter than this ("View this email in a browser") loses to the HTML part. */
    private const val MIN_USEFUL_PLAIN = 80

    private val CHARSET = Regex("""charset\s*=\s*"?([A-Za-z0-9._:\-]+)"?""", RegexOption.IGNORE_CASE)
    private val DATE_COMMENT = Regex("""\s*\([^)]*\)\s*$""")
    private val DATE_SPACES = Regex("""\s+""")

    fun parse(message: GmailMessage): Email {
        val payload = message.payload
        val headers = payload?.headers.orEmpty()
        val received = message.internalDate?.toLongOrNull()?.let(Instant::ofEpochMilli)
            ?: header(headers, "Date")?.let(::parseDate)
            ?: Instant.EPOCH
        return Email(
            id = message.id,
            subject = HtmlText.decodeEntities(header(headers, "Subject").orEmpty()).trim(),
            from = header(headers, "From").orEmpty().trim(),
            receivedAt = received,
            snippet = HtmlText.decodeEntities(message.snippet).trim(),
            body = payload?.let(::bodyText).orEmpty().take(MAX_BODY),
            labels = message.labelIds.toSet(),
            isMailingList = header(headers, "List-Unsubscribe") != null || header(headers, "List-Id") != null,
        )
    }

    /** The first header named [name] (case-insensitive), or null. */
    fun header(headers: List<Header>, name: String): String? =
        headers.firstOrNull { it.name.equals(name, ignoreCase = true) }?.value

    /** The body as text: the first text/plain part with real content, else the first text/html part as text. */
    fun bodyText(root: MessagePart): String {
        val plain = firstPart(root, "text/plain")?.let(::decodePart)?.let(HtmlText::tidyLines)
        val html = firstPart(root, "text/html")?.let(::decodePart)?.let(HtmlText::toText)
        return when {
            plain != null && (plain.length >= MIN_USEFUL_PLAIN || html.isNullOrBlank()) -> plain
            !html.isNullOrBlank() -> html
            else -> plain.orEmpty()
        }
    }

    /** Depth-first, skipping attachments, parts without inline data, and forwarded messages' insides. */
    fun firstPart(part: MessagePart, mimeType: String): MessagePart? {
        if (isAttachment(part)) return null
        val type = part.mimeType.lowercase(Locale.ROOT)
        if (type == mimeType && !part.body?.data.isNullOrEmpty()) return part
        if (type == "message/rfc822") return null
        for (child in part.parts) firstPart(child, mimeType)?.let { return it }
        return null
    }

    private fun isAttachment(part: MessagePart): Boolean {
        if (part.filename.isNotBlank()) return true
        val disposition = header(part.headers, "Content-Disposition")?.lowercase(Locale.ROOT).orEmpty()
        return disposition.startsWith("attachment")
    }

    /** The part's bytes in its declared charset (UTF-8 when missing or unknown). */
    fun decodePart(part: MessagePart): String? {
        val bytes = part.body?.data?.let(Base64Url::decode) ?: return null
        return String(bytes, charsetOf(part))
    }

    private fun charsetOf(part: MessagePart): Charset {
        val name = header(part.headers, "Content-Type")?.let { CHARSET.find(it)?.groupValues?.get(1) }
            ?: return Charsets.UTF_8
        return try {
            Charset.forName(name)
        } catch (e: Exception) {
            Charsets.UTF_8
        }
    }

    /** RFC 5322 dates ("Thu, 8 Oct 2026 10:00:00 +0530 (IST)"), for messages without internalDate. */
    fun parseDate(value: String): Instant? {
        val cleaned = DATE_SPACES.replace(DATE_COMMENT.replace(value.trim(), ""), " ")
        return try {
            ZonedDateTime.parse(cleaned, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
        } catch (e: Exception) {
            null
        }
    }
}
