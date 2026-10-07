package com.wingman.app.ui.tasks

import com.wingman.app.domain.Category
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZonedDateTime

class TaskFormTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    /** Wednesday. */
    private val today = LocalDate.of(2026, 10, 7)

    @Test
    fun `new form is blank with an optional prefilled title`() {
        assertEquals("", TaskForm.new().title)
        assertEquals("pay rent on the 5th", TaskForm.new("pay rent on the 5th").title)
        assertEquals(0, TaskForm.new().leadMinutes)
    }

    @Test
    fun `lead time follows kind and category until overridden`() {
        val bill = TaskForm.new().withKind(TaskKind.BILL)
        assertEquals(Category.BILLS, bill.category) // bills filed under Other move to Bills
        assertEquals(3 * 24 * 60, bill.leadMinutes)
        assertEquals(30 * 24 * 60, bill.withCategory(Category.DOCUMENTS).leadMinutes)

        val overridden = bill.withLead(60)
        assertTrue(overridden.leadOverridden)
        assertEquals(60, overridden.withKind(TaskKind.EXPIRY).leadMinutes)
    }

    @Test
    fun `a bill keeps a category the user already picked`() {
        val form = TaskForm.new().withCategory(Category.HEALTH).withKind(TaskKind.BILL)
        assertEquals(Category.HEALTH, form.category)
    }

    @Test
    fun `picking monthly with no date suggests today and the day follows the due date`() {
        val monthly = TaskForm.new().withRepeat(RepeatKind.MONTHLY, today)
        assertEquals(Recurrence.Monthly(7), monthly.recurrence)
        assertEquals(today, monthly.dueDate)

        val on31 = monthly.withDueDate(LocalDate.of(2026, 10, 31))
        assertEquals(Recurrence.Monthly(31), on31.recurrence)
        assertEquals("MONTHLY:31", on31.toDraft().recurrence)
    }

    @Test
    fun `picking a rule keeps a due date that already fits`() {
        val form = TaskForm.new().withDueDate(LocalDate.of(2026, 10, 5)).withRepeat(RepeatKind.MONTHLY, today)
        // Past but matching: you're logging rent that's already late.
        assertEquals(LocalDate.of(2026, 10, 5), form.dueDate)
        assertEquals(Recurrence.Monthly(5), form.recurrence)
    }

    @Test
    fun `last day of the month moves the date to the month's end`() {
        val form = TaskForm.new().withDueDate(LocalDate.of(2026, 10, 20))
            .withRepeat(RepeatKind.MONTHLY, today)
            .withMonthlyLast(true, today)
        assertEquals(Recurrence.MonthlyLast, form.recurrence)
        assertEquals(LocalDate.of(2026, 10, 31), form.dueDate)
        // And back to "on the Nth", using the (now moved) due date's day.
        assertEquals(Recurrence.Monthly(31), form.withMonthlyLast(false, today).recurrence)
    }

    @Test
    fun `weekly starts on the due date's weekday and suggests the next chosen day`() {
        val weekly = TaskForm.new().withRepeat(RepeatKind.WEEKLY, today)
        assertEquals(Recurrence.Weekly(setOf(DayOfWeek.WEDNESDAY)), weekly.recurrence)

        // Add Monday, drop Wednesday: the due date moves to the next Monday.
        val monday = weekly.withWeekdayToggled(DayOfWeek.MONDAY, today).withWeekdayToggled(DayOfWeek.WEDNESDAY, today)
        assertEquals(Recurrence.Weekly(setOf(DayOfWeek.MONDAY)), monday.recurrence)
        assertEquals(LocalDate.of(2026, 10, 12), monday.dueDate)
    }

    @Test
    fun `the last weekday can't be turned off`() {
        val weekly = TaskForm.new().withRepeat(RepeatKind.WEEKLY, today)
        assertEquals(weekly, weekly.withWeekdayToggled(DayOfWeek.WEDNESDAY, today))
    }

    @Test
    fun `a single-day weekly rule follows the due date, a multi-day one doesn't`() {
        val single = TaskForm.new().withRepeat(RepeatKind.WEEKLY, today).withDueDate(LocalDate.of(2026, 10, 9))
        assertEquals(Recurrence.Weekly(setOf(DayOfWeek.FRIDAY)), single.recurrence)

        val multi = single.withWeekdayToggled(DayOfWeek.MONDAY, today).withDueDate(LocalDate.of(2026, 10, 14))
        assertEquals(Recurrence.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)), multi.recurrence)
    }

    @Test
    fun `yearly follows the due date`() {
        val yearly = TaskForm.new().withDueDate(LocalDate.of(2027, 3, 15)).withRepeat(RepeatKind.YEARLY, today)
        assertEquals(Recurrence.Yearly(MonthDay.of(3, 15)), yearly.recurrence)
        assertEquals(Recurrence.Yearly(MonthDay.of(2, 29)), yearly.withDueDate(LocalDate.of(2028, 2, 29)).recurrence)
    }

    @Test
    fun `a past due date that doesn't fit the rule moves to the first fit from today`() {
        val form = TaskForm.new().withDueDate(LocalDate.of(2026, 9, 1))
            .withRepeat(RepeatKind.MONTHLY, today)
            .withMonthlyLast(true, today)
        // 1 Sep fits "on the 1st" but not "last day"; the first last-day from today is 31 Oct, not 30 Sep.
        assertEquals(LocalDate.of(2026, 10, 31), form.dueDate)
    }

    @Test
    fun `none clears the rule but keeps the date`() {
        val form = TaskForm.new().withRepeat(RepeatKind.DAILY, today).withRepeat(RepeatKind.NONE, today)
        assertNull(form.recurrence)
        assertEquals(today, form.dueDate)
        assertEquals(RepeatKind.NONE, form.repeatKind)
    }

    @Test
    fun `clearing the date clears the time`() {
        val form = TaskForm.new().withDueDate(today).withDueTime(LocalTime.of(18, 0)).withDueDate(null)
        assertNull(form.dueDate)
        assertNull(form.dueTime)
        assertNull(form.toDraft().dueTime)
    }

    @Test
    fun `editing loads a stored task`() {
        val due = ZonedDateTime.of(2026, 10, 7, 18, 0, 0, 0, kolkata).toInstant().toEpochMilli()
        val task = Task(
            id = 3, title = "Call the plumber", kind = TaskKind.TASK, category = Category.PERSONAL,
            dueAt = due, allDay = false, recurrence = "WEEKLY:MON,THU", leadMinutes = 60,
            notes = "Kitchen tap", createdAt = 0, updatedAt = 0,
        )
        val form = TaskForm.from(task, kolkata)
        assertEquals(today, form.dueDate)
        assertEquals(LocalTime.of(18, 0), form.dueTime)
        assertEquals(RepeatKind.WEEKLY, form.repeatKind)
        assertTrue(form.leadOverridden)
        assertEquals("Kitchen tap", form.notes)

        val allDay = TaskForm.from(task.copy(allDay = true, leadMinutes = 0, recurrence = null), kolkata)
        assertNull(allDay.dueTime)
        assertFalse(allDay.leadOverridden)
    }

    @Test
    fun `re-picking a clamped month-end date keeps the monthly rule`() {
        // A MONTHLY:31 task now due 30 Nov; picking 30 Nov again (or 31 Dec) must not turn it into the 30th.
        val form = TaskForm(dueDate = LocalDate.of(2026, 11, 30), recurrence = Recurrence.Monthly(31))
        assertEquals(Recurrence.Monthly(31), form.withDueDate(LocalDate.of(2026, 11, 30)).recurrence)
        assertEquals(Recurrence.Monthly(31), form.withDueDate(LocalDate.of(2026, 12, 31)).recurrence)
        assertEquals(Recurrence.Monthly(31), form.withDueDate(LocalDate.of(2027, 2, 28)).recurrence)
        // A date that doesn't fit re-derives the rule.
        assertEquals(Recurrence.Monthly(29), form.withDueDate(LocalDate.of(2026, 11, 29)).recurrence)
    }

    @Test
    fun `re-picking 28 Feb keeps a 29 Feb yearly rule`() {
        val leap = Recurrence.Yearly(MonthDay.of(2, 29))
        val form = TaskForm(dueDate = LocalDate.of(2027, 2, 28), recurrence = leap)
        assertEquals(leap, form.withDueDate(LocalDate.of(2027, 2, 28)).recurrence)
        assertEquals(leap, form.withDueDate(LocalDate.of(2028, 2, 29)).recurrence)
        // In a leap year 28 Feb doesn't fit 02-29, so the rule follows the date.
        assertEquals(Recurrence.Yearly(MonthDay.of(2, 28)), form.withDueDate(LocalDate.of(2028, 2, 28)).recurrence)
        assertEquals(Recurrence.Yearly(MonthDay.of(3, 1)), form.withDueDate(LocalDate.of(2027, 3, 1)).recurrence)
    }

    @Test
    fun `a matching date keeps a multi-day weekly rule and last-day rule`() {
        val monThu = Recurrence.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY))
        val weekly = TaskForm(dueDate = LocalDate.of(2026, 10, 8), recurrence = monThu)
        assertEquals(monThu, weekly.withDueDate(LocalDate.of(2026, 10, 12)).recurrence)
        val last = TaskForm(dueDate = LocalDate.of(2026, 10, 31), recurrence = Recurrence.MonthlyLast)
        assertEquals(Recurrence.MonthlyLast, last.withDueDate(LocalDate.of(2026, 11, 30)).recurrence)
    }

    @Test
    fun `form survives encode and decode`() {
        val form = TaskForm.new("Pay rent")
            .withKind(TaskKind.BILL)
            .withDueDate(LocalDate.of(2026, 10, 31))
            .withDueTime(LocalTime.of(18, 30))
            .withRepeat(RepeatKind.MONTHLY, today)
            .withLead(60)
            .copy(notes = "Landlord's UPI \"rent\"\nsecond line", importance = 3)
        assertEquals(form, TaskForm.decode(form.encode()))

        val weekly = TaskForm.new().withRepeat(RepeatKind.WEEKLY, today).withWeekdayToggled(DayOfWeek.MONDAY, today)
        assertEquals(weekly, TaskForm.decode(weekly.encode()))
        val blank = TaskForm.new()
        assertEquals(blank, TaskForm.decode(blank.encode()))
    }

    @Test
    fun `unreadable saved form gives null`() {
        assertNull(TaskForm.decode(""))
        assertNull(TaskForm.decode("{not json"))
        assertNull(TaskForm.decode("""{"title":"x"}"""))
    }
}
