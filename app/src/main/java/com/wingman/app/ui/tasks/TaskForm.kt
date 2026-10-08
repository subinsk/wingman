package com.wingman.app.ui.tasks

import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskDraft
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.defaultLeadMinutes
import com.wingman.app.domain.firstOccurrenceOnOrAfter
import com.wingman.app.domain.location.DEFAULT_RADIUS_METERS
import com.wingman.app.domain.location.MAX_RADIUS_METERS
import com.wingman.app.domain.location.MIN_RADIUS_METERS
import com.wingman.app.domain.location.parseCoordinates
import com.wingman.app.domain.matches
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId

/** The "Repeats" chips. */
enum class RepeatKind(val label: String) {
    NONE("None"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    YEARLY("Yearly"),
}

/**
 * The add/edit form's state. Plain Kotlin so the rules are unit tested:
 *
 * - The lead time follows `defaultLeadMinutes(kind, category)` until the user picks one.
 * - Picking a repeat rule suggests a due date: the current one if it already fits the rule, otherwise
 *   the rule's first date on or after the current date (or today).
 * - When the due date changes, a rule that already fits the new date is kept as it is (MONTHLY:31 fits
 *   30 Nov, YEARLY:02-29 fits 28 Feb 2027). Otherwise monthly-on-day-N, yearly and single-day weekly
 *   rules follow the new date, so the rule and the date can't disagree.
 * - [encode]/[decode] save the form as a string for SavedStateHandle, so it survives process death.
 * - The place (v3) is the Task's five location fields plus [coordinatesText], the coordinates field as typed. A place
 *   is set once [lat] and [lng] are; the radius and trigger then default to 150 m and "when I arrive". Saving applies
 *   all five together ([applyPlaceTo]), and [withoutPlace] clears all five.
 */
data class TaskForm(
    val title: String = "",
    val kind: TaskKind = TaskKind.TASK,
    val category: Category = Category.OTHER,
    val importance: Int = Importance.NORMAL,
    val dueDate: LocalDate? = null,
    /** Null means all-day. */
    val dueTime: LocalTime? = null,
    val recurrence: Recurrence? = null,
    val leadMinutes: Int = defaultLeadMinutes(kind, category),
    val leadOverridden: Boolean = false,
    val notes: String = "",
    /** "DMart", "Home"; as typed, null when empty. */
    val locationLabel: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val radiusMeters: Int? = null,
    val locationTrigger: LocationTrigger? = null,
    /** The coordinates field as typed ("12.9716, 77.5946"); [lat]/[lng] follow it while it parses. */
    val coordinatesText: String = "",
) {
    val repeatKind: RepeatKind
        get() = when (recurrence) {
            null -> RepeatKind.NONE
            Recurrence.Daily -> RepeatKind.DAILY
            is Recurrence.Weekly -> RepeatKind.WEEKLY
            is Recurrence.Monthly, Recurrence.MonthlyLast -> RepeatKind.MONTHLY
            is Recurrence.Yearly -> RepeatKind.YEARLY
        }

    /** A place is set: it has coordinates. */
    val hasPlace: Boolean get() = lat != null && lng != null

    /** The radius the chips show (and saving uses). */
    val placeRadius: Int get() = radiusMeters ?: DEFAULT_RADIUS_METERS

    /** The trigger the chips show (and saving uses). */
    val placeTrigger: LocationTrigger get() = locationTrigger ?: LocationTrigger.ARRIVE

    /** Why the place can't be saved as it is, or null (no place, or a complete one). */
    val placeError: PlaceError?
        get() = when {
            coordinatesText.isNotBlank() && parseCoordinates(coordinatesText) == null -> PlaceError.INVALID_COORDINATES
            !locationLabel.isNullOrBlank() && !hasPlace -> PlaceError.NEEDS_COORDINATES
            else -> null
        }

    /** "At DMart · when I arrive", or null without a place. */
    val placeSummary: String?
        get() = if (lat != null && lng != null) describePlace(locationLabel, lat, lng, placeTrigger, firstPerson = true) else null

    fun withPlaceLabel(text: String) = copy(locationLabel = text.ifEmpty { null })

    /** Typed coordinates: a valid pair sets the place, anything else unsets it (the field says why). */
    fun withCoordinatesText(text: String): TaskForm {
        val parsed = parseCoordinates(text) ?: return copy(coordinatesText = text, lat = null, lng = null)
        return copy(coordinatesText = text).withCoordinates(parsed.first, parsed.second, rewriteText = false)
    }

    /** The phone's current location (or coordinates from anywhere but the field); the field shows them too. */
    fun withCoordinates(lat: Double, lng: Double, rewriteText: Boolean = true) = copy(
        lat = lat,
        lng = lng,
        coordinatesText = if (rewriteText) formatCoordinates(lat, lng) else coordinatesText,
        radiusMeters = radiusMeters ?: DEFAULT_RADIUS_METERS,
        locationTrigger = locationTrigger ?: LocationTrigger.ARRIVE,
    )

    fun withRadius(meters: Int) = copy(radiusMeters = meters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS))

    fun withTrigger(trigger: LocationTrigger) = copy(locationTrigger = trigger)

    /** "Remove place": all five fields (and the typed coordinates) cleared. */
    fun withoutPlace() = copy(
        locationLabel = null,
        lat = null,
        lng = null,
        radiusMeters = null,
        locationTrigger = null,
        coordinatesText = "",
    )

    /**
     * [task] with this form's place: all five fields from the form (defaults filled in, the name trimmed), or all five
     * cleared when no place is set. [TaskDraft] doesn't carry the place, so saving applies it after `withDraft` /
     * `toNewTask`.
     */
    fun applyPlaceTo(task: Task): Task = if (lat != null && lng != null) {
        task.copy(
            locationLabel = locationLabel?.trim()?.takeIf { it.isNotEmpty() },
            lat = lat,
            lng = lng,
            radiusMeters = placeRadius.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS),
            locationTrigger = placeTrigger,
        )
    } else {
        task.copy(locationLabel = null, lat = null, lng = null, radiusMeters = null, locationTrigger = null)
    }

    fun toDraft() = TaskDraft(
        title = title,
        notes = notes,
        kind = kind,
        category = category,
        importance = importance,
        dueDate = dueDate,
        dueTime = dueDate?.let { dueTime },
        recurrence = recurrence?.format(),
        leadMinutes = leadMinutes,
    )

    /**
     * A three-way merge for a save that met a newer copy of the task ([theirs], e.g. Done tapped on a reminder moved
     * it to next month): every field the user changed since [base] (the form as loaded) keeps the user's value,
     * everything else takes the newer one. The schedule (due date, time, repeat rule) moves as one, so a rule never
     * lands on a date it doesn't fit; so do the lead time and whether it was picked by hand, and the place (its five
     * fields and the typed coordinates), so a name never lands on another place's coordinates.
     */
    fun mergedOnto(base: TaskForm, theirs: TaskForm): TaskForm {
        fun <T> pick(mine: T, loaded: T, newer: T): T = if (mine != loaded) mine else newer
        val schedule = pick(
            Triple(dueDate, dueTime, recurrence),
            Triple(base.dueDate, base.dueTime, base.recurrence),
            Triple(theirs.dueDate, theirs.dueTime, theirs.recurrence),
        )
        val lead = pick(leadMinutes to leadOverridden, base.leadMinutes to base.leadOverridden, theirs.leadMinutes to theirs.leadOverridden)
        val place = pick(placeOnly(), base.placeOnly(), theirs.placeOnly())
        return TaskForm(
            title = pick(title, base.title, theirs.title),
            kind = pick(kind, base.kind, theirs.kind),
            category = pick(category, base.category, theirs.category),
            importance = pick(importance, base.importance, theirs.importance),
            dueDate = schedule.first,
            dueTime = schedule.second,
            recurrence = schedule.third,
            leadMinutes = lead.first,
            leadOverridden = lead.second,
            notes = pick(notes, base.notes, theirs.notes),
            locationLabel = place.locationLabel,
            lat = place.lat,
            lng = place.lng,
            radiusMeters = place.radiusMeters,
            locationTrigger = place.locationTrigger,
            coordinatesText = place.coordinatesText,
        )
    }

    /** Just the place, as one value for [mergedOnto]. */
    private fun placeOnly() = TaskForm(
        locationLabel = locationLabel,
        lat = lat,
        lng = lng,
        radiusMeters = radiusMeters,
        locationTrigger = locationTrigger,
        coordinatesText = coordinatesText,
    )

    /** A bill filed under "Other" moves to "Bills"; the lead time follows unless it was overridden. */
    fun withKind(kind: TaskKind): TaskForm {
        val category = if (kind == TaskKind.BILL && category == Category.OTHER) Category.BILLS else category
        return copy(kind = kind, category = category).withDefaultLead()
    }

    fun withCategory(category: Category) = copy(category = category).withDefaultLead()

    fun withLead(minutes: Int) = copy(leadMinutes = minutes, leadOverridden = true)

    private fun withDefaultLead() = if (leadOverridden) this else copy(leadMinutes = defaultLeadMinutes(kind, category))

    /** Clearing the date clears the time too. A repeat rule that doesn't fit the new date follows it. */
    fun withDueDate(date: LocalDate?): TaskForm {
        if (date == null) return copy(dueDate = null, dueTime = null)
        val current = recurrence
        if (current == null || current.matches(date)) return copy(dueDate = date)
        val rule = when (val r = current) {
            is Recurrence.Monthly -> Recurrence.Monthly(date.dayOfMonth)
            is Recurrence.Yearly -> Recurrence.Yearly(MonthDay.from(date))
            is Recurrence.Weekly -> if (r.days.size == 1) Recurrence.Weekly(setOf(date.dayOfWeek)) else r
            else -> r
        }
        return copy(dueDate = date, recurrence = rule)
    }

    fun withDueTime(time: LocalTime?) = copy(dueTime = time)

    fun withRepeat(kind: RepeatKind, today: LocalDate): TaskForm {
        val anchor = dueDate ?: today
        val rule = when (kind) {
            RepeatKind.NONE -> null
            RepeatKind.DAILY -> Recurrence.Daily
            RepeatKind.WEEKLY -> (recurrence as? Recurrence.Weekly) ?: Recurrence.Weekly(setOf(anchor.dayOfWeek))
            RepeatKind.MONTHLY -> recurrence.takeIf { it is Recurrence.Monthly || it == Recurrence.MonthlyLast }
                ?: Recurrence.Monthly(anchor.dayOfMonth)
            RepeatKind.YEARLY -> Recurrence.Yearly(MonthDay.from(anchor))
        }
        return withRule(rule, today)
    }

    /** Weekday chips. The last selected day can't be turned off. */
    fun withWeekdayToggled(day: DayOfWeek, today: LocalDate): TaskForm {
        val days = (recurrence as? Recurrence.Weekly)?.days ?: return this
        val updated = if (day in days) days - day else days + day
        if (updated.isEmpty()) return this
        return withRule(Recurrence.Weekly(updated), today)
    }

    /** Monthly "on the Nth" (N from the due date) or "last day". */
    fun withMonthlyLast(last: Boolean, today: LocalDate): TaskForm {
        if (repeatKind != RepeatKind.MONTHLY) return this
        val rule = if (last) Recurrence.MonthlyLast else Recurrence.Monthly((dueDate ?: today).dayOfMonth)
        return withRule(rule, today)
    }

    private fun withRule(rule: Recurrence?, today: LocalDate): TaskForm {
        if (rule == null) return copy(recurrence = null)
        val due = dueDate
        val suggested = if (due != null && rule.matches(due)) due else rule.firstOccurrenceOnOrAfter(maxOf(due ?: today, today))
        return copy(recurrence = rule, dueDate = suggested)
    }

    fun encode(): String = JSON.encodeToString(
        SavedForm.serializer(),
        SavedForm(
            title = title,
            kind = kind,
            category = category,
            importance = importance,
            dueDate = dueDate?.toString(),
            dueTime = dueTime?.toString(),
            recurrence = recurrence?.format(),
            leadMinutes = leadMinutes,
            leadOverridden = leadOverridden,
            notes = notes,
            locationLabel = locationLabel,
            lat = lat,
            lng = lng,
            radiusMeters = radiusMeters,
            locationTrigger = locationTrigger,
            coordinatesText = coordinatesText.ifEmpty { null },
        ),
    )

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        /** The form saved by [encode], or null if [text] can't be read. */
        fun decode(text: String): TaskForm? = runCatching {
            val saved = JSON.decodeFromString(SavedForm.serializer(), text)
            TaskForm(
                title = saved.title,
                kind = saved.kind,
                category = saved.category,
                importance = saved.importance,
                dueDate = saved.dueDate?.let(LocalDate::parse),
                dueTime = saved.dueTime?.let(LocalTime::parse),
                recurrence = saved.recurrence?.let(Recurrence::parse),
                leadMinutes = saved.leadMinutes,
                leadOverridden = saved.leadOverridden,
                notes = saved.notes,
                locationLabel = saved.locationLabel,
                lat = saved.lat,
                lng = saved.lng,
                radiusMeters = saved.radiusMeters,
                locationTrigger = saved.locationTrigger,
                coordinatesText = saved.coordinatesText.orEmpty(),
            )
        }.getOrNull()

        /** A blank form, optionally with a title (M4 opens it with the raw sentence). */
        fun new(title: String? = null) = TaskForm(title = title.orEmpty())

        fun from(task: Task, zone: ZoneId): TaskForm {
            val due = task.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone) }
            return TaskForm(
                title = task.title,
                kind = task.kind,
                category = task.category,
                importance = task.importance,
                dueDate = due?.toLocalDate(),
                dueTime = if (due == null || task.allDay) null else due.toLocalTime(),
                recurrence = task.recurrence?.let(Recurrence::parse),
                leadMinutes = task.leadMinutes,
                leadOverridden = task.leadMinutes != defaultLeadMinutes(task.kind, task.category),
                notes = task.notes.orEmpty(),
                locationLabel = task.locationLabel,
                lat = task.lat,
                lng = task.lng,
                radiusMeters = task.radiusMeters,
                locationTrigger = task.locationTrigger,
                coordinatesText = if (task.lat != null && task.lng != null) formatCoordinates(task.lat, task.lng) else "",
            )
        }
    }
}

/**
 * [TaskForm] as plain values, for SavedStateHandle. Dates are ISO strings, the rule is its stored form. The place
 * fields (v3) default to null, so a form saved before them still reads.
 */
@Serializable
private data class SavedForm(
    val title: String,
    val kind: TaskKind,
    val category: Category,
    val importance: Int,
    val dueDate: String?,
    val dueTime: String?,
    val recurrence: String?,
    val leadMinutes: Int,
    val leadOverridden: Boolean,
    val notes: String,
    val locationLabel: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val radiusMeters: Int? = null,
    val locationTrigger: LocationTrigger? = null,
    val coordinatesText: String? = null,
)
