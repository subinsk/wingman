package com.wingman.app.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** Snooze targets for the notification actions and Home's "Remind me tonight". */
object Snooze {

    val ONE_HOUR: Duration = Duration.ofHours(1)

    /** "Remind me tonight" means 8 PM. */
    val TONIGHT: LocalTime = LocalTime.of(20, 0)

    /** "Tomorrow 9 AM" uses the all-day/nag anchor. */
    val MORNING: LocalTime = NAG_TIME

    /** "Snooze 1h". */
    fun oneHour(now: Instant): Instant = now.plus(ONE_HOUR)

    /**
     * "Tomorrow 9 AM": 09:00 on the next calendar day. Even at 2 AM it means tomorrow, not "today at 9",
     * because that's what the button says.
     */
    fun tomorrowMorning(now: Instant, zone: ZoneId): Instant =
        now.atZone(zone).toLocalDate().plusDays(1).atTime(MORNING).atZone(zone).toInstant()

    /** 8 PM today, or tomorrow 9 AM once it's 8 PM or later; [label] says which. */
    fun tonight(now: Instant, zone: ZoneId): SnoozeTarget {
        val local = now.atZone(zone)
        val tonight = local.toLocalDate().atTime(TONIGHT).atZone(zone).toInstant()
        return if (now.isBefore(tonight)) {
            SnoozeTarget(tonight, label = "Remind me tonight", confirmation = "Okay, I'll nudge you at 8 PM.")
        } else {
            SnoozeTarget(
                tomorrowMorning(now, zone),
                label = "Remind me tomorrow",
                confirmation = "Okay, I'll nudge you tomorrow at 9 AM.",
            )
        }
    }
}

/** A snooze time with the button label and the snackbar line that confirms it. */
data class SnoozeTarget(val at: Instant, val label: String, val confirmation: String)
