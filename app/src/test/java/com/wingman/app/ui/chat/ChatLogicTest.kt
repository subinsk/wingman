package com.wingman.app.ui.chat

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.QueryFilter
import com.wingman.app.ai.TaskChanges
import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.TaskStatus
import com.wingman.app.ui.chat.ChatFixtures.COOKER
import com.wingman.app.ui.chat.ChatFixtures.CURD
import com.wingman.app.ui.chat.ChatFixtures.ELECTRICITY
import com.wingman.app.ui.chat.ChatFixtures.LIC
import com.wingman.app.ui.chat.ChatFixtures.NOW
import com.wingman.app.ui.chat.ChatFixtures.OPEN
import com.wingman.app.ui.chat.ChatFixtures.RENT
import com.wingman.app.ui.chat.ChatFixtures.ZONE
import com.wingman.app.ui.chat.ChatFixtures.millis
import com.wingman.app.ui.chat.ChatFixtures.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ChatLogicTest {

    @Test
    fun `the context carries now in the device zone and the open tasks, most pressing first`() {
        val done = task(99, "Old thing", millis(10, 1)).copy(status = TaskStatus.DONE)
        val context = buildParseContext(OPEN + done, NOW.atZone(ZONE))
        assertEquals(NOW.atZone(ZONE), context.now)
        assertEquals(OPEN.size, context.activeTasks.size)
        assertEquals(RENT.id, context.activeTasks.first().id) // overdue first
        assertFalse(context.activeTasks.any { it.id == 99L })
        val ref = context.activeTasks.first { it.id == ELECTRICITY.id }
        assertEquals(ELECTRICITY.dueAt, ref.dueAt)
        assertTrue(ref.allDay)
    }

    @Test
    fun `the context is capped at 40 tasks`() {
        val many = (1L..60L).map { task(it, "Task $it", millis(11, 1) + it * 60_000) }
        val urgent = task(100, "Urgent", millis(10, 3))
        val context = buildParseContext(many + urgent, NOW.atZone(ZONE))
        assertEquals(CONTEXT_TASK_LIMIT, context.activeTasks.size)
        assertEquals(100L, context.activeTasks.first().id)
    }

    @Test
    fun `a clarify answer carries the question`() {
        assertEquals("paid rent", clarifiedInput("paid rent", null))
        assertEquals(
            "the water one (you asked: Which bill do you mean?)",
            clarifiedInput("the water one", "Which bill do you mean?"),
        )
        assertEquals(
            "bill paid - the water one (you asked: Which bill do you mean?)",
            clarifiedInput("the water one", "Which bill do you mean?", "bill paid"),
        )
    }

    @Test
    fun `log entries`() {
        assertEquals("saved:complete_task#12", logEntry("saved", AiAction.CompleteTask(12)))
        assertEquals("cancelled:delete_task#4", logEntry("cancelled", AiAction.DeleteTask(4)))
        assertEquals("saved:create_task#7", logEntry("saved", create(), 7))
        assertEquals("answered:query", "answered:" + AiAction.Query(QueryFilter.ALL).wireType())
        assertEquals("pending:create_task", logEntry("pending", create()))
    }

    private fun create() = AiAction.CreateTask("X", TaskKind.TASK, Category.OTHER, 2, null, null, null, null, null)

    @Test
    fun `moving the date keeps the time of day`() {
        val timed = ELECTRICITY.copy(dueAt = millis(10, 10, 18), allDay = false)
        val moved = timed.withAiChanges(TaskChanges(due = LocalDate.of(2026, 11, 3)), NOW, ZONE)!!
        assertEquals(millis(11, 3, 18), moved.dueAt)
        assertFalse(moved.allDay)
        assertEquals(NOW.toEpochMilli(), moved.updatedAt)
    }

    @Test
    fun `a time on an all-day task makes it timed`() {
        val moved = ELECTRICITY.withAiChanges(TaskChanges(time = LocalTime.of(18, 0)), NOW, ZONE)!!
        assertEquals(millis(10, 10, 18), moved.dueAt)
        assertFalse(moved.allDay)
    }

    @Test
    fun `a time on an undated task means today`() {
        val moved = COOKER.withAiChanges(TaskChanges(time = LocalTime.of(18, 0)), NOW, ZONE)!!
        assertEquals(millis(10, 7, 18), moved.dueAt)
    }

    @Test
    fun `a monthly task moved to the 3rd follows the date`() {
        val moved = RENT.withAiChanges(TaskChanges(due = LocalDate.of(2026, 11, 3)), NOW, ZONE)!!
        assertEquals(millis(11, 3), moved.dueAt)
        assertEquals("MONTHLY:3", moved.recurrence)
    }

    @Test
    fun `a new rule keeps a date that fits, or moves to its first date`() {
        val weekly = CURD.withAiChanges(TaskChanges(recurrence = "WEEKLY:SAT"), NOW, ZONE)!!
        assertEquals(millis(10, 10), weekly.dueAt) // Wed 7 Oct → Sat 10 Oct
        val monthly = ELECTRICITY.withAiChanges(TaskChanges(recurrence = "MONTHLY:10"), NOW, ZONE)!!
        assertEquals(millis(10, 10), monthly.dueAt)
        assertEquals("MONTHLY:10", monthly.recurrence)
    }

    @Test
    fun `importance and kind changes, and the lead time follows the kind`() {
        val important = LIC.withAiChanges(TaskChanges(importance = Importance.HIGH), NOW, ZONE)!!
        assertEquals(Importance.HIGH, important.importance)
        val bill = COOKER.copy(leadMinutes = 0).withAiChanges(TaskChanges(kind = TaskKind.BILL), NOW, ZONE)!!
        assertEquals(3 * 1440, bill.leadMinutes)
        val lead = LIC.withAiChanges(TaskChanges(leadDays = 7), NOW, ZONE)!!
        assertEquals(7 * 1440, lead.leadMinutes)
    }

    @Test
    fun `moving a snoozed task clears the snooze`() {
        val snoozed = ELECTRICITY.copy(status = TaskStatus.SNOOZED, snoozedUntil = millis(10, 8))
        val moved = snoozed.withAiChanges(TaskChanges(due = LocalDate.of(2026, 10, 20)), NOW, ZONE)!!
        assertEquals(TaskStatus.ACTIVE, moved.status)
        assertNull(moved.snoozedUntil)
    }

    @Test
    fun `changes that don't validate give null`() {
        assertNull(LIC.withAiChanges(TaskChanges(recurrence = "MONTHLY:05"), NOW, ZONE))
        assertNull(LIC.withAiChanges(TaskChanges(title = "  "), NOW, ZONE))
    }
}
