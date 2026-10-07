package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class TaskValidationTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 10, 7, 14, 30, 0, 0, kolkata).toInstant()
    private val tomorrow = LocalDate.of(2026, 10, 8)

    private fun validate(draft: TaskDraft) = validateDraft(draft, now, kolkata)

    @Test
    fun `a plain undated task is valid`() {
        val result = validate(TaskDraft(title = "Buy milk"))
        assertTrue(result.isValid)
        assertTrue(result.warnings.isEmpty())
        assertNull(result.dueAt)
    }

    @Test
    fun `title is required and trimmed`() {
        assertEquals(setOf(DraftError.TITLE_REQUIRED), validate(TaskDraft(title = "")).errors)
        assertEquals(setOf(DraftError.TITLE_REQUIRED), validate(TaskDraft(title = "   \n")).errors)
        assertEquals("Pay rent", validate(TaskDraft(title = "  Pay rent \n")).title)
    }

    @Test
    fun `importance must be 1 to 3`() {
        assertTrue(DraftError.IMPORTANCE_OUT_OF_RANGE in validate(TaskDraft(title = "x", importance = 0)).errors)
        assertTrue(DraftError.IMPORTANCE_OUT_OF_RANGE in validate(TaskDraft(title = "x", importance = 4)).errors)
        (1..3).forEach { assertTrue(validate(TaskDraft(title = "x", importance = it)).isValid) }
    }

    @Test
    fun `recurrence must be one of the allowed rules`() {
        val bad = TaskDraft(title = "Rent", dueDate = tomorrow, recurrence = "MONTHLY:40")
        assertEquals(setOf(DraftError.INVALID_RECURRENCE), validate(bad).errors)
        assertTrue(validate(bad.copy(recurrence = "MONTHLY:8")).isValid)
    }

    @Test
    fun `a recurring task needs a due date`() {
        val draft = TaskDraft(title = "Water plants", recurrence = "DAILY")
        assertEquals(setOf(DraftError.RECURRING_NEEDS_DUE_DATE), validate(draft).errors)
    }

    @Test
    fun `several errors are reported together`() {
        val draft = TaskDraft(title = " ", importance = 9, recurrence = "SOMETIMES")
        assertEquals(DraftError.entries.toSet(), validate(draft).errors)
    }

    @Test
    fun `all-day resolves to 09 00 local and a timed task to its time`() {
        val allDay = validate(TaskDraft(title = "x", dueDate = tomorrow))
        assertEquals(ZonedDateTime.of(2026, 10, 8, 9, 0, 0, 0, kolkata).toInstant().toEpochMilli(), allDay.dueAt)
        val timed = validate(TaskDraft(title = "x", dueDate = tomorrow, dueTime = LocalTime.of(18, 30)))
        assertEquals(ZonedDateTime.of(2026, 10, 8, 18, 30, 0, 0, kolkata).toInstant().toEpochMilli(), timed.dueAt)
    }

    @Test
    fun `a past due date is a warning, not an error`() {
        val past = validate(TaskDraft(title = "Pay rent", dueDate = LocalDate.of(2026, 10, 5)))
        assertTrue(past.isValid)
        assertEquals(setOf(DraftWarning.DUE_IN_PAST), past.warnings)
    }

    @Test
    fun `earlier today counts as past for timed tasks only`() {
        val today = LocalDate.of(2026, 10, 7)
        assertEquals(
            setOf(DraftWarning.DUE_IN_PAST),
            validate(TaskDraft(title = "x", dueDate = today, dueTime = LocalTime.of(14, 0))).warnings,
        )
        // All-day today isn't past, even after its 09:00 anchor; all-day yesterday is.
        assertTrue(validate(TaskDraft(title = "x", dueDate = today)).warnings.isEmpty())
        assertEquals(
            setOf(DraftWarning.DUE_IN_PAST),
            validate(TaskDraft(title = "x", dueDate = today.minusDays(1))).warnings,
        )
        assertFalse(
            DraftWarning.DUE_IN_PAST in validate(TaskDraft(title = "x", dueDate = today, dueTime = LocalTime.of(18, 0))).warnings,
        )
    }
}
