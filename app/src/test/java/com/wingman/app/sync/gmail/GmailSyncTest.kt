package com.wingman.app.sync.gmail

import com.wingman.app.data.OfferResult
import com.wingman.app.domain.suggest.Candidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.URLDecoder
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Base64
import kotlin.random.Random

class SyncWindowTest {

    private val now = Instant.parse("2026-10-08T04:30:00Z")
    private val floor = now.minus(Duration.ofDays(30)).epochSecond

    @Test
    fun firstRunReadsTheLast30Days() {
        assertEquals(floor, SyncWindow.afterEpochSeconds(null, now))
        assertEquals(floor, SyncWindow.afterEpochSeconds(0, now))
    }

    @Test
    fun catchUpFromTheWatermarkMinusTenMinutes() {
        val last = now.minus(Duration.ofHours(26))
        assertEquals(last.minus(Duration.ofMinutes(10)).epochSecond, SyncWindow.afterEpochSeconds(last.toEpochMilli(), now))
    }

    @Test
    fun neverMoreThan30DaysBack() {
        assertEquals(floor, SyncWindow.afterEpochSeconds(now.minus(Duration.ofDays(90)).toEpochMilli(), now))
        val edge = now.minus(Duration.ofDays(30)).plusSeconds(60)
        assertEquals(floor, SyncWindow.afterEpochSeconds(edge.toEpochMilli(), now))
    }

    @Test
    fun gmailServerTimeSlightlyAheadOfThePhoneIsTrusted() {
        // The watermark is Gmail's internalDate; a phone a few minutes slow must not trigger a 30-day rescan.
        val ahead = now.plus(Duration.ofMinutes(7))
        assertEquals(ahead.minus(Duration.ofMinutes(10)).epochSecond, SyncWindow.afterEpochSeconds(ahead.toEpochMilli(), now))
    }

    @Test
    fun aWatermarkFarInTheFutureStartsOver() {
        assertEquals(floor, SyncWindow.afterEpochSeconds(now.plus(Duration.ofDays(2)).toEpochMilli(), now))
    }

    @Test
    fun queries() {
        assertEquals("after:1789000000 -category:promotions -category:social", SyncWindow.query(1_789_000_000))
        assertEquals(
            "after:1789000000 before:1789500001 -category:promotions -category:social",
            SyncWindow.query(1_789_000_000, 1_789_500_001),
        )
    }

    @Test
    fun watermarkIsTheNewestMailSeenAndNeverMovesBack() {
        assertEquals(5_000L, SyncWindow.nextWatermark(null, 5_000L))
        assertEquals(9_000L, SyncWindow.nextWatermark(9_000L, 5_000L))
        assertEquals(9_000L, SyncWindow.nextWatermark(9_000L, null))
        assertNull(SyncWindow.nextWatermark(null, null))
    }

    @Test
    fun aCappedReadLeavesTheOlderPartAsBackfill() {
        val after = floor + 100
        val oldestRead = Instant.ofEpochSecond(floor + 5_000).toEpochMilli() + 400
        assertEquals(Backfill(after, floor + 5_001), SyncWindow.backfillAfterCap(after, oldestRead, now, null, now))
        // An older backfill is merged into one range.
        val existing = Backfill(floor + 10, floor + 50)
        assertEquals(Backfill(floor + 10, floor + 5_001), SyncWindow.backfillAfterCap(after, oldestRead, now, existing, now))
        // Nothing loaded: the whole range is still to do.
        assertEquals(Backfill(after, now.epochSecond + 1), SyncWindow.backfillAfterCap(after, null, now, null, now))
    }

    @Test
    fun backfillShrinksUntilDoneAndRespectsTheFloor() {
        val b = Backfill(floor + 10, floor + 9_000)
        val oldest = Instant.ofEpochSecond(floor + 4_000).toEpochMilli()
        assertEquals(Backfill(floor + 10, floor + 4_001), SyncWindow.backfillAfterRead(b, capped = true, oldestReadMs = oldest, now = now))
        assertNull(SyncWindow.backfillAfterRead(b, capped = false, oldestReadMs = oldest, now = now))
        // Later the floor has moved past part of it, then past all of it.
        assertEquals(Backfill(floor + 3_600, floor + 9_000), SyncWindow.clamp(b, now.plusSeconds(3_600)))
        assertNull(SyncWindow.clamp(b, now.plus(Duration.ofDays(1))))
        assertNull(SyncWindow.clamp(null, now))
    }
}

class GmailClientTest {

    private class FakeTransport(val responses: MutableList<() -> HttpResult>) : HttpTransport {
        val calls = mutableListOf<Pair<String, String?>>() // url, Authorization header
        override fun get(url: String, headers: Map<String, String>): HttpResult {
            calls += url to headers["Authorization"]
            check(responses.isNotEmpty()) { "unexpected call to $url" }
            return responses.removeAt(0)()
        }
    }

    private class FakeTokens(var current: String = "t1") : TokenSource {
        var refreshes = 0
        var reconsentOnRefresh = false
        override suspend fun token() = current
        override suspend fun refresh(stale: String): String {
            refreshes++
            if (reconsentOnRefresh) throw ReconsentNeededException("expired")
            current = "t${refreshes + 1}"
            return current
        }
    }

    private val sleeps = mutableListOf<Long>()

    private fun client(t: FakeTransport, tokens: TokenSource = FakeTokens()) =
        GmailClient(t, tokens, io = Dispatchers.Unconfined, sleep = { sleeps += it }, random = Random(1))

    private fun ok(body: String) = { HttpResult(200, body) }
    private fun status(code: Int, body: String = "", retryAfter: Long? = null) = { HttpResult(code, body, retryAfter) }
    private fun ids(vararg id: String, next: String? = null) =
        """{"messages":[${id.joinToString(",") { """{"id":"$it","threadId":"$it"}""" }}]${next?.let { ""","nextPageToken":"$it"""" } ?: ""}}"""

    private fun query(url: String): Map<String, String> = url.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
        .associate { p -> p.substringBefore('=') to URLDecoder.decode(p.substringAfter('='), "UTF-8") }

    @Test
    fun listBuildsTheQueryAndPages() = runBlocking {
        val t = FakeTransport(mutableListOf(ok(ids("a1", "a2", next = "p2")), ok(ids("a3"))))
        val listed = client(t).listMessageIds(SyncWindow.query(1_789_000_000), cap = 200)
        assertEquals(listOf("a1", "a2", "a3"), listed.ids)
        assertFalse(listed.capped)
        val first = t.calls[0].first
        assertTrue(first.startsWith("https://gmail.googleapis.com/gmail/v1/users/me/messages?"))
        assertTrue("spaces encoded as %20", "%20-category%3Apromotions" in first)
        assertEquals("after:1789000000 -category:promotions -category:social", query(first)["q"])
        assertEquals("50", query(first)["maxResults"])
        assertNull(query(first)["pageToken"])
        assertEquals("p2", query(t.calls[1].first)["pageToken"])
        assertEquals("Bearer t1", t.calls[0].second)
    }

    @Test
    fun listStopsAtTheCap() = runBlocking {
        val page = { n: Int -> ok(ids(*Array(50) { "m${n}x$it" }, next = "next$n")) }
        val t = FakeTransport(mutableListOf(page(1), page(2), page(3), page(4), page(5)))
        val listed = client(t).listMessageIds("q", cap = 120)
        assertEquals(120, listed.ids.size)
        assertTrue(listed.capped)
        assertEquals(3, t.calls.size)
    }

    @Test
    fun listOfNothing() = runBlocking {
        val listed = client(FakeTransport(mutableListOf(ok("""{"resultSizeEstimate":0}""")))).listMessageIds("q", 200)
        assertTrue(listed.ids.isEmpty())
        assertFalse(listed.capped)
    }

    @Test
    fun getUsesFormatFullAndParses() = runBlocking {
        val t = FakeTransport(mutableListOf(ok(javaClass.getResource("/gmail/message_airtel.json")!!.readText())))
        val m = client(t).getMessage("18f3a1b2c3d4e5f6")!!
        assertEquals("18f3a1b2c3d4e5f6", m.id)
        assertEquals("https://gmail.googleapis.com/gmail/v1/users/me/messages/18f3a1b2c3d4e5f6?format=full", t.calls[0].first)
    }

    @Test
    fun getOfAMissingMessageIsNull() = runBlocking {
        assertNull(client(FakeTransport(mutableListOf(status(404, """{"error":{"code":404}}""")))).getMessage("abc"))
        // An id that isn't a Gmail id never reaches the wire.
        assertNull(client(FakeTransport(mutableListOf())).getMessage("../profile"))
    }

    @Test
    fun unauthorizedGetsOneFreshToken() = runBlocking {
        val tokens = FakeTokens()
        val t = FakeTransport(mutableListOf(status(401), ok("""{"emailAddress":"someone@gmail.com"}""")))
        assertEquals("someone@gmail.com", client(t, tokens).profile().emailAddress)
        assertEquals(1, tokens.refreshes)
        assertEquals(listOf("Bearer t1", "Bearer t2"), t.calls.map { it.second })
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun aSecond401MeansSignInAgain() {
        val t = FakeTransport(mutableListOf(status(401), status(401)))
        try {
            runBlocking { client(t).profile() }
            fail("expected ReconsentNeededException")
        } catch (e: ReconsentNeededException) {
            assertEquals(2, t.calls.size)
        }
    }

    @Test
    fun refreshThatNeedsConsentPropagates() {
        val tokens = FakeTokens().apply { reconsentOnRefresh = true }
        try {
            runBlocking { client(FakeTransport(mutableListOf(status(401))), tokens).profile() }
            fail("expected ReconsentNeededException")
        } catch (e: ReconsentNeededException) {
            // The worker turns this into "Gmail needs you to sign in again".
        }
    }

    @Test
    fun rateLimitAndServerErrorsAreRetriedWithBackoff() = runBlocking {
        val rate = javaClass.getResource("/gmail/error_rate_limit.json")!!.readText()
        val t = FakeTransport(mutableListOf(status(429), status(503), status(403, rate), ok("""{"emailAddress":"a@b.c"}""")))
        assertEquals("a@b.c", client(t).profile().emailAddress)
        assertEquals(3, sleeps.size)
        assertTrue("exponential: ${sleeps}", sleeps[0] in 1000..1499 && sleeps[1] in 2000..2499 && sleeps[2] in 4000..4499)
    }

    @Test
    fun retryAfterIsHonouredAndCapped() = runBlocking {
        val t = FakeTransport(mutableListOf(status(429, retryAfter = 7), status(503, retryAfter = 600), ok("""{"emailAddress":"a@b.c"}""")))
        client(t).profile()
        assertEquals(listOf(7_000L, 30_000L), sleeps)
    }

    @Test
    fun retriesRunOut() {
        val t = FakeTransport(MutableList(4) { status(500) })
        try {
            runBlocking { client(t).profile() }
            fail("expected GmailHttpException")
        } catch (e: GmailHttpException) {
            assertEquals(500, e.code)
            assertEquals(4, t.calls.size)
            assertEquals(3, sleeps.size)
        }
    }

    @Test
    fun otherErrorsAreNotRetried() {
        val body = javaClass.getResource("/gmail/error_insufficient.json")!!.readText()
        val t = FakeTransport(mutableListOf(status(403, body)))
        try {
            runBlocking { client(t).profile() }
            fail("expected GmailHttpException")
        } catch (e: GmailHttpException) {
            assertEquals(403, e.code)
            assertEquals("insufficientPermissions", e.reason)
            assertTrue(sleeps.isEmpty())
        }
    }

    @Test
    fun networkErrorsAreRetriedThenThrown() {
        val boom: () -> HttpResult = { throw IOException("timeout") }
        val recovering = FakeTransport(mutableListOf(boom, boom, ok("""{"emailAddress":"a@b.c"}""")))
        assertEquals("a@b.c", runBlocking { client(recovering).profile() }.emailAddress)
        sleeps.clear()
        val dead = FakeTransport(MutableList(4) { boom })
        try {
            runBlocking { client(dead).profile() }
            fail("expected IOException")
        } catch (e: IOException) {
            assertEquals(4, dead.calls.size)
        }
    }
}

class GmailSyncRunTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = Instant.parse("2026-10-08T04:30:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private fun message(
        id: String,
        from: String,
        subject: String,
        body: String,
        at: Instant = now.minusSeconds(3_600),
        labels: List<String> = listOf("INBOX"),
    ) = GmailMessage(
        id = id,
        labelIds = labels,
        snippet = subject,
        internalDate = at.toEpochMilli().toString(),
        payload = MessagePart(
            mimeType = "text/plain",
            headers = listOf(Header("From", from), Header("Subject", subject)),
            body = PartBody(data = Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray())),
        ),
    )

    /** Fake Gmail: answers list queries by `after:`/`before:` (seconds) like Gmail, newest first. */
    private class FakeApi(
        messages: List<GmailMessage>,
        val ids: List<String> = messages.map { it.id },
        val failing: Set<String> = emptySet(),
        val malformed: Set<String> = emptySet(),
    ) : GmailApi {
        val queries = mutableListOf<String>()
        private val byId = messages.associateBy { it.id }
        private fun at(id: String): Long? = byId[id]?.internalDate?.toLong()

        override suspend fun listMessageIds(query: String, cap: Int): ListedIds {
            queries += query
            val after = Regex("after:(\\d+)").find(query)!!.groupValues[1].toLong()
            val before = Regex("before:(\\d+)").find(query)?.groupValues?.get(1)?.toLong()
            val matching = ids.filter { id ->
                val sec = at(id)?.div(1000) ?: return@filter true
                sec > after && (before == null || sec < before)
            }.sortedByDescending { at(it) ?: Long.MAX_VALUE }
            return ListedIds(matching.take(cap), capped = matching.size > cap)
        }

        override suspend fun getMessage(id: String): GmailMessage? {
            if (id in failing) throw IOException("HTTP 500")
            if (id in malformed) throw SerializationException("Unexpected JSON token")
            return byId[id]
        }
    }

    private class RecordingSink(val result: OfferResult = OfferResult.ADDED) : SuggestionSink {
        val offers = mutableListOf<Triple<String, Candidate, String>>()
        override suspend fun offer(sourceKey: String, candidate: Candidate, text: String, origin: String?, zone: ZoneId): OfferResult {
            offers += Triple(sourceKey, candidate, origin.orEmpty())
            return result
        }
    }

    private val bill = message(
        "m1", "Airtel <ebill@airtel.com>", "Your Airtel bill", "Your Airtel bill of Rs 499 is due on 18-Oct-2026.",
        now.minusSeconds(7_200),
    )
    private val otp = message("m2", "HDFC Bank <alerts@hdfcbank.net>", "OTP for login", "123456 is your OTP.")
    private val chatter = message("m3", "Asha <asha@gmail.com>", "Lunch?", "Shall we meet on Friday?", now.minusSeconds(60))

    private fun run(
        api: GmailApi,
        cursor: SyncCursor = SyncCursor(),
        sink: SuggestionSink = RecordingSink(),
        stop: () -> Boolean = { false },
    ) = runBlocking { GmailSyncRun(api, sink, clock) { zone }.run(cursor, stop) }

    @Test
    fun offersWhatItFindsWithGmailKeys() {
        val api = FakeApi(listOf(bill, otp, chatter), ids = listOf("m1", "m2", "m3", "gone"))
        val sink = RecordingSink()
        val outcome = run(api, sink = sink)
        assertEquals(listOf("gmail:m1"), sink.offers.map { it.first })
        assertEquals("Pay Airtel bill", sink.offers.single().second.title)
        assertEquals("Airtel", sink.offers.single().third)
        assertEquals(4, outcome.listed)
        assertEquals(3, outcome.read)
        assertEquals(2, outcome.skipped) // the OTP, and the deleted one
        assertEquals(1, outcome.candidates)
        assertEquals(1, outcome.added)
        assertEquals(0, outcome.errors)
        assertTrue(outcome.completed)
        assertEquals(SyncWindow.query(now.minus(Duration.ofDays(30)).epochSecond), api.queries.single())
    }

    @Test
    fun theWatermarkIsGmailsNewestInternalDateNotThePhoneClock() {
        val outcome = run(FakeApi(listOf(bill, otp, chatter)))
        assertEquals(SyncCursor(watermark = now.minusSeconds(60).toEpochMilli(), backfill = null), outcome.cursor)
        val api = FakeApi(listOf(bill))
        run(api, outcome.cursor)
        assertEquals(SyncWindow.query(now.minusSeconds(60).minus(SyncWindow.OVERLAP).epochSecond), api.queries.first())
    }

    @Test
    fun nothingNewKeepsTheWatermark() {
        val cursor = SyncCursor(watermark = now.toEpochMilli())
        assertEquals(cursor, run(FakeApi(emptyList()), cursor).cursor)
    }

    @Test
    fun alreadySeenIsNotCountedAsAdded() {
        val outcome = run(FakeApi(listOf(bill)), sink = RecordingSink(OfferResult.SEEN_BEFORE))
        assertEquals(1, outcome.candidates)
        assertEquals(0, outcome.added)
        assertTrue(outcome.completed)
    }

    @Test
    fun aFailedMessageKeepsTheCursor() {
        val cursor = SyncCursor(watermark = now.minus(Duration.ofDays(1)).toEpochMilli())
        val outcome = run(FakeApi(listOf(bill), ids = listOf("m1", "bad"), failing = setOf("bad")), cursor)
        assertEquals(1, outcome.errors)
        assertEquals(1, outcome.added)
        assertFalse(outcome.completed)
        assertFalse(outcome.aborted)
        assertEquals(cursor, outcome.cursor)
    }

    @Test
    fun aMalformedMessageIsSkippedAndTheRunCompletes() {
        val outcome = run(FakeApi(listOf(bill, chatter), ids = listOf("m3", "junk", "m1"), malformed = setOf("junk")))
        assertEquals(1, outcome.malformed)
        assertEquals(0, outcome.errors)
        assertEquals(1, outcome.added)
        assertTrue(outcome.completed)
        assertEquals(now.minusSeconds(60).toEpochMilli(), outcome.cursor.watermark)
    }

    @Test
    fun threeFailuresInARowAbortTheRun() {
        // Newest first: m3, f1…f4, m1.
        val failing = (1..4).map { message("f$it", "x@y.in", "x", "x", now.minusSeconds(100L * it)) }
        val outcome = run(FakeApi(listOf(bill, chatter) + failing, failing = setOf("f1", "f2", "f3", "f4")))
        assertTrue(outcome.aborted)
        assertFalse(outcome.completed)
        assertEquals(3, outcome.errors) // f4 and m1 were never tried
        assertEquals(1, outcome.read)
        assertEquals(SyncCursor(), outcome.cursor)
    }

    @Test
    fun failuresBetweenSuccessesDoNotAbort() {
        // Newest first: m3, f1, f2, m1, f3.
        val failing = listOf(100L, 200L, 9_000L).mapIndexed { i, s -> message("f${i + 1}", "x@y.in", "x", "x", now.minusSeconds(s)) }
        val outcome = run(FakeApi(listOf(bill, chatter) + failing, failing = setOf("f1", "f2", "f3")))
        assertFalse(outcome.aborted)
        assertEquals(3, outcome.errors)
        assertEquals(2, outcome.read)
    }

    @Test
    fun stoppingEarlyIsNotComplete() {
        val outcome = run(FakeApi(listOf(bill, chatter)), stop = { true })
        assertEquals(0, outcome.read)
        assertFalse(outcome.completed)
        assertEquals(SyncCursor(), outcome.cursor)
    }

    @Test
    fun reconsentStopsTheRun() {
        val api = object : GmailApi {
            override suspend fun listMessageIds(query: String, cap: Int) = ListedIds(listOf("m1"), false)
            override suspend fun getMessage(id: String): GmailMessage? = throw ReconsentNeededException("expired")
        }
        try {
            run(api)
            fail("expected ReconsentNeededException")
        } catch (e: ReconsentNeededException) {
            // The worker marks "needs sign-in" and posts the notification.
        }
    }

    @Test
    fun mailBeyondTheCapIsBackfilledOnLaterRuns() {
        // 450 chatty emails, one an hour, and the bill as the very oldest (as after a long re-consent gap).
        val many = (1..450).map { i -> message("c$i", "Asha <asha@gmail.com>", "Hi $i", "Just saying hi.", now.minusSeconds(3_600L * i)) }
        val oldBill = message(
            "bill", "Airtel <ebill@airtel.com>", "Your Airtel bill", "Your Airtel bill of Rs 499 is due on 18-Oct-2026.",
            now.minusSeconds(3_600L * 451),
        )
        val api = FakeApi(many + oldBill)
        val sink = RecordingSink()

        val first = run(api, sink = sink)
        assertTrue(first.capped)
        assertEquals(200, first.read)
        assertTrue(first.backfillLeft)
        assertEquals(now.minusSeconds(3_600).toEpochMilli(), first.cursor.watermark)
        assertTrue(sink.offers.isEmpty())

        // Nothing new: the whole budget goes to the backfill.
        val second = run(api, first.cursor, sink)
        assertEquals(200, second.read)
        assertTrue(second.backfillLeft)
        assertEquals(first.cursor.watermark, second.cursor.watermark)

        val third = run(api, second.cursor, sink)
        assertFalse(third.backfillLeft)
        assertNull(third.cursor.backfill)
        assertEquals(listOf("gmail:bill"), sink.offers.map { it.first })

        // Every email read once, apart from the one-second boundary overlaps and the new-mail overlap.
        val read = first.read + second.read + third.read
        assertTrue("read $read", read in 451..456)
    }

    @Test
    fun newMailIsReadBeforeTheBackfill() {
        val newer = message(
            "new", "Airtel <ebill@airtel.com>", "Your Airtel bill", "Your Airtel bill of Rs 799 is due on 19-Oct-2026.",
            now.minusSeconds(30),
        )
        val older = message("old", "Asha <asha@gmail.com>", "Hi", "Hello", now.minus(Duration.ofDays(5)))
        val cursor = SyncCursor(
            watermark = now.minusSeconds(3_600).toEpochMilli(),
            backfill = Backfill(now.minus(Duration.ofDays(10)).epochSecond, now.minus(Duration.ofDays(2)).epochSecond),
        )
        val api = FakeApi(listOf(newer, older))
        val outcome = run(api, cursor)
        assertEquals(2, api.queries.size)
        assertFalse(api.queries[0].contains("before:"))
        assertTrue(api.queries[1].contains("before:"))
        assertEquals(2, outcome.read)
        assertEquals(now.minusSeconds(30).toEpochMilli(), outcome.cursor.watermark)
        assertNull(outcome.cursor.backfill)
    }
}

class GmailStateTest {

    private val signedIn = GmailSnapshot(email = "someone@gmail.com", lastSyncAt = 1_000L)

    @Test
    fun states() {
        assertEquals(GmailState.SignedOut, GmailSyncController.stateOf(GmailSnapshot(), null, false, playServices = true))
        assertTrue(GmailSyncController.stateOf(GmailSnapshot(notConfigured = true), null, false, true) is GmailState.NotConfigured)
        assertTrue(GmailSyncController.stateOf(signedIn, null, false, playServices = false) is GmailState.NotConfigured)
        assertEquals(
            GmailState.SignedIn("someone@gmail.com", enabled = true, lastSync = 1_000L, lastResult = null, syncing = true),
            GmailSyncController.stateOf(signedIn, null, true, true),
        )
        assertEquals(
            GmailState.SignedIn("someone@gmail.com", enabled = false, lastSync = null, lastResult = null, syncing = false),
            GmailSyncController.stateOf(signedIn.copy(enabled = false, lastSyncAt = 0), null, false, true),
        )
        assertEquals(GmailState.NeedsReconsent("someone@gmail.com"), GmailSyncController.stateOf(signedIn.copy(needsReconsent = true), null, false, true))
        // A sign-in in progress (or its error) wins over what's stored.
        assertEquals(GmailState.SigningIn, GmailSyncController.stateOf(signedIn.copy(needsReconsent = true), GmailState.SigningIn, false, true))
        assertEquals(GmailState.Error("x"), GmailSyncController.stateOf(GmailSnapshot(), GmailState.Error("x"), false, true))
        // Signed in but the build later stopped matching: the account still shows; the run records the failure.
        assertTrue(GmailSyncController.stateOf(signedIn.copy(notConfigured = true), null, false, true) is GmailState.SignedIn)
    }

    @Test
    fun authStatusCodes() {
        assertEquals(AuthFailure.NOT_CONFIGURED, authFailureFor(10))
        assertEquals(AuthFailure.CANCELLED, authFailureFor(16))
        assertEquals(AuthFailure.CANCELLED, authFailureFor(12501))
        assertEquals(AuthFailure.NETWORK, authFailureFor(7))
        assertEquals(AuthFailure.NETWORK, authFailureFor(15))
        assertEquals(AuthFailure.PLAY_SERVICES, authFailureFor(17))
        assertEquals(AuthFailure.OTHER, authFailureFor(13))
    }
}
