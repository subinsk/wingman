package com.wingman.app.suggest

import android.util.Log
import com.wingman.app.data.OfferResult
import com.wingman.app.data.SuggestionRepository
import com.wingman.app.domain.suggest.CalendarEvent
import com.wingman.app.domain.suggest.CalendarSuggestions
import com.wingman.app.domain.suggest.SuggestionExtractor
import com.wingman.app.domain.suggest.SuggestionSource
import com.wingman.app.domain.suggest.isBusinessSender
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where every source hands its text: runs the extractor ([SuggestionExtractor], [CalendarSuggestions]) and offers
 * what it finds to the inbox ([SuggestionRepository.offer], which dedupes). Never creates a task.
 */
@Singleton
class SuggestionIngest @Inject constructor(
    private val repository: SuggestionRepository,
    private val clock: Clock,
) {
    /**
     * A notification from [pkg] ([appLabel] for the card), posted at [postedAt]. Allow-listed apps count as trusted
     * senders; in "all apps" mode, other apps only give the strongest bill patterns. [key] identifies the item within
     * the app (dedupe is per package plus key).
     */
    suspend fun fromNotification(
        pkg: String,
        appLabel: String?,
        text: String,
        postedAt: Long,
        trusted: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
    ): OfferResult? {
        // The app's name ("Airtel Thanks") names the provider when the text doesn't ("Your bill is due…").
        val candidate = SuggestionExtractor.extract(
            text, Instant.ofEpochMilli(postedAt), zone, trustedSender = trusted, senderHint = appLabel,
        ) ?: return null
        // The same bill notification is often reposted (daily nudges): one suggestion per package and what it's about.
        val key = "n:$pkg:${candidateKey(candidate.title, candidate.dueAt, postedAt, zone)}"
        return repository.offer(SuggestionSource.NOTIFICATION, key, candidate, text, appLabel ?: pkg, zone).also {
            Log.i(TAG, "Notification from $pkg: ${candidate.title} → $it")
        }
    }

    /**
     * One SMS (multipart already joined). [sentAt] is the sender's timestamp (the PDU's, `date_sent` in the inbox), so
     * the receiver and a later inbox scan make the same key. Relative dates are read against [receivedAt].
     */
    suspend fun fromSms(
        address: String?,
        body: String,
        sentAt: Long,
        receivedAt: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): OfferResult? {
        val trusted = isBusinessSender(address)
        // The DLT header ("AX-AIRTEL") names the provider when the text doesn't.
        val candidate = SuggestionExtractor.extract(
            body, Instant.ofEpochMilli(receivedAt), zone, trustedSender = trusted, senderHint = address,
        ) ?: return null
        val key = smsKey(address, sentAt.takeIf { it > 0 } ?: receivedAt, body)
        return repository.offer(SuggestionSource.SMS, key, candidate, body, address, zone).also {
            Log.i(TAG, "SMS from $address: ${candidate.title} → $it")
        }
    }

    /** The keys of the instances that would become suggestions (for forgetting moved or deleted events first). */
    fun calendarKeys(events: List<CalendarEvent>, zone: ZoneId = ZoneId.systemDefault()): Set<String> {
        val now = clock.instant()
        return events.filter { CalendarSuggestions.candidate(it, now, zone) != null }
            .mapTo(HashSet()) { CalendarSuggestions.sourceKey(it) }
    }

    /**
     * One calendar scan of [from, to): first forgets the NEW suggestions whose instance is gone or moved, *then* offers
     * the instances, so a moved event's old row can't block its new one through the same-day fingerprint. Returns how
     * many were added.
     */
    suspend fun syncCalendar(events: List<CalendarEvent>, from: Long, to: Long, zone: ZoneId = ZoneId.systemDefault()): Int {
        repository.forgetUnseenCalendar(from, to, calendarKeys(events, zone))
        return fromCalendar(events, zone)
    }

    /** Calendar instances from a scan. Returns how many were added. */
    suspend fun fromCalendar(events: List<CalendarEvent>, zone: ZoneId = ZoneId.systemDefault()): Int {
        val now = clock.instant()
        var added = 0
        for (event in events) {
            val candidate = CalendarSuggestions.candidate(event, now, zone) ?: continue
            val key = CalendarSuggestions.sourceKey(event)
            val text = listOfNotNull(event.title, event.location?.let { "at $it" }).joinToString(" ")
            if (repository.offer(SuggestionSource.CALENDAR, key, candidate, text, event.calendarName, zone) == OfferResult.ADDED) {
                added++
            }
        }
        return added
    }

    companion object {
        private const val TAG = "Suggestions"

        /**
         * A notification's key within its package: the title's words and the due day. An undated one ("LIC premium
         * due") is keyed by the day it was posted, so next month's nudge isn't blocked by this month's (the repository's
         * 14-day undated dedupe still folds the daily re-posts).
         */
        fun candidateKey(title: String, dueAt: Long?, postedAt: Long, zone: ZoneId): String {
            val words = title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-')
            val day = dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }
                ?: ("undated-" + Instant.ofEpochMilli(postedAt).atZone(zone).toLocalDate())
            return "$words:$day"
        }


        /**
         * The provider's `_id` isn't known when SMS_RECEIVED arrives (the default SMS app writes the row), so an SMS is
         * keyed by sender, sent time and a hash of its body, which the receiver and the inbox scan both know.
         */
        fun smsKey(address: String?, sentAt: Long, body: String): String {
            val sender = address.orEmpty().uppercase(Locale.ROOT).replace(Regex("[^A-Z0-9]"), "")
            val hash = body.replace(Regex("\\s+"), " ").trim().hashCode().toUInt().toString(16)
            return "sms:$sender:$sentAt:$hash"
        }
    }
}
