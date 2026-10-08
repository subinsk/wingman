package com.wingman.app.suggest

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.util.Log
import androidx.core.content.ContextCompat
import com.wingman.app.data.SuggestionRepository
import com.wingman.app.domain.suggest.CalendarEvent
import com.wingman.app.domain.suggest.CalendarSuggestions
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Turns the next [CalendarSuggestions.SCAN_DAYS] days of calendar events (READ_CALENDAR) into suggestions, through
 * `CalendarContract.Instances` (repeating events come one row per occurrence; [CalendarSuggestions] skips them and
 * the other noise). NEW suggestions for instances that are gone or moved are dropped on each scan.
 */
@Singleton
class CalendarScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ingest: SuggestionIngest,
    private val repository: SuggestionRepository,
    private val settings: SuggestSettings,
    private val clock: Clock,
) {
    fun canRead(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Returns how many suggestions were added. */
    suspend fun scan(days: Int = CalendarSuggestions.SCAN_DAYS): Int = withContext(Dispatchers.IO) {
        if (!canRead() || !settings.calendarOn.value) return@withContext 0
        val from = clock.millis()
        val to = from + Duration.ofDays(days.toLong()).toMillis()
        // An all-day event today started at UTC midnight, which may be before "now": read from a day back.
        val events = runCatching { query(from - DAY_MS, to) }
            .onFailure { Log.w(TAG, "Couldn't read the calendar", it) }
            .getOrNull() ?: return@withContext 0
        // Forget NEW suggestions of instances that moved or went away *first*, so a moved event's old row can't block
        // its new one through the same-day fingerprint.
        repository.forgetUnseenCalendar(from, to, ingest.calendarKeys(events))
        val added = ingest.fromCalendar(events)
        settings.lastCalendarScanAt = from
        Log.i(TAG, "Calendar scan: ${events.size} instances in $days days, $added suggestions")
        added
    }

    private fun query(from: Long, to: Long): List<CalendarEvent> {
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.OWNER_ACCOUNT,
            CalendarContract.Instances.RRULE,
            CalendarContract.Instances.STATUS,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from)
            ContentUris.appendId(it, to)
        }.build()
        val out = ArrayList<CalendarEvent>()
        context.contentResolver.query(
            uri,
            projection,
            "${CalendarContract.Instances.VISIBLE} = 1",
            null,
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { c ->
            while (c.moveToNext() && out.size < MAX_ROWS) {
                out += CalendarEvent(
                    eventId = c.getLong(0),
                    title = c.getString(1),
                    begin = c.getLong(2),
                    end = c.getLong(3),
                    allDay = c.getInt(4) == 1,
                    location = c.getString(5),
                    calendarName = c.getString(6),
                    ownerAccount = c.getString(7),
                    rrule = c.getString(8),
                    status = if (c.isNull(9)) null else c.getInt(9),
                    selfAttendeeStatus = if (c.isNull(10)) null else c.getInt(10),
                )
            }
        }
        return out
    }

    private companion object {
        const val TAG = "Suggestions"
        const val DAY_MS = 24 * 60 * 60_000L
        const val MAX_ROWS = 500
    }
}
