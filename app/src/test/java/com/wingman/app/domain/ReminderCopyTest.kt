package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderCopyTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")

    private fun instant(m: Int, d: Int, h: Int = 9, min: Int = 0): Instant =
        ZonedDateTime.of(2026, m, d, h, min, 0, 0, kolkata).toInstant()

    private fun millis(m: Int, d: Int, h: Int = 9, min: Int = 0) = instant(m, d, h, min).toEpochMilli()

    private fun task(
        title: String,
        kind: TaskKind = TaskKind.TASK,
        category: Category = Category.OTHER,
        importance: Int = Importance.NORMAL,
        dueAt: Long?,
        allDay: Boolean = false,
    ) = Task(
        id = 1, title = title, kind = kind, category = category, importance = importance,
        dueAt = dueAt, allDay = allDay, createdAt = 0, updatedAt = 0,
    )

    private fun copy(task: Task, now: Instant) = reminderCopy(task, now, kolkata)

    @Test
    fun `overdue bill - the mockup's line`() {
        val rent = task("Pay rent", TaskKind.BILL, Category.BILLS, Importance.HIGH, millis(10, 5), allDay = true)
        assertEquals(
            ReminderCopy(
                "Rent is 2 days late",
                "It was due Mon 5 Oct. Pay it today and I'll stop nagging, promise.",
                ReminderChannel.URGENT,
            ),
            copy(rent, instant(10, 7)),
        )
        assertEquals("Rent is 1 day late", copy(rent, instant(10, 6)).title)
    }

    @Test
    fun `a bill title that doesn't convert keeps the title`() {
        val netflix = task("Netflix", TaskKind.BILL, dueAt = millis(10, 5), allDay = true)
        assertEquals("Netflix · 2 days late", copy(netflix, instant(10, 7)).title)
        assertEquals("Netflix · due tomorrow", copy(netflix, instant(10, 4)).title)
    }

    @Test
    fun `bill due in a few days`() {
        val bill = task("Electricity bill", TaskKind.BILL, Category.BILLS, dueAt = millis(10, 10), allDay = true)
        val result = copy(bill, instant(10, 7))
        assertEquals("Electricity bill is due in 3 days", result.title)
        assertEquals("It's due Sat 10 Oct. Pay it early and it's one less thing.", result.body)
        assertEquals(ReminderChannel.REMINDERS, result.channel)
        assertEquals("Electricity bill is due today", copy(bill, instant(10, 10)).title)
        assertEquals("Electricity bill is due tomorrow", copy(bill, instant(10, 9, 20)).title)
    }

    @Test
    fun `timed bill at its time and later that day`() {
        val bill = task("Pay the water bill", TaskKind.BILL, dueAt = millis(10, 7, 18))
        assertEquals("Water bill is due now", copy(bill, instant(10, 7, 18)).title)
        assertEquals("Water bill is due at 6 PM", copy(bill, instant(10, 7, 12)).title)
        val late = copy(bill, instant(10, 7, 19))
        assertEquals("Water bill was due at 6 PM", late.title)
        assertEquals(ReminderChannel.URGENT, late.channel)
    }

    @Test
    fun `expiry tonight - the mockup's second card, generic`() {
        val curd = task("Curd expires", TaskKind.EXPIRY, Category.GROCERY, dueAt = millis(10, 7, 21))
        assertEquals(
            ReminderCopy("Curd expires tonight", "Into tonight's dinner, maybe?", ReminderChannel.REMINDERS),
            copy(curd, instant(10, 7, 8)),
        )
        assertEquals("Curd expires tomorrow", copy(curd, instant(10, 6, 21)).title)
        assertEquals("Curd expired yesterday", copy(curd, instant(10, 8, 9)).title)
    }

    @Test
    fun `non-food expiry doesn't suggest dinner`() {
        val pass = task("Gym pass", TaskKind.EXPIRY, Category.PERSONAL, dueAt = millis(10, 7), allDay = true)
        assertEquals(
            ReminderCopy("Gym pass expires today", "Sort it out today if you still need it.", ReminderChannel.REMINDERS),
            copy(pass, instant(10, 7)),
        )
    }

    @Test
    fun `documents due in 30 days`() {
        val insurance = task("Bike insurance renewal", category = Category.DOCUMENTS, dueAt = millis(11, 6), allDay = true)
        val result = copy(insurance, instant(10, 7))
        assertEquals("Bike insurance renewal · due in 30 days", result.title)
        assertEquals(
            "It's due Fri 6 Nov. Paperwork always takes longer than it looks, so no harm starting early.",
            result.body,
        )
    }

    @Test
    fun `plain task at its time`() {
        val plumber = task("Call the plumber", category = Category.PERSONAL, dueAt = millis(10, 7, 18))
        assertEquals(
            ReminderCopy("Call the plumber", "Right on time. Tap Done when it's handled.", ReminderChannel.REMINDERS),
            copy(plumber, instant(10, 7, 18)),
        )
        // A few minutes early or late is still "now", not overdue.
        assertEquals("Right on time. Tap Done when it's handled.", copy(plumber, instant(10, 7, 17, 57)).body)
        assertEquals(ReminderChannel.REMINDERS, copy(plumber, instant(10, 7, 18, 10)).channel)
        assertEquals("Call the plumber · was due at 6 PM", copy(plumber, instant(10, 7, 18, 30)).title)
    }

    @Test
    fun `plain task ahead of time and overdue`() {
        val mom = task("Call mom", dueAt = millis(10, 11), allDay = true)
        assertEquals("Call mom · in 4 days", copy(mom, instant(10, 7)).title)
        assertEquals("Coming up tomorrow. Just a heads-up.", copy(mom, instant(10, 10)).body)
        val late = copy(mom, instant(10, 13))
        assertEquals("Call mom · 2 days late", late.title)
        assertEquals("It was due Sun 11 Oct. Tick it off today and I'll stop nagging, promise.", late.body)
    }

    @Test
    fun `importance 3 is always urgent`() {
        val visa = task("Visa appointment", importance = Importance.HIGH, dueAt = millis(10, 20))
        assertEquals(ReminderChannel.URGENT, reminderChannel(visa, instant(10, 7), kolkata))
        assertEquals(ReminderChannel.REMINDERS, reminderChannel(visa.copy(importance = 2), instant(10, 7), kolkata))
    }

    @Test
    fun `undated task has a plain nudge`() {
        assertEquals("Just a nudge. Tap Done when it's handled.", copy(task("Read a book", dueAt = null), instant(10, 7)).body)
    }

    @Test
    fun `copy is deterministic`() {
        val rent = task("Pay rent", TaskKind.BILL, dueAt = millis(10, 5), allDay = true)
        assertEquals(copy(rent, instant(10, 7)), copy(rent, instant(10, 7)))
    }

    @Test
    fun `bill subjects`() {
        assertEquals("Rent", billSubject("Pay rent"))
        assertEquals("Rent", billSubject("  pay   rent "))
        assertEquals("Electricity bill", billSubject("Pay the electricity bill"))
        assertEquals("Water bill", billSubject("water bill"))
        assertEquals("Car EMI", billSubject("Car EMI"))
        assertNull(billSubject("Netflix"))
        assertNull(billSubject("Pay"))
        assertNull(billSubject(""))
    }

    @Test
    fun `expiry subjects`() {
        assertEquals("Curd", expirySubject("Curd expires"))
        assertEquals("Milk", expirySubject("milk"))
        assertEquals("Passport", expirySubject("Passport expiry"))
        assertEquals("Expires", expirySubject("Expires"))
        assertNull(expirySubject("Use up the curd"))
        assertNull(expirySubject(""))
    }
}
