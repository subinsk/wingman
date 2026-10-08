package com.wingman.app.sync.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Base64

class GmailParsingTest {

    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/gmail/$name")) { "missing fixture $name" }.readText()

    private fun b64url(s: String, padded: Boolean = false): String {
        val e = Base64.getUrlEncoder()
        return (if (padded) e else e.withoutPadding()).encodeToString(s.toByteArray())
    }

    // ---- JSON ---------------------------------------------------------------------------------------------------

    @Test
    fun listPageWithNextToken() {
        val page = GmailJson.list(fixture("list_page1.json"))
        assertEquals(listOf("18f3a1b2c3d4e5f6", "18f3a1b2c3d4e5f7"), page.messages.map { it.id })
        assertEquals("08123456789012345678", page.nextPageToken)
        assertEquals(3L, page.resultSizeEstimate)
    }

    @Test
    fun emptyListHasNoMessagesKey() {
        val page = GmailJson.list(fixture("list_empty.json"))
        assertTrue(page.messages.isEmpty())
        assertNull(page.nextPageToken)
    }

    @Test
    fun fullMessageFields() {
        val m = GmailJson.message(fixture("message_airtel.json"))
        assertEquals("18f3a1b2c3d4e5f6", m.id)
        assertEquals(listOf("UNREAD", "CATEGORY_UPDATES", "INBOX"), m.labelIds)
        assertEquals("1791433800000", m.internalDate)
        val payload = m.payload!!
        assertEquals("multipart/mixed", payload.mimeType)
        assertEquals(2, payload.parts.size)
        assertEquals("ANGjdJ8abc", payload.parts[1].body?.attachmentId)
        assertEquals(listOf("text/plain", "text/html"), payload.parts[0].parts.map { it.mimeType })
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val m = GmailJson.message("""{"id":"abc","historyId":"9","classificationLabelValues":[{"x":1}],"payload":{"mimeType":"text/plain","partId":"","newField":true}}""")
        assertEquals("abc", m.id)
        assertEquals("text/plain", m.payload?.mimeType)
        assertTrue(m.labelIds.isEmpty())
    }

    @Test
    fun profileAndErrorReasons() {
        assertEquals("someone@gmail.com", GmailJson.profile(fixture("profile.json")).emailAddress)
        assertEquals("userRateLimitExceeded", GmailJson.errorReason(fixture("error_rate_limit.json")))
        assertEquals("insufficientPermissions", GmailJson.errorReason(fixture("error_insufficient.json")))
        assertNull(GmailJson.errorReason("<html>Bad gateway</html>"))
        assertEquals("UNAUTHENTICATED", GmailJson.errorReason("""{"error":{"code":401,"status":"UNAUTHENTICATED"}}"""))
    }

    // ---- base64url ----------------------------------------------------------------------------------------------

    @Test
    fun base64UrlWithAndWithoutPadding() {
        val text = "Due Date: 18-Oct ₹1,180 ??>>"
        assertEquals(text, String(Base64Url.decode(b64url(text))!!))
        assertEquals(text, String(Base64Url.decode(b64url(text, padded = true))!!))
    }

    @Test
    fun base64UrlUsesUrlAlphabetButToleratesStandardAndLineBreaks() {
        // "??>>" encodes to "Pz8-Pg" in base64url and "Pz8+Pg" in standard base64.
        assertEquals("??>", String(Base64Url.decode("Pz8-")!!))
        assertEquals("??>", String(Base64Url.decode("Pz8+")!!))
        assertEquals("??>??>", String(Base64Url.decode("Pz8-\r\nPz8-")!!))
        assertNull(Base64Url.decode("not base64 at all!"))
    }

    // ---- MIME ---------------------------------------------------------------------------------------------------

    @Test
    fun multipartPrefersPlainTextAndSkipsAttachment() {
        val email = EmailParser.parse(GmailJson.message(fixture("message_airtel.json")))
        assertEquals("Your Airtel Postpaid bill for October 2026", email.subject)
        assertEquals("Airtel <ebill@airtel.com>", email.from)
        assertEquals(Instant.ofEpochMilli(1791433800000), email.receivedAt)
        assertTrue(email.body.startsWith("Dear Customer,\nYour Airtel Postpaid bill"))
        assertTrue("Due Date: 18-Oct-2026" in email.body)
        assertFalse("<" in email.body)
        assertTrue(email.isMailingList)
        assertTrue("INBOX" in email.labels)
        // Snippet entities are decoded.
        assertTrue(email.snippet.endsWith("Pay now & get 5% cashback"))
    }

    @Test
    fun htmlOnlyMessageIsStrippedToText() {
        val email = EmailParser.parse(GmailJson.message(fixture("message_html_only.json")))
        assertEquals(
            "Dear Consumer,\nYour electricity bill for Account ID 1234567890 has been generated.\n" +
                "Bill Amount Due Date\nRs. 1,240.00 20/10/2026\n" +
                "Please pay on or before the due date to avoid disconnection.\nRegards,\nBESCOM",
            email.body,
        )
        assertFalse(email.isMailingList)
    }

    @Test
    fun declaredCharsetIsUsed() {
        val email = EmailParser.parse(GmailJson.message(fixture("message_latin1.json")))
        assertEquals("Café bill due on 12 Nov 2026.", email.body)
        assertEquals("Café bill", email.snippet)
        // No internalDate: the Date header.
        assertEquals(Instant.parse("2026-10-05T09:30:00Z"), email.receivedAt)
    }

    @Test
    fun shortPlainStubLosesToHtml() {
        val root = MessagePart(
            mimeType = "multipart/alternative",
            parts = listOf(
                MessagePart(mimeType = "text/plain", body = PartBody(data = b64url("View this email in your browser."))),
                MessagePart(mimeType = "text/html", body = PartBody(data = b64url("<p>Your premium of Rs 12,000 is due on 28/10/2026.</p><p>Policy 123456789, LIC</p>"))),
            ),
        )
        assertEquals("Your premium of Rs 12,000 is due on 28/10/2026.\nPolicy 123456789, LIC", EmailParser.bodyText(root))
    }

    @Test
    fun shortPlainIsKeptWhenThereIsNoHtml() {
        val root = MessagePart(mimeType = "text/plain", body = PartBody(data = b64url("Rent due Friday")))
        assertEquals("Rent due Friday", EmailParser.bodyText(root))
    }

    @Test
    fun attachmentsAndForwardedMessagesAreNotTheBody() {
        val root = MessagePart(
            mimeType = "multipart/mixed",
            parts = listOf(
                MessagePart(
                    mimeType = "text/plain",
                    headers = listOf(Header("Content-Disposition", "attachment; filename=notes.txt")),
                    body = PartBody(data = b64url("attached notes: bill due 1 Nov")),
                ),
                MessagePart(
                    mimeType = "message/rfc822",
                    parts = listOf(MessagePart(mimeType = "text/plain", body = PartBody(data = b64url("forwarded: pay by 2 Nov")))),
                ),
                MessagePart(mimeType = "text/plain", filename = "a.txt", body = PartBody(data = b64url("named file"))),
                MessagePart(mimeType = "text/plain", body = PartBody(attachmentId = "big")),
            ),
        )
        assertEquals("", EmailParser.bodyText(root))
    }

    @Test
    fun nestedRelatedAlternativeFindsDeepPlainPart() {
        val text = "Your Jio plan expires on 20-Oct-2026. Recharge now to keep your number active and running."
        val root = MessagePart(
            mimeType = "multipart/mixed",
            parts = listOf(
                MessagePart(
                    mimeType = "multipart/related",
                    parts = listOf(
                        MessagePart(
                            mimeType = "multipart/alternative",
                            parts = listOf(MessagePart(mimeType = "text/plain", body = PartBody(data = b64url(text)))),
                        ),
                        MessagePart(mimeType = "image/png", filename = "logo.png", body = PartBody(attachmentId = "x")),
                    ),
                ),
            ),
        )
        assertEquals(text, EmailParser.bodyText(root))
    }

    @Test
    fun dateHeaderVariants() {
        assertEquals(Instant.parse("2026-10-08T04:30:00Z"), EmailParser.parseDate("Thu, 8 Oct 2026 10:00:00 +0530 (IST)"))
        assertEquals(Instant.parse("2026-10-08T04:30:00Z"), EmailParser.parseDate("Thu,  08 Oct 2026 04:30:00 GMT"))
        assertNull(EmailParser.parseDate("yesterday"))
    }

    @Test
    fun missingPayloadGivesEmptyEmail() {
        val email = EmailParser.parse(GmailMessage(id = "x", snippet = "hi"))
        assertEquals("", email.subject)
        assertEquals("", email.body)
        assertEquals(Instant.EPOCH, email.receivedAt)
    }

    // ---- HTML to text -------------------------------------------------------------------------------------------

    @Test
    fun htmlBlocksRowsAndCells() {
        val html = """
            <html><head><title>Statement</title><style>.a{color:red}</style></head><body>
            <!-- tracking comment with Due Date 01 Jan 2020 -->
            <h1>Your statement</h1><div>Total Amount Due:&nbsp;<b>&#x20B9;12,345.00</b></div>
            <table><tr><td>Minimum Due</td><td>Rs.&nbsp;620</td></tr><tr><td>Payment Due Date</td><td>05 Nov 2026</td></tr></table>
            <ul><li>Pay&nbsp;online</li><li>Auto-debit</li></ul>Line one<br>Line two<br/>Line&#160;three
            <script type="text/javascript">var due = "1 Jan";</script>
            </body></html>
        """.trimIndent()
        assertEquals(
            "Your statement\nTotal Amount Due: ₹12,345.00\nMinimum Due Rs. 620\nPayment Due Date 05 Nov 2026\n" +
                "Pay online\nAuto-debit\nLine one\nLine two\nLine three",
            HtmlText.toText(html),
        )
    }

    @Test
    fun entities() {
        assertEquals("Tom & Jerry's \"bill\" <due> – ₹ © …", HtmlText.decodeEntities("Tom &amp; Jerry&#39;s &quot;bill&quot; &lt;due&gt; &#8211; &#8377; &copy; &hellip;").replace("...", "…"))
        assertEquals("&unknown; stays", HtmlText.decodeEntities("&unknown; stays"))
        assertEquals("&#0; stays", HtmlText.decodeEntities("&#0; stays"))
        // Escaped markup stays text: entities are decoded after tags are removed.
        assertEquals("<b>not bold</b>", HtmlText.toText("&lt;b&gt;not bold&lt;/b&gt;"))
    }

    // ---- Hostile input: everything must stay linear --------------------------------------------------------------

    private fun fast(name: String, html: String, limitMs: Long = 1_000) {
        HtmlText.toText("<p>warm-up</p>") // JIT and class loading out of the timing
        val start = System.nanoTime()
        HtmlText.stripTags(html)
        HtmlText.toText(html)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("$name took $ms ms", ms < limitMs)
    }

    private val mb = 1_048_576

    @Test
    fun pathologicalHtmlFinishesQuickly() {
        fast("unclosed comments", "<!--".repeat(mb / 4))
        fast("lone openers", "<".repeat(mb))
        fast("openers then one close", "<".repeat(mb - 1) + ">")
        fast("tags that never close", "<a".repeat(mb / 2))
        fast("tag starts then one close", "<a".repeat(mb / 2) + ">")
        fast("unclosed scripts", "<script>".repeat(mb / 8))
        fast("near-miss closers", "<style>" + "</styl".repeat(mb / 6))
        fast("comment openers inside a comment", "<!--" + "<!--".repeat(mb / 4) + "-->")
        fast("many tiny tags", "<b>x</b>".repeat(mb / 8))
        fast("entity soup", "&#".repeat(mb / 2) + "&amp".repeat(mb / 8))
        fast("one huge line of spaces", "  ".repeat(mb / 2))
    }

    @Test
    fun aHugeHtmlPartIsCappedAndAGoodPlainPartWins() {
        val plain = "Your Airtel bill of Rs 499 is due on 18-Oct-2026. Pay on time to avoid a late fee, please."
        val hostile = b64url("<!--".repeat(1_000_000))
        val root = MessagePart(
            mimeType = "multipart/alternative",
            parts = listOf(
                MessagePart(mimeType = "text/plain", body = PartBody(data = b64url(plain))),
                MessagePart(mimeType = "text/html", body = PartBody(data = hostile)),
            ),
        )
        val start = System.nanoTime()
        assertEquals(plain, EmailParser.bodyText(root))
        // HTML only: still bounded, and an unclosed comment hides the rest.
        assertEquals("", EmailParser.bodyText(MessagePart(mimeType = "text/html", body = PartBody(data = hostile))))
        assertTrue((System.nanoTime() - start) / 1_000_000 < 1_000)
    }

    @Test
    fun onlyTheFirst256KbOfHtmlIsRead() {
        val html = "<p>Due Date 18 Oct 2026</p>" + "<p>filler</p>".repeat(30_000) + "<p>END MARKER</p>"
        val text = HtmlText.toText(html)
        assertTrue(text.startsWith("Due Date 18 Oct 2026"))
        assertFalse("END MARKER" in text)
    }

    @Test
    fun scannerEdgeCases() {
        assertEquals("a < b and c > d", HtmlText.toText("a < b and c > d"))
        assertEquals("x", HtmlText.toText("x<!-- never closed <p>secret</p>"))
        assertEquals("x", HtmlText.toText("x<script>var y = '<p>hidden</p>'"))
        assertEquals("before after", HtmlText.toText("before<SCRIPT type=x>alert(1)</Script >after"))
        assertEquals("svg", HtmlText.toText("svg<svg><title>t</title><path/></svg>"))
        assertEquals("keep <a href", HtmlText.toText("keep <a href"))
        // A self-closing <script/> has no content to drop.
        assertEquals("self-closed\nok", HtmlText.toText("self-closed<script src=x /><p>ok</p>"))
        // "</scripts>" isn't "</script>".
        assertEquals("a", HtmlText.toText("a<script>x</scripts>y"))
    }

    @Test
    fun cutShortBase64StillDecodes() {
        // A truncated part can end on a lone sixth of a byte; it's dropped rather than failing the whole part.
        assertEquals("??>", String(Base64Url.decode("Pz8-P")!!))
    }

    @Test
    fun invisibleCharactersAndSpacesAreTidied() {
        assertEquals("Due Date 18 Oct", HtmlText.tidyLines("  Due​ Date   18\tOct \r\n\r\n   \n"))
    }
}
