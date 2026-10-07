package com.wingman.app.data

import com.wingman.app.domain.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class SampleTasksTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 10, 7, 14, 30, 0, 0, kolkata)

    @Test
    fun `rent is two days overdue at 9 AM local and repeats monthly on that day`() {
        val rent = SampleTasks.build(now).first { it.title == "Pay rent" }
        val due = Instant.ofEpochMilli(rent.dueAt!!).atZone(kolkata)
        assertEquals(ZonedDateTime.of(2026, 10, 5, 9, 0, 0, 0, kolkata), due)
        assertEquals("MONTHLY:5", rent.recurrence)
        assertEquals(3, rent.importance)
    }

    @Test
    fun `recurrence strings use the spec's formats`() {
        val tasks = SampleTasks.build(now).associateBy { it.title }
        // 7 Oct 2026 is a Wednesday, so +4 days is Sunday.
        assertEquals("WEEKLY:SUN", tasks.getValue("Call mom").recurrence)
        assertEquals("YEARLY:10-30", tasks.getValue("Bike insurance renewal").recurrence)
    }

    @Test
    fun `lead times come from the defaults`() {
        val tasks = SampleTasks.build(now)
        val expiry = tasks.first { it.kind == TaskKind.EXPIRY }
        assertEquals(24 * 60, expiry.leadMinutes)
        assertTrue(tasks.all { it.createdAt == now.toInstant().toEpochMilli() })
    }
}
