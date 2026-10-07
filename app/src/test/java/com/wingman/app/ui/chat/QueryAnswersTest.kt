package com.wingman.app.ui.chat

import com.wingman.app.ai.QueryFilter
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskStatus
import com.wingman.app.ui.chat.ChatFixtures.CURD
import com.wingman.app.ui.chat.ChatFixtures.ELECTRICITY
import com.wingman.app.ui.chat.ChatFixtures.NOW
import com.wingman.app.ui.chat.ChatFixtures.OPEN
import com.wingman.app.ui.chat.ChatFixtures.RENT
import com.wingman.app.ui.chat.ChatFixtures.ZONE
import com.wingman.app.ui.chat.ChatFixtures.millis
import com.wingman.app.ui.chat.ChatFixtures.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueryAnswersTest {

    private fun answer(filter: QueryFilter, tasks: List<Task> = OPEN) =
        QueryAnswers.answer(filter, tasks, NOW, ZONE)

    private fun titles(filter: QueryFilter) = answer(filter).rows.map { it.title }

    @Test
    fun `this week runs from today to Sunday and mentions what's late`() {
        val week = answer(QueryFilter.DUE_THIS_WEEK)
        assertEquals("Here's what's due this week:", week.heading)
        assertEquals(
            listOf(AnswerRow("Curd expires", "Today", false), AnswerRow("Electricity bill", "In 3 days", false)),
            week.rows,
        )
        assertEquals("Also overdue: Pay rent.", week.footer)
    }

    @Test
    fun `day, next week and month ranges`() {
        assertEquals(listOf("Curd expires"), titles(QueryFilter.DUE_TODAY))
        assertEquals(listOf("Water bill"), titles(QueryFilter.DUE_NEXT_WEEK)) // Mon 12 to Sun 18 Oct
        assertEquals(listOf("Curd expires", "Electricity bill", "Water bill", "LIC premium"), titles(QueryFilter.DUE_THIS_MONTH))
    }

    @Test
    fun `overdue and all`() {
        val late = answer(QueryFilter.OVERDUE)
        assertEquals("These are running late:", late.heading)
        assertEquals(listOf(AnswerRow("Pay rent", "Overdue 2d", true)), late.rows)
        assertNull(late.footer)
        val all = titles(QueryFilter.ALL)
        assertEquals(OPEN.size, all.size)
        assertEquals("Pay rent", all.first())
        assertEquals("Buy pressure cooker", all.last()) // undated last
    }

    @Test
    fun `empty answers say so plainly`() {
        val tomorrow = answer(QueryFilter.DUE_TOMORROW)
        assertEquals("Nothing due tomorrow.", tomorrow.heading)
        assertTrue(tomorrow.rows.isEmpty())
        assertEquals("Also overdue: Pay rent.", tomorrow.footer)
        assertEquals("Nothing's overdue. Nice work.", answer(QueryFilter.OVERDUE, listOf(CURD)).heading)
        assertEquals("Your list is empty. Tell me what's coming up.", answer(QueryFilter.ALL, emptyList()).heading)
    }

    @Test
    fun `a timed task earlier today counts as today, not as late`() {
        val call = task(50, "Call the bank", millis(10, 7, 11), allDay = false)
        val today = answer(QueryFilter.DUE_TODAY, listOf(call))
        assertEquals(listOf(AnswerRow("Call the bank", "Overdue", true)), today.rows)
        assertNull(today.footer)
    }

    @Test
    fun `a snoozed task counts at its snooze time`() {
        val snoozed = ELECTRICITY.copy(status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 8, 18))
        assertEquals(listOf(AnswerRow("Electricity bill", "Tomorrow 6 PM", false)), answer(QueryFilter.DUE_TOMORROW, listOf(snoozed)).rows)
    }

    @Test
    fun `long lists are capped`() {
        val many = (1L..12L).map { task(it, "Thing $it", millis(10, 7, 20)) }
        val today = answer(QueryFilter.DUE_TODAY, many)
        assertEquals(QueryAnswers.MAX_ROWS, today.rows.size)
        assertEquals("And 2 more. See all for the full list.", today.footer)
    }

    @Test
    fun `several late tasks are summarised`() {
        val late = listOf(RENT, task(60, "Gym fees", millis(10, 1)), task(61, "Car wash", millis(10, 2)))
        // Oldest first.
        assertEquals("Also overdue: Gym fees, Car wash and 1 more.", answer(QueryFilter.DUE_TODAY, late).footer)
        assertEquals("Also overdue: Car wash and Pay rent.", answer(QueryFilter.DUE_TODAY, late.take(1) + late.last()).footer)
    }
}
