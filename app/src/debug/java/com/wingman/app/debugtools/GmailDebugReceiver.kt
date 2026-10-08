package com.wingman.app.debugtools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wingman.app.data.SuggestionRepository
import com.wingman.app.domain.suggest.SuggestionSource
import com.wingman.app.sync.gmail.GmailApi
import com.wingman.app.sync.gmail.GmailMessage
import com.wingman.app.sync.gmail.GmailPrefs
import com.wingman.app.sync.gmail.GmailSyncController
import com.wingman.app.sync.gmail.GmailSyncRun
import com.wingman.app.sync.gmail.Header
import com.wingman.app.sync.gmail.ListedIds
import com.wingman.app.sync.gmail.MessagePart
import com.wingman.app.sync.gmail.NetworkPolicy
import com.wingman.app.sync.gmail.PartBody
import com.wingman.app.sync.gmail.SuggestionSink
import com.wingman.app.sync.gmail.SyncCursor
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URL
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import javax.inject.Inject
import javax.net.ssl.HttpsURLConnection

/**
 * Debug builds only: Gmail sync checks from adb (guarded by DUMP, which the shell has). Results go to logcat, tag
 * WingmanDebug (and GmailSync for the worker):
 * ```
 * adb shell am broadcast -n com.wingman.app/com.wingman.app.debugtools.GmailDebugReceiver -a com.wingman.app.debug.GMAIL --es cmd state
 * ```
 * `cmd`: `state` (the controller's state and the stored snapshot), `sign_in` (asks Play services; logs whether a
 * consent screen would open or why it failed), `sync_now`, `enable`, `disable`, `sign_out`, `fake_signed_in` (a
 * made-up account through the real worker: ends in "sign in again"), `fake_sync` (runs the
 * real sync loop on three built-in emails against the real suggestions inbox, no network), `net_check` (the
 * allowlist and the network security config: example.com must be refused by both).
 */
@AndroidEntryPoint
class GmailDebugReceiver : BroadcastReceiver() {

    @Inject lateinit var controller: GmailSyncController
    @Inject lateinit var prefs: GmailPrefs
    @Inject lateinit var suggestions: SuggestionRepository
    @Inject lateinit var clock: Clock

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val cmd = intent.getStringExtra("cmd") ?: "state"
        val pending = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(9_000) { run(cmd) } ?: Log.w(TAG, "gmail $cmd: timed out")
                Log.i(TAG, redact("gmail $cmd → state=${controller.state.value} snapshot=${prefs.current}"))
            } catch (e: Exception) {
                Log.e(TAG, "gmail $cmd failed: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun run(cmd: String) {
        when (cmd) {
            "state" -> Unit
            "sign_in" -> {
                val request = controller.signIn()
                Log.i(TAG, "gmail sign_in: ${if (request != null) "consent screen ready (IntentSenderRequest)" else "no screen"}")
            }
            "sync_now" -> controller.syncNow()
            "enable" -> controller.setEnabled(true)
            "disable" -> controller.setEnabled(false)
            "sign_out" -> controller.signOut()
            "fake_sync" -> fakeSync()
            // Pretend an account is connected and run the real worker: Play services has no consent for it, so the
            // run must end in NeedsReconsent with the "sign in again" notification (the 7-day expiry path).
            "fake_signed_in" -> {
                prefs.signedIn(FAKE_EMAIL)
                controller.reconcileSchedule()
                controller.syncNow()
            }
            "net_check" -> netCheck()
            else -> Log.w(TAG, "gmail: unknown cmd $cmd")
        }
    }

    private suspend fun fakeSync() {
        val zone = ZoneId.systemDefault()
        val due = LocalDate.now(clock.withZone(zone)).plusDays(10)
        val dueText = due.format(DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH))
        val now = clock.millis()
        val messages = listOf(
            fixture(
                "debugairtel1", "Airtel <ebill@airtel.com>", "Your Airtel Postpaid bill is ready",
                "<html><body><table><tr><td>Amount Due</td><td>&#8377; 1,180.00</td></tr>" +
                    "<tr><td>Due Date</td><td>$dueText</td></tr></table>" +
                    "<p>Pay via Airtel Thanks app and get exclusive offers!</p>" +
                    "<p>To unsubscribe click here. &copy; 2026 Bharti Airtel Ltd.</p></body></html>",
                now,
            ),
            fixture("debugotp1", "HDFC Bank <alerts@hdfcbank.net>", "OTP for your transaction", "<p>Your OTP is 123456.</p>", now),
            fixture(
                "debuglic1", "LIC of India <noreply@licindia.in>", "Premium Due Intimation",
                "<p>Premium of Rs 12,000 under policy no. 123456789 is due on $dueText.</p>", now,
            ),
        )
        val api = object : GmailApi {
            override suspend fun listMessageIds(query: String, cap: Int) = ListedIds(messages.map { it.id }, capped = false)
            override suspend fun getMessage(id: String) = messages.firstOrNull { it.id == id }
        }
        val sink = SuggestionSink { key, candidate, text, origin, z ->
            suggestions.offer(SuggestionSource.GMAIL, key, candidate, text, origin, z).also {
                Log.i(TAG, "gmail fake_sync offer $key: ${candidate.title} → $it")
            }
        }
        val outcome = GmailSyncRun(api, sink, clock).run(SyncCursor())
        Log.i(TAG, "gmail fake_sync: $outcome")
    }

    private fun fixture(id: String, from: String, subject: String, html: String, at: Long) = GmailMessage(
        id = id,
        labelIds = listOf("INBOX", "CATEGORY_UPDATES"),
        snippet = subject,
        internalDate = at.toString(),
        payload = MessagePart(
            mimeType = "text/html",
            headers = listOf(Header("From", from), Header("Subject", subject)),
            body = PartBody(html.length.toLong(), Base64.getUrlEncoder().withoutPadding().encodeToString(html.toByteArray())),
        ),
    )

    /** Both layers must refuse example.com; gmail.googleapis.com must get through TLS (any HTTP status). */
    private fun netCheck() {
        Log.i(TAG, "gmail net_check policy: example.com allowed=${NetworkPolicy.isAllowed("https://example.com/")}, " +
            "gmail allowed=${NetworkPolicy.isAllowed("https://gmail.googleapis.com/gmail/v1/users/me/profile")}")
        // Raw connections on purpose (debug only, no credentials, no data): they bypass NetworkPolicy to show that
        // the network security config blocks other hosts on its own.
        for (target in listOf("https://example.com/", "https://gmail.googleapis.com/gmail/v1/users/me/profile")) {
            val result = try {
                val conn = URL(target).openConnection() as HttpsURLConnection
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                try {
                    "HTTP ${conn.responseCode}"
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                "${e.javaClass.simpleName}: ${e.message?.take(120)}"
            }
            Log.i(TAG, "gmail net_check $target → $result")
        }
    }

    companion object {
        private const val TAG = "WingmanDebug"
        private const val ACTION = "com.wingman.app.debug.GMAIL"
        private const val FAKE_EMAIL = "wingman.debug@example.com"

        private val EMAIL = Regex("""[^\s,()=<>"]+@[^\s,()=<>"]+""")

        /** Logcat is readable by adb and bug reports: account addresses are masked ("s…@gmail.com"). */
        fun redact(line: String): String = EMAIL.replace(line) { m ->
            val (user, domain) = m.value.substringBefore('@') to m.value.substringAfter('@')
            "${user.take(1)}…@$domain"
        }

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
