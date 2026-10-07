package com.wingman.app.ui.chat

import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** Shared times and tasks: "now" is Wed 7 Oct 2026, 14:30 in Kolkata, as in the laptop test set. */
object ChatFixtures {
    val ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    val NOW: Instant = at(10, 7, 14, 30)
    val CLOCK: Clock = Clock.fixed(NOW, ZoneId.of("UTC"))

    fun at(month: Int, day: Int, hour: Int = 9, minute: Int = 0, year: Int = 2026): Instant =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, ZONE).toInstant()

    fun millis(month: Int, day: Int, hour: Int = 9, minute: Int = 0, year: Int = 2026): Long =
        at(month, day, hour, minute, year).toEpochMilli()

    fun task(
        id: Long,
        title: String,
        dueAt: Long?,
        allDay: Boolean = true,
        kind: TaskKind = TaskKind.TASK,
        category: Category = Category.OTHER,
        recurrence: String? = null,
        importance: Int = Importance.NORMAL,
        leadMinutes: Int = 0,
    ) = Task(
        id = id,
        title = title,
        kind = kind,
        category = category,
        importance = importance,
        dueAt = dueAt,
        allDay = allDay,
        recurrence = recurrence,
        leadMinutes = leadMinutes,
        createdAt = 1,
        updatedAt = 100 + id,
    )

    val RENT = task(12, "Pay rent", millis(10, 5), kind = TaskKind.BILL, category = Category.BILLS, recurrence = "MONTHLY:5")
    val ELECTRICITY = task(15, "Electricity bill", millis(10, 10), kind = TaskKind.BILL, category = Category.BILLS)
    val LIC = task(18, "LIC premium", millis(10, 20), kind = TaskKind.BILL, category = Category.BILLS)
    val CURD = task(21, "Curd expires", millis(10, 7), kind = TaskKind.EXPIRY, category = Category.GROCERY)
    val WATER = task(34, "Water bill", millis(10, 15), kind = TaskKind.BILL, category = Category.BILLS)
    val PASSPORT = task(27, "Passport renewal", millis(12, 15), category = Category.DOCUMENTS)
    val COOKER = task(40, "Buy pressure cooker", null, allDay = false)

    val OPEN = listOf(RENT, ELECTRICITY, LIC, CURD, WATER, PASSPORT, COOKER)
}
