package com.wingman.app.domain

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The two notification channels. */
enum class ReminderChannel { URGENT, REMINDERS }

/** What a reminder notification says. Deterministic: same task and time, same words. */
data class ReminderCopy(val title: String, val body: String, val channel: ReminderChannel)

/** A timed task this close to its due time (either side) is "due now", not overdue or upcoming. */
private const val DUE_NOW_BEFORE_MS = 5 * 60_000L
private const val DUE_NOW_AFTER_MS = 15 * 60_000L

/** Evening cut-off for "tonight". */
private val EVENING: LocalTime = LocalTime.of(19, 0)

/** Where a reminder falls relative to the task's due time, in local calendar days. */
private sealed interface Timing {
    /** An earlier day; [days] ≥ 1. */
    data class LateDays(val days: Long) : Timing

    /** A timed task whose time passed earlier today. */
    data class LateToday(val clock: String) : Timing

    /** A timed task at about its due time. */
    data class Now(val clock: String, val evening: Boolean) : Timing

    /** Later today; [clock] is null for all-day tasks. */
    data class Today(val clock: String?, val evening: Boolean) : Timing

    data class Tomorrow(val clock: String?) : Timing

    /** [days] ≥ 2. */
    data class InDays(val days: Long) : Timing
}

private fun timing(dueAt: Long, allDay: Boolean, now: Instant, zone: ZoneId): Timing {
    val due = Instant.ofEpochMilli(dueAt).atZone(zone)
    val days = ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), due.toLocalDate())
    val clock = if (allDay) null else formatClock(due.toLocalTime())
    val evening = !allDay && due.toLocalTime() >= EVENING
    val late = now.toEpochMilli() - dueAt
    return when {
        clock != null && late in -DUE_NOW_BEFORE_MS..DUE_NOW_AFTER_MS -> Timing.Now(clock, evening)
        days < 0 -> Timing.LateDays(-days)
        clock != null && late > 0 -> Timing.LateToday(clock)
        days == 0L -> Timing.Today(clock, evening)
        days == 1L -> Timing.Tomorrow(clock)
        else -> Timing.InDays(days)
    }
}

/**
 * The channel for a reminder: URGENT for importance 3 or overdue (a timed task more than 15 minutes past
 * its time, or an all-day task on a later day), REMINDERS for everything else.
 */
fun reminderChannel(task: Task, now: Instant, zone: ZoneId): ReminderChannel {
    val due = task.dueAt
    val late = due != null && timing(due, task.allDay, now, zone).let { it is Timing.LateDays || it is Timing.LateToday }
    return if (task.importance >= Importance.HIGH || late) ReminderChannel.URGENT else ReminderChannel.REMINDERS
}

/**
 * Notification copy from the task and where [now] falls relative to its due time. The voice is a warm,
 * slightly cheeky friend: "Rent is 2 days late" / "It was due Mon 5 Oct. Pay it today and I'll stop
 * nagging, promise."
 *
 * Bills and expiries get a subject sentence when the title converts cleanly ("Pay rent" → "Rent",
 * "Curd expires" → "Curd"); otherwise the title is kept as-is with a "·" suffix ("Netflix · due in 3 days").
 */
fun reminderCopy(task: Task, now: Instant, zone: ZoneId): ReminderCopy {
    val channel = reminderChannel(task, now, zone)
    val due = task.dueAt ?: return ReminderCopy(task.title, "Just a nudge. Tap Done when it's handled.", channel)
    val today = now.atZone(zone).toLocalDate()
    val dueDay = formatDay(Instant.ofEpochMilli(due).atZone(zone).toLocalDate(), today)
    val timing = timing(due, task.allDay, now, zone)
    val (title, body) = when {
        task.kind == TaskKind.BILL -> billCopy(task.title, timing, dueDay)
        task.kind == TaskKind.EXPIRY -> expiryCopy(task.title, task.category == Category.GROCERY, timing, dueDay)
        task.category == Category.DOCUMENTS -> documentCopy(task.title, timing, dueDay)
        else -> taskCopy(task.title, timing, dueDay)
    }
    return ReminderCopy(title, body, channel)
}

private const val STOP_NAGGING = "and I'll stop nagging, promise."

private fun daysLate(days: Long) = if (days == 1L) "1 day late" else "$days days late"

private fun billCopy(title: String, timing: Timing, dueDay: String): Pair<String, String> {
    val subject = billSubject(title)
    fun head(sentence: String, suffix: String) = if (subject != null) "$subject $sentence" else "$title · $suffix"
    return when (timing) {
        is Timing.LateDays -> head("is ${daysLate(timing.days)}", daysLate(timing.days)) to
            "It was due $dueDay. Pay it today $STOP_NAGGING"
        is Timing.LateToday -> head("was due at ${timing.clock}", "was due at ${timing.clock}") to
            "Pay it today $STOP_NAGGING"
        is Timing.Now -> head("is due now", "due now") to "Pay it now and it's off your plate."
        is Timing.Today -> {
            val whenText = timing.clock?.let { "at $it" } ?: "today"
            head("is due $whenText", "due $whenText") to "Pay it today and it's off your plate."
        }
        is Timing.Tomorrow -> head("is due tomorrow", "due tomorrow") to "Pay it today and forget about it."
        is Timing.InDays -> head("is due in ${timing.days} days", "due in ${timing.days} days") to
            "It's due $dueDay. Pay it early and it's one less thing."
    }
}

private fun expiryCopy(title: String, food: Boolean, timing: Timing, dueDay: String): Pair<String, String> {
    val subject = expirySubject(title)
    fun head(sentence: String) = if (subject != null) "$subject $sentence" else "$title · $sentence"
    val gone = if (food) "Give it a sniff before you trust it." else "Renew it if you still need it, or let it go."
    val soon = if (food) "Use it up today, maybe?" else "Sort it out today if you still need it."
    val tonight = if (food) "Into tonight's dinner, maybe?" else soon
    return when (timing) {
        is Timing.LateDays -> head(if (timing.days == 1L) "expired yesterday" else "expired ${timing.days} days ago") to gone
        is Timing.LateToday -> head("expired at ${timing.clock}") to gone
        is Timing.Now -> head(if (timing.evening) "expires tonight" else "expires now") to (if (timing.evening) tonight else soon)
        is Timing.Today -> when {
            timing.evening -> head("expires tonight") to tonight
            timing.clock != null -> head("expires today at ${timing.clock}") to soon
            else -> head("expires today") to soon
        }
        is Timing.Tomorrow -> head("expires tomorrow") to
            (if (food) "Worth planning a meal around it, maybe?" else "Sort it out soon if you still need it.")
        is Timing.InDays -> head("expires in ${timing.days} days") to "That's $dueDay. Just keeping it on your radar."
    }
}

private fun documentCopy(title: String, timing: Timing, dueDay: String): Pair<String, String> {
    val early = "Paperwork always takes longer than it looks, so no harm starting early."
    return when (timing) {
        is Timing.InDays -> "$title · due in ${timing.days} days" to "It's due $dueDay. $early"
        is Timing.Tomorrow -> "$title · due tomorrow" to "Paperwork always takes longer than it looks. Today's a good day for it."
        else -> taskCopy(title, timing, dueDay)
    }
}

private fun taskCopy(title: String, timing: Timing, dueDay: String): Pair<String, String> = when (timing) {
    is Timing.LateDays -> "$title · ${daysLate(timing.days)}" to "It was due $dueDay. Tick it off today $STOP_NAGGING"
    is Timing.LateToday -> "$title · was due at ${timing.clock}" to "Still doable today. Tap Done when it's handled."
    is Timing.Now -> title to "Right on time. Tap Done when it's handled."
    is Timing.Today -> title to (timing.clock?.let { "Coming up today at $it. Just a heads-up." }
        ?: "On today's list. Tap Done when it's handled.")
    is Timing.Tomorrow -> title to (timing.clock?.let { "Coming up tomorrow at $it. Just a heads-up." }
        ?: "Coming up tomorrow. Just a heads-up.")
    is Timing.InDays -> "$title · in ${timing.days} days" to "It's on $dueDay. Just a heads-up."
}

/** Last words that make a bill title a noun phrase ("Electricity bill is 2 days late"). */
private val BILL_NOUNS = setOf(
    "bill", "bills", "rent", "emi", "fee", "fees", "premium", "tax", "subscription", "dues", "recharge",
    "invoice", "loan", "insurance", "maintenance",
)

/** First words that make an expiry title an instruction, not a thing ("Use up the curd"). */
private val EXPIRY_VERBS = setOf("use", "finish", "eat", "cook", "drink", "throw", "check", "renew", "buy", "bin")

private val SPACES = Regex("\\s+")

/**
 * A bill title as the subject of a sentence, or null when it doesn't convert cleanly:
 * "Pay rent" → "Rent", "Pay the electricity bill" → "Electricity bill", "Water bill" → "Water bill",
 * "Netflix" → null.
 */
fun billSubject(title: String): String? {
    val words = title.trim().split(SPACES).filter { it.isNotEmpty() }
    if (words.isEmpty()) return null
    if (words.first().equals("pay", ignoreCase = true)) {
        val rest = words.drop(1).let { if (it.firstOrNull().equals("the", ignoreCase = true)) it.drop(1) else it }
        return rest.takeIf { it.isNotEmpty() }?.joinToString(" ")?.capitalized()
    }
    return if (words.last().lowercase() in BILL_NOUNS) words.joinToString(" ").capitalized() else null
}

/**
 * An expiry title as the subject of "… expires tonight", or null when it reads as an instruction:
 * "Curd expires" → "Curd", "Milk" → "Milk", "Passport expiry" → "Passport", "Use up the curd" → null.
 */
fun expirySubject(title: String): String? {
    val words = title.trim().split(SPACES).filter { it.isNotEmpty() }.toMutableList()
    if (words.isEmpty() || words.first().lowercase() in EXPIRY_VERBS) return null
    while (words.size > 1 && words.last().lowercase() in setOf("expires", "expiry", "expiring", "expired")) {
        words.removeAt(words.lastIndex)
    }
    return words.joinToString(" ").capitalized()
}

private fun String.capitalized(): String = replaceFirstChar { it.uppercaseChar() }
