package com.wingman.app.sync.gmail

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URLEncoder
import kotlin.random.Random

/** One HTTP response. [retryAfterSeconds] is the Retry-After header, when it's a number. */
data class HttpResult(val code: Int, val body: String, val retryAfterSeconds: Long? = null)

/** The wire. Blocking; [GmailClient] calls it on the IO dispatcher. Swapped for a fake in tests. */
fun interface HttpTransport {
    @Throws(IOException::class)
    fun get(url: String, headers: Map<String, String>): HttpResult
}

/**
 * The only code in the app that opens a connection. Every URL goes through [NetworkPolicy] first; redirects are
 * not followed (a redirect could leave the allowlist); timeouts are 10 s to connect and 20 s per read.
 */
class UrlConnectionTransport : HttpTransport {
    override fun get(url: String, headers: Map<String, String>): HttpResult {
        val target = NetworkPolicy.requireAllowed(url)
        val conn = target.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { readCapped(it) }.orEmpty()
            val retryAfter = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
            return HttpResult(code, body, retryAfter)
        } finally {
            conn.disconnect()
        }
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_RESPONSE_BYTES) throw ResponseTooLargeException()
        }
        return out.toString(Charsets.UTF_8.name())
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 20_000

        /** A message bigger than this (inline images) is skipped rather than held in memory. */
        const val MAX_RESPONSE_BYTES = 6 * 1024 * 1024
    }
}

/**
 * Access tokens for the client. [token] gives the current one; [refresh] is called once after a 401 with the token
 * that was refused (clear it, authorize again). Either throws [ReconsentNeededException] when the user has to sign
 * in again.
 */
interface TokenSource {
    suspend fun token(): String
    suspend fun refresh(stale: String): String
}

/** What sync needs from Gmail (so the sync loop can be tested without HTTP). */
interface GmailApi {
    /** Message ids matching [query], newest first, at most [cap]. */
    suspend fun listMessageIds(query: String, cap: Int): ListedIds

    /** The full message, or null if it's gone (deleted between list and get) or too big to read. */
    suspend fun getMessage(id: String): GmailMessage?
}

data class ListedIds(val ids: List<String>, val capped: Boolean)

/** The user has to sign in again (consent expired or revoked, or a 401 survived a fresh token). */
class ReconsentNeededException(message: String) : Exception(message)

/** Gmail answered with an error that retrying didn't fix. [reason] is Google's error reason, if any. */
class GmailHttpException(val code: Int, val reason: String?) : IOException("Gmail HTTP $code${reason?.let { " ($it)" } ?: ""}")

class ResponseTooLargeException : IOException("Response too large")

/**
 * Gmail REST (read-only) over [HttpTransport]: `users.messages.list` (paged, [PAGE_SIZE] per page), `users.messages.get`
 * with `format=full`, `users.getProfile`. Retries 429, 5xx and rate-limit 403s with exponential backoff (honouring
 * Retry-After up to [MAX_RETRY_AFTER_S]), and network errors the same way; a 401 gets one fresh token.
 */
class GmailClient(
    private val transport: HttpTransport,
    private val tokens: TokenSource,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val random: Random = Random.Default,
) : GmailApi {

    override suspend fun listMessageIds(query: String, cap: Int): ListedIds {
        val ids = LinkedHashSet<String>()
        var pageToken: String? = null
        do {
            val params = buildList {
                add("q" to query)
                add("maxResults" to PAGE_SIZE.toString())
                pageToken?.let { add("pageToken" to it) }
            }
            val page = GmailJson.list(call("$BASE/messages", params))
            page.messages.forEach { ids += it.id }
            pageToken = page.nextPageToken?.takeIf { it.isNotEmpty() }
        } while (pageToken != null && ids.size < cap)
        return ListedIds(ids.take(cap), capped = ids.size > cap || pageToken != null)
    }

    override suspend fun getMessage(id: String): GmailMessage? {
        if (!ID.matches(id)) return null
        return try {
            GmailJson.message(call("$BASE/messages/$id", listOf("format" to "full")))
        } catch (e: GmailHttpException) {
            if (e.code == 404) null else throw e
        } catch (e: ResponseTooLargeException) {
            null
        }
    }

    suspend fun profile(): GmailProfile = GmailJson.profile(call("$BASE/profile", emptyList()))

    private suspend fun call(base: String, params: List<Pair<String, String>>): String {
        val url = if (params.isEmpty()) base else base + "?" + params.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
        var token = tokens.token()
        var refreshed = false
        var attempt = 0
        while (true) {
            val result = try {
                withContext(io) { transport.get(url, mapOf("Authorization" to "Bearer $token", "Accept" to "application/json")) }
            } catch (e: ResponseTooLargeException) {
                throw e
            } catch (e: IOException) {
                if (attempt >= MAX_RETRIES) throw e
                sleep(backoffMs(attempt++))
                continue
            }
            when {
                result.code in 200..299 -> return result.body
                result.code == 401 && !refreshed -> {
                    token = tokens.refresh(token)
                    refreshed = true
                }
                result.code == 401 -> throw ReconsentNeededException("Gmail refused a fresh token")
                isRetryable(result) && attempt < MAX_RETRIES -> {
                    val wait = result.retryAfterSeconds?.coerceIn(0, MAX_RETRY_AFTER_S)?.times(1000) ?: backoffMs(attempt)
                    attempt++
                    sleep(wait)
                }
                else -> throw GmailHttpException(result.code, GmailJson.errorReason(result.body))
            }
        }
    }

    private fun isRetryable(r: HttpResult): Boolean = when (r.code) {
        429, 500, 502, 503, 504 -> true
        403 -> GmailJson.errorReason(r.body) in RATE_LIMIT_REASONS
        else -> false
    }

    /** 1 s, 2 s, 4 s… plus up to half a second of jitter. */
    private fun backoffMs(attempt: Int): Long = (1000L shl attempt.coerceAtMost(5)) + random.nextLong(0, 500)

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    companion object {
        const val BASE = "https://gmail.googleapis.com/gmail/v1/users/me"
        const val PAGE_SIZE = 50
        const val MAX_RETRIES = 3
        const val MAX_RETRY_AFTER_S = 30L
        private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")
        private val RATE_LIMIT_REASONS = setOf("rateLimitExceeded", "userRateLimitExceeded")
    }
}
