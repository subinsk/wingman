package com.wingman.app.data

import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.defaultLeadMinutes
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** The mockups' example tasks, placed relative to [now]. Used by the debug screen. */
object SampleTasks {

    private val ALL_DAY_TIME: LocalTime = LocalTime.of(9, 0)

    fun build(now: ZonedDateTime): List<Task> {
        val today = now.toLocalDate()
        val createdAt = now.toInstant().toEpochMilli()

        fun task(
            title: String,
            kind: TaskKind,
            category: Category,
            due: ZonedDateTime,
            allDay: Boolean,
            importance: Int = Importance.NORMAL,
            recurrence: String? = null,
        ) = Task(
            title = title,
            kind = kind,
            category = category,
            importance = importance,
            dueAt = due.toInstant().toEpochMilli(),
            allDay = allDay,
            recurrence = recurrence,
            leadMinutes = defaultLeadMinutes(kind, category),
            createdAt = createdAt,
            updatedAt = createdAt,
        )

        fun allDay(daysFromToday: Long) =
            today.plusDays(daysFromToday).atTime(ALL_DAY_TIME).atZone(now.zone)

        fun todayAt(hour: Int) = today.atTime(hour, 0).atZone(now.zone)

        val rentDue = allDay(-2)
        val momDue = allDay(4)
        val insuranceDue = allDay(23)

        return listOf(
            task(
                "Pay rent", TaskKind.BILL, Category.BILLS, rentDue, allDay = true,
                importance = Importance.HIGH, recurrence = "MONTHLY:${rentDue.dayOfMonth}",
            ),
            task("Curd expires", TaskKind.EXPIRY, Category.GROCERY, todayAt(21), allDay = false),
            task("Call the plumber", TaskKind.TASK, Category.PERSONAL, todayAt(18), allDay = false),
            task("Electricity bill", TaskKind.BILL, Category.BILLS, allDay(3), allDay = true),
            task(
                "Call mom", TaskKind.TASK, Category.PERSONAL, momDue, allDay = true,
                recurrence = "WEEKLY:${momDue.dayOfWeek.name.take(3)}",
            ),
            task(
                "Bike insurance renewal", TaskKind.TASK, Category.DOCUMENTS, insuranceDue, allDay = true,
                recurrence = "YEARLY:${insuranceDue.format(DateTimeFormatter.ofPattern("MM-dd"))}",
            ),
        )
    }
}
