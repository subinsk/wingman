package com.wingman.app.ui.chat

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.TaskChanges
import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.TaskKind
import com.wingman.app.ui.chat.ChatFixtures.CURD
import com.wingman.app.ui.chat.ChatFixtures.ELECTRICITY
import com.wingman.app.ui.chat.ChatFixtures.LIC
import com.wingman.app.ui.chat.ChatFixtures.NOW
import com.wingman.app.ui.chat.ChatFixtures.RENT
import com.wingman.app.ui.chat.ChatFixtures.ZONE
import com.wingman.app.ui.chat.ChatFixtures.millis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class CardTextTest {

    private fun create(
        title: String = "Mobile recharge",
        kind: TaskKind = TaskKind.BILL,
        category: Category = Category.BILLS,
        importance: Int = Importance.NORMAL,
        due: LocalDate? = LocalDate.of(2026, 10, 20),
        time: LocalTime? = null,
        recurrence: String? = "MONTHLY:20",
        leadDays: Int? = 1,
        notes: String? = null,
    ) = AiAction.CreateTask(title, kind, category, importance, due, time, recurrence, leadDays, notes)

    @Test
    fun `the mockup's recharge card`() {
        val card = CardText.create(create(), NOW, ZONE)
        assertEquals("Mobile recharge", card.title)
        assertEquals(
            listOf(
                CardRow("Repeats", "Every month on the 20th"),
                CardRow("Next due", "Tue 20 Oct"),
                CardRow("Remind me", "1 day before, 9 AM"),
                CardRow("Category", "Bills"),
                CardRow("Type", "Bill"),
            ),
            card.rows,
        )
        assertFalse(card.pastDue)
    }

    @Test
    fun `a plain timed task shows only what matters`() {
        val card = CardText.create(
            create("Dentist appointment", TaskKind.TASK, Category.HEALTH, due = LocalDate.of(2026, 10, 14),
                time = LocalTime.of(16, 30), recurrence = null, leadDays = null),
            NOW,
            ZONE,
        )
        assertEquals(
            listOf(
                CardRow("Due", "Wed 14 Oct, 4:30 PM"),
                CardRow("Remind me", "At due time"),
                CardRow("Category", "Health"),
            ),
            card.rows,
        )
    }

    @Test
    fun `a past due date is flagged in red`() {
        val card = CardText.create(create(due = LocalDate.of(2026, 10, 5), recurrence = null), NOW, ZONE)
        assertTrue(card.pastDue)
        assertEquals(CardRow("Due", "Mon 5 Oct (already passed)", warn = true), card.rows.first { it.label == "Due" })
    }

    @Test
    fun `all-day today isn't past`() {
        val card = CardText.create(create(due = LocalDate.of(2026, 10, 7), recurrence = null), NOW, ZONE)
        assertFalse(card.pastDue)
    }

    @Test
    fun `no date means no reminder row`() {
        val card = CardText.create(create("Buy pressure cooker", TaskKind.TASK, Category.PERSONAL, due = null,
            recurrence = null, leadDays = null, importance = Importance.LOW, notes = " the 5 litre one "), NOW, ZONE)
        assertEquals(
            listOf(
                CardRow("Due", "No date"),
                CardRow("Category", "Personal"),
                CardRow("Importance", "Low"),
                CardRow("Notes", "the 5 litre one"),
            ),
            card.rows,
        )
    }

    @Test
    fun `the lead time defaults by kind when the model didn't say`() {
        val card = CardText.create(create(leadDays = null), NOW, ZONE)
        assertEquals("3 days before, 9 AM", card.rows.first { it.label == "Remind me" }.value)
    }

    @Test
    fun `a repeating task without a date gets its first occurrence`() {
        val action = create(due = null, recurrence = "MONTHLY:20")
        assertEquals(LocalDate.of(2026, 10, 20), action.effectiveDue(LocalDate.of(2026, 10, 7)))
        assertEquals("Tue 20 Oct", CardText.create(action, NOW, ZONE).rows.first { it.label == "Next due" }.value)
    }

    @Test
    fun `remind text`() {
        assertEquals("On the day, 9 AM", CardText.remindText(0, allDay = true))
        assertEquals("At due time", CardText.remindText(0, allDay = false))
        assertEquals("1 hour before", CardText.remindText(60, allDay = false))
        assertEquals("1 week before, 9 AM", CardText.remindText(7 * 1440, allDay = true))
        assertEquals("2 days before", CardText.remindText(2 * 1440, allDay = false))
    }

    @Test
    fun `edit prefills every field of the form`() {
        val form = create(importance = Importance.HIGH, notes = "Jio").toForm(LocalDate.of(2026, 10, 7))
        assertEquals("Mobile recharge", form.title)
        assertEquals(TaskKind.BILL, form.kind)
        assertEquals(Category.BILLS, form.category)
        assertEquals(Importance.HIGH, form.importance)
        assertEquals(LocalDate.of(2026, 10, 20), form.dueDate)
        assertNull(form.dueTime)
        assertEquals(Recurrence.Monthly(20), form.recurrence)
        assertEquals(1440, form.leadMinutes)
        assertTrue(form.leadOverridden)
        assertEquals("Jio", form.notes)
        // Without a lead from the model, the form keeps following the kind's default.
        assertFalse(create(leadDays = null).toForm(LocalDate.of(2026, 10, 7)).leadOverridden)
    }

    @Test
    fun `complete card`() {
        val card = CardText.complete(RENT, NOW, ZONE)
        assertEquals("Mark “Pay rent” done?", card.question)
        assertEquals("This one's 2 days late; I'll line up the next.", card.detail)
        assertEquals("Mark done", card.confirm)
        assertEquals("It's due in 3 days.", CardText.complete(ELECTRICITY, NOW, ZONE).detail)
        assertEquals("It's due today.", CardText.complete(CURD, NOW, ZONE).detail)
    }

    @Test
    fun `snooze card`() {
        val friday = CardText.snooze(ELECTRICITY, LocalDateTime.of(2026, 10, 9, 9, 0), NOW, ZONE)
        assertEquals("Snooze “Electricity bill” until Fri 9 AM?", friday.question)
        assertFalse(friday.warn)
        assertEquals(
            "Snooze “Pay rent” until tomorrow 6 PM?",
            CardText.snooze(RENT, LocalDateTime.of(2026, 10, 8, 18, 0), NOW, ZONE).question,
        )
        val past = CardText.snooze(RENT, LocalDateTime.of(2026, 10, 7, 9, 0), NOW, ZONE)
        assertTrue(past.warn)
        assertEquals("That time has already passed.", past.detail)
    }

    @Test
    fun `update card moving the date`() {
        val card = CardText.update(ELECTRICITY, TaskChanges(due = LocalDate.of(2026, 11, 3)), NOW, ZONE)
        assertEquals("Move “Electricity bill” to 3 Nov?", card.question)
        assertEquals("Move it", card.confirm)
        val timed = ELECTRICITY.copy(dueAt = millis(10, 10, 18), allDay = false)
        assertEquals(
            "Move “Electricity bill” to 3 Nov, 6 PM?",
            CardText.update(timed, TaskChanges(due = LocalDate.of(2026, 11, 3)), NOW, ZONE).question,
        )
        assertEquals(
            "Move “Electricity bill” to 10 Oct, 7 PM?",
            CardText.update(ELECTRICITY, TaskChanges(time = LocalTime.of(19, 0)), NOW, ZONE).question,
        )
        assertEquals(
            "Move “Electricity bill” to 3 Jan 2027?",
            CardText.update(ELECTRICITY, TaskChanges(due = LocalDate.of(2027, 1, 3)), NOW, ZONE).question,
        )
    }

    @Test
    fun `update card with other changes lists them`() {
        val card = CardText.update(LIC, TaskChanges(importance = Importance.HIGH), NOW, ZONE)
        assertEquals("Update “LIC premium”?", card.question)
        assertEquals(listOf(CardRow("Importance", "High")), card.rows)
        val both = CardText.update(LIC, TaskChanges(due = LocalDate.of(2026, 10, 25), recurrence = "MONTHLY:25"), NOW, ZONE)
        assertEquals(listOf(CardRow("Due", "25 Oct"), CardRow("Repeats", "Every month on the 25th")), both.rows)
    }

    @Test
    fun `moving into the past warns`() {
        val card = CardText.update(ELECTRICITY, TaskChanges(due = LocalDate.of(2026, 10, 1)), NOW, ZONE)
        assertTrue(card.warn)
    }

    @Test
    fun `delete card always asks`() {
        val card = CardText.delete(CURD)
        assertEquals("Delete “Curd expires”?", card.question)
        assertEquals("This can't be undone.", card.detail)
        assertTrue(card.destructive)
    }

    @Test
    fun `when phrases`() {
        val nine = LocalTime.of(9, 0)
        assertEquals("today 9 AM", CardText.whenPhrase(LocalDate.of(2026, 10, 7), nine, NOW, ZONE))
        assertEquals("tomorrow 9 AM", CardText.whenPhrase(LocalDate.of(2026, 10, 8), nine, NOW, ZONE))
        assertEquals("Tue 9:30 AM", CardText.whenPhrase(LocalDate.of(2026, 10, 13), LocalTime.of(9, 30), NOW, ZONE))
        assertEquals("Wed 14 Oct, 9 AM", CardText.whenPhrase(LocalDate.of(2026, 10, 14), nine, NOW, ZONE))
    }
}
