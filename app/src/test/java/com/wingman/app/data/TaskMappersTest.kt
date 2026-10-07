package com.wingman.app.data

import com.wingman.app.domain.Category
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.TaskSource
import com.wingman.app.domain.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskMappersTest {

    @Test
    fun `task survives a round trip through the entity`() {
        val task = Task(
            id = 12,
            title = "Pay rent",
            notes = "Landlord's UPI",
            kind = TaskKind.BILL,
            category = Category.BILLS,
            importance = 3,
            dueAt = 1_791_000_000_000,
            allDay = true,
            recurrence = "MONTHLY:5",
            leadMinutes = 4320,
            status = TaskStatus.SNOOZED,
            snoozedUntil = 1_791_003_600_000,
            createdAt = 1_790_000_000_000,
            updatedAt = 1_790_500_000_000,
            source = TaskSource.AI,
            sourceText = "pay rent on the 5th every month",
            lastRemindedAt = 1_790_600_000_000,
        )
        assertEquals(task, task.toEntity().toDomain())
    }
}
