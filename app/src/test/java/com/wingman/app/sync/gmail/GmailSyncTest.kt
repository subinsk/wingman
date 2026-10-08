package com.wingman.app.sync.gmail

import com.wingman.app.data.OfferResult
import com.wingman.app.domain.suggest.Candidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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

    @Test
    fun firstRunReadsTheLast30Days() {
        assertEquals(now.minus(Duration.ofDays(30)).epochSecond, SyncWindow.afterEpochSeconds(null, now))
        assertEquals(now.minus(Duration.ofDays(30)).epochSecond, SyncWindow.afterEpochSeconds(0, now))
    }

    @Test
    fun catchUpFromTheLastSuccessMinusTenMinutes() {
        val last = now.minus(Duration.ofHours(26))
        assertEquals(last.minus(Duration.ofMinutes(10)).epochSecond, SyncWindow.afterEpochSeconds(last.toEpochMilli(), now))
    }

    @Test
    fun neverMoreThan30DaysBack() {
        val last = now.minus(Duration.ofDays(90))
        assertEquals(now.minus(Duration.ofDays(30)).epochSecond, SyncWindow.afterEpochSeconds(last.toEpochMilli(), now))
        // Just inside the floor: the overlap can't push it past.
        val edge = now.minus(Duration.ofDays(30)).plusSeconds(60)
        assertEquals(now.minus(Duration.ofDays(30)).epochSecond, SyncWindow.afterEpochSeconds(edge.toEpochMilli(), now))
    }

    @Test
    fun watermarkInTheFutureStartsOver() {
        val future = now.plus(Duration.ofDays(2))
        assertEquals(now.minus(Duration.ofDays(30)).epochSecond, SyncWindow.afterEpochSeconds(future.toEpochMilli(), now))
    }

    @Test
    fun queryUsesSecondsAndLeavesOutPromotionsAndSocial() {
        assertEquals("after:1789000000 -category:promotions -category:social", SyncWindow.query(1_789_000_000))
    }

    @Test
    fun watermarkMovesOnlyAfterACompleteRun() {
        val started = Instant.parse("2026-10-08T04:30:00Z")
        assertEquals(started.toEpochMilli(), SyncWindow.nextWatermark(started, completed = true, previous = 5L))
        assertEquals(5L, SyncWindow.nextWatermark(started, completed = false, previous = 5L))
        assertNull(SyncWindow.nextWatermark(started, completed = false, previous = null))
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

    private fun message(id: String, from: String, subject: String, body: String, labels: List<String> = listOf("INBOX")) = GmailMessage(
        id = id,
        labelIds = labels,
        snippet = subject,
        internalDate = now.toEpochMilli().toString(),
        payload = MessagePart(
            mimeType = "text/plain",
            headers = listOf(Header("From", from), Header("Subject", subject)),
            body = PartBody(data = Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray())),
        ),
    )

    private class FakeApi(val messages: Map<String, GmailMessage?>, val failing: Set<String> = emptySet()) : GmailApi {
        var query: String? = null
        override suspend fun listMessageIds(query: String, cap: Int): ListedIds {
            this.query = query
            return ListedIds((messages.keys + failing).toList(), capped = false)
        }
        override suspend fun getMessage(id: String): GmailMessage? {
            if (id in failing) throw IOException("HTTP 500")
            return messages[id]
        }
    }

    private class RecordingSink(val result: OfferResult = OfferResult.ADDED) : SuggestionSink {
        val offers = mutableListOf<Triple<String, Candidate, String>>()
        override suspend fun offer(sourceKey: String, candidate: Candidate, text: String, origin: String?, zone: ZoneId): OfferResult {
            offers += Triple(sourceKey, candidate, origin.orEmpty())
            return result
        }
    }

    private val bill = message("m1", "Airtel <ebill@airtel.com>", "Your Airtel bill", "Your Airtel bill of Rs 499 is due on 18-Oct-2026.")
    private val otp = message("m2", "HDFC Bank <alerts@hdfcbank.net>", "OTP for login", "123456 is your OTP.")
    private val chatter = message("m3", "Asha <asha@gmail.com>", "Lunch?", "Shall we meet on Friday?")

    @Test
    fun offersWhatItFindsWithGmailKeys() = runBlocking {
        val api = FakeApi(linkedMapOf("m1" to bill, "m2" to otp, "m3" to chatter, "gone" to null))
        val sink = RecordingSink()
        val outcome = GmailSyncRun(api, sink, clock) { zone }.run(lastSuccessAt = null)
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
        assertEquals(now, outcome.startedAt)
        assertEquals(SyncWindow.query(now.minus(Duration.ofDays(30)).epochSecond), api.query)
    }

    @Test
    fun alreadySeenIsNotCountedAsAdded() = runBlocking {
        val outcome = GmailSyncRun(FakeApi(mapOf("m1" to bill)), RecordingSink(OfferResult.SEEN_BEFORE), clock) { zone }.run(null)
        assertEquals(1, outcome.candidates)
        assertEquals(0, outcome.added)
        assertTrue(outcome.completed)
    }

    @Test
    fun aFailedMessageKeepsTheWatermark() = runBlocking {
        val last = now.minus(Duration.ofDays(1)).toEpochMilli()
        val outcome = GmailSyncRun(FakeApi(mapOf("m1" to bill), failing = setOf("bad")), RecordingSink(), clock) { zone }.run(last)
        assertEquals(1, outcome.errors)
        assertEquals(1, outcome.added)
        assertFalse(outcome.completed)
        assertEquals(last, SyncWindow.nextWatermark(outcome.startedAt, outcome.completed, last))
        assertEquals(Instant.ofEpochMilli(last).minus(SyncWindow.OVERLAP).epochSecond, outcome.afterEpochSeconds)
    }

    @Test
    fun stoppingEarlyIsNotComplete() = runBlocking {
        val outcome = GmailSyncRun(FakeApi(mapOf("m1" to bill, "m3" to chatter)), RecordingSink(), clock) { zone }.run(null) { true }
        assertEquals(0, outcome.read)
        assertFalse(outcome.completed)
    }

    @Test
    fun reconsentStopsTheRun() {
        val api = object : GmailApi {
            override suspend fun listMessageIds(query: String, cap: Int) = ListedIds(listOf("m1"), false)
            override suspend fun getMessage(id: String): GmailMessage? = throw ReconsentNeededException("expired")
        }
        try {
            runBlocking { GmailSyncRun(api, RecordingSink(), clock) { zone }.run(null) }
            fail("expected ReconsentNeededException")
        } catch (e: ReconsentNeededException) {
            // The worker marks "needs sign-in" and posts the notification.
        }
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
