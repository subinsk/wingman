package com.wingman.app.ui.format

import com.wingman.app.domain.Completion
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class DueFormatTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 10, 7)

    private fun millis(y: Int, m: Int, d: Int, h: Int = 9) =
        ZonedDateTime.of(y, m, d, h, 0, 0, 0, kolkata).toInstant().toEpochMilli()

    @Test
    fun `history line answers when did I last pay`() {
        val paid = Completion(taskId = 1, completedAt = millis(2026, 10, 7, 20), dueAtThen = millis(2026, 10, 5))
        assertEquals("Done Wed 7 Oct, was due Mon 5 Oct", historyLine(paid, today, kolkata))
    }

    @Test
    fun `history line without a due date or in another year`() {
        val undated = Completion(taskId = 1, completedAt = millis(2026, 10, 7), dueAtThen = null)
        assertEquals("Done Wed 7 Oct", historyLine(undated, today, kolkata))
        val lastYear = Completion(taskId = 1, completedAt = millis(2025, 12, 30), dueAtThen = millis(2025, 12, 28))
        assertEquals("Done Tue 30 Dec 2025, was due Sun 28 Dec 2025", historyLine(lastYear, today, kolkata))
    }

    @Test
    fun `done label`() {
        assertEquals("Done Wed 7 Oct", doneLabel(millis(2026, 10, 7, 23), today, kolkata))
    }
}
