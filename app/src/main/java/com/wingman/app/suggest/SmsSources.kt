package com.wingman.app.suggest

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import com.wingman.app.data.OfferResult
import com.wingman.app.reminders.runAsync
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A new SMS (RECEIVE_SMS). The system only delivers it with the permission granted, and only sends it as
 * `BROADCAST_SMS`, so nothing else can fake one. Parts of a long message are joined per sender. On Android 17, SMS
 * the system thinks hold an OTP arrive three hours late; OTPs are ignored anyway.
 */
@AndroidEntryPoint
class SmsReceiver : BroadcastReceiver() {

    @Inject lateinit var ingest: SuggestionIngest
    @Inject lateinit var settings: SuggestSettings
    @Inject lateinit var clock: Clock

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION || !settings.smsOn.value) return
        val messages = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }.getOrNull()
            ?.filterNotNull().orEmpty()
        if (messages.isEmpty()) return
        val receivedAt = clock.millis()
        val grouped = messages.groupBy { it.displayOriginatingAddress }
        runAsync {
            for ((address, parts) in grouped) {
                val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
                val sentAt = parts.minOf { it.timestampMillis }
                ingest.fromSms(address, body, sentAt, receivedAt)
            }
        }
    }
}

/** One inbox row. */
data class SmsRow(val id: Long, val address: String?, val body: String, val date: Long, val dateSent: Long)

/**
 * Reads the SMS inbox (READ_SMS) for suggestions: the first time the last [FIRST_SCAN_DAYS] days, then since the last
 * scan (with a day of overlap; dedupe makes repeats harmless). Off the main thread; does nothing without the
 * permission or with SMS suggestions switched off.
 */
@Singleton
class SmsScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ingest: SuggestionIngest,
    private val settings: SuggestSettings,
    private val clock: Clock,
) {
    fun canRead(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** Scans the last [days] days. Returns how many suggestions were added. */
    suspend fun scanRecent(days: Int = FIRST_SCAN_DAYS): Int = withContext(Dispatchers.IO) {
        if (!canRead() || !settings.smsOn.value) return@withContext 0
        val now = clock.millis()
        val since = now - Duration.ofDays(days.toLong()).toMillis()
        // A failed read doesn't count as a scan (lastSmsScanAt stays), so the next one covers these days again.
        val rows = runCatching { query(since) }.onFailure { Log.w(TAG, "Couldn't read the SMS inbox", it) }
            .getOrNull() ?: return@withContext 0
        var added = 0
        for (row in rows) {
            val result = runCatching { ingest.fromSms(row.address, row.body, row.dateSent, row.date) }
                .onFailure { Log.w(TAG, "SMS ${row.id} failed", it) }.getOrNull()
            if (result == OfferResult.ADDED) added++
        }
        settings.lastSmsScanAt = now
        Log.i(TAG, "SMS scan: ${rows.size} messages since $days days, $added suggestions")
        added
    }

    /** The scheduled scan: since the last one (a day of overlap), or the first [FIRST_SCAN_DAYS] days. */
    suspend fun scanSinceLast(): Int {
        val last = settings.lastSmsScanAt
        val days = if (last <= 0) FIRST_SCAN_DAYS else
            (Duration.ofMillis(clock.millis() - last).toDays() + 1).toInt().coerceIn(1, FIRST_SCAN_DAYS)
        return scanRecent(days)
    }

    private fun query(since: Long): List<SmsRow> {
        val projection = arrayOf(
            Telephony.Sms.Inbox._ID,
            Telephony.Sms.Inbox.ADDRESS,
            Telephony.Sms.Inbox.BODY,
            Telephony.Sms.Inbox.DATE,
            Telephony.Sms.Inbox.DATE_SENT,
        )
        val out = ArrayList<SmsRow>()
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            projection,
            "${Telephony.Sms.Inbox.DATE} >= ?",
            arrayOf(since.toString()),
            "${Telephony.Sms.Inbox.DATE} DESC",
        )?.use { c ->
            while (c.moveToNext() && out.size < MAX_ROWS) {
                val body = c.getString(2) ?: continue
                val date = c.getLong(3)
                out += SmsRow(c.getLong(0), c.getString(1), body, date, c.getLong(4).takeIf { it > 0 } ?: date)
            }
        }
        return out
    }

    companion object {
        private const val TAG = "Suggestions"
        const val FIRST_SCAN_DAYS = 30
        private const val MAX_ROWS = 2_000
    }
}
