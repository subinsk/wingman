package com.wingman.app.data

import com.wingman.app.domain.Completion
import com.wingman.app.domain.Task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestorePlanTest {

    private val now = 1_800_000_000_000L

    private fun task(id: Long, title: String, createdAt: Long, lastRemindedAt: Long? = null) =
        Task(id = id, title = title, createdAt = createdAt, updatedAt = createdAt + 1, lastRemindedAt = lastRemindedAt)

    private fun log(at: Long, text: String) = LogEntry(at, text, null, true, null)

    // The phone has rent and milk; the backup has rent (same task), milk renamed, and a new passport task.
    private val here = listOf(task(1, "Pay rent", 100), task(2, "Buy milk", 200))
    private val backup = DataSnapshot(
        tasks = listOf(
            task(11, "Pay rent", 100),
            task(12, "Buy oat milk", 200),
            task(13, "Renew passport", 300, lastRemindedAt = 50),
        ),
        completions = listOf(
            Completion(1, 11, 150, 100),
            Completion(2, 13, 350, 300),
            Completion(3, 13, 360, 300),
        ),
        actionLog = listOf(log(10, "pay rent"), log(20, "renew passport")),
    )

    @Test
    fun `merge skips tasks already here by createdAt and title, with their history`() {
        val plan = planRestore(here, emptyList(), backup, RestoreMode.MERGE, now)
        assertEquals(listOf(12L, 13L), plan.tasks.map { it.id })
        assertEquals(1, plan.tasksSkipped)
        assertEquals(listOf(2L, 3L), plan.completions.map { it.id })
        assertFalse(plan.keepIds)
        assertFalse(plan.replaceLog)
    }

    @Test
    fun `merge matches titles ignoring surrounding spaces only`() {
        val plan = planRestore(here, emptyList(), backup.copy(tasks = listOf(task(11, "  Pay rent ", 100), task(14, "pay rent", 100))), RestoreMode.MERGE, now)
        assertEquals(listOf(14L), plan.tasks.map { it.id })
    }

    @Test
    fun `merge into an empty phone adds everything`() {
        val plan = planRestore(emptyList(), emptyList(), backup, RestoreMode.MERGE, now)
        assertEquals(3, plan.tasks.size)
        assertEquals(3, plan.completions.size)
        assertEquals(0, plan.tasksSkipped)
        assertEquals(2, plan.actionLog.size)
    }

    @Test
    fun `merging the same backup twice adds nothing the second time`() {
        val first = planRestore(here, emptyList(), backup, RestoreMode.MERGE, now)
        val afterFirst = here + first.tasks
        val second = planRestore(afterFirst, first.actionLog, backup, RestoreMode.MERGE, now)
        assertTrue(second.tasks.isEmpty())
        assertTrue(second.completions.isEmpty())
        assertTrue(second.actionLog.isEmpty())
        assertEquals(3, second.tasksSkipped)
    }

    @Test
    fun `duplicates inside the backup itself go in once`() {
        val doubled = backup.copy(tasks = backup.tasks + task(21, "Renew passport", 300))
        val plan = planRestore(emptyList(), emptyList(), doubled, RestoreMode.MERGE, now)
        assertEquals(listOf(11L, 12L, 13L), plan.tasks.map { it.id })
        assertEquals(1, plan.tasksSkipped)
    }

    @Test
    fun `merge adds only new action log rows`() {
        val plan = planRestore(here, listOf(log(10, "pay rent")), backup, RestoreMode.MERGE, now)
        assertEquals(listOf("renew passport"), plan.actionLog.map { it.inputText })
    }

    @Test
    fun `replace takes the whole backup with its ids`() {
        val plan = planRestore(here, listOf(log(1, "old")), backup, RestoreMode.REPLACE, now)
        assertEquals(listOf(11L, 12L, 13L), plan.tasks.map { it.id })
        assertEquals(3, plan.completions.size)
        assertTrue(plan.keepIds)
        assertEquals(0, plan.tasksSkipped)
        assertTrue(plan.replaceLog)
        assertEquals(2, plan.actionLog.size)
    }

    @Test
    fun `replace keeps the current action log when the backup has none`() {
        val plan = planRestore(here, listOf(log(1, "old")), backup.copy(actionLog = null), RestoreMode.REPLACE, now)
        assertFalse(plan.replaceLog)
        assertTrue(plan.actionLog.isEmpty())
    }

    @Test
    fun `restored tasks count as reminded now, so old misses aren't all caught up at once`() {
        for (mode in RestoreMode.entries) {
            val plan = planRestore(emptyList(), emptyList(), backup, mode, now)
            assertTrue(plan.tasks.all { it.lastRemindedAt == now })
        }
    }

    @Test
    fun `history for a task that isn't restored is dropped`() {
        val orphan = backup.copy(completions = backup.completions + Completion(9, 99, 1, null))
        val plan = planRestore(emptyList(), emptyList(), orphan, RestoreMode.REPLACE, now)
        assertFalse(plan.completions.any { it.taskId == 99L })
    }

    @Test
    fun `replace unlinks suggestions from their tasks, merge leaves them linked`() {
        // B7: replace deletes every task and reuses ids, so suggestions.taskId is cleared in the same transaction.
        assertTrue(planRestore(here, emptyList(), backup, RestoreMode.REPLACE, now).unlinkSuggestions)
        assertTrue(planRestore(emptyList(), emptyList(), DataSnapshot(emptyList(), emptyList(), null), RestoreMode.REPLACE, now).unlinkSuggestions)
        assertFalse(planRestore(here, emptyList(), backup, RestoreMode.MERGE, now).unlinkSuggestions)
    }
}
