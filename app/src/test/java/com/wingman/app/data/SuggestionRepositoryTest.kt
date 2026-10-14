package com.wingman.app.data

import com.wingman.app.data.db.SuggestionDao
import com.wingman.app.data.db.SuggestionEntity
import com.wingman.app.domain.Category
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.suggest.CalendarEvent
import com.wingman.app.domain.suggest.Candidate
import com.wingman.app.domain.suggest.SuggestionSource
import com.wingman.app.domain.suggest.SuggestionStatus
import com.wingman.app.suggest.SuggestionIngest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * The inbox's v3 review fixes, against an in-memory DAO that mirrors the SQL in `InsightDaos`: the form path's
 * `markAdded` claims the row (B13), undated suggestions are pruned and deduped over 14 days (B11), and a calendar scan
 * forgets moved instances before offering (B12).
 */
class SuggestionRepositoryTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private fun at(d: Int, h: Int, min: Int = 0): Instant = ZonedDateTime.of(2026, 10, d, h, min, 0, 0, kolkata).toInstant()
    private val now = at(10, 10)
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val day = Duration.ofDays(1).toMillis()

    private val dao = FakeSuggestionDao()
    private val tasks = FakeTasks()
    private val repo = SuggestionRepository(dao, tasks, clock)

    private fun bill(dueAt: Long? = at(18, 9).toEpochMilli(), title: String = "Pay Airtel bill", amount: String? = "₹499") =
        Candidate(title, TaskKind.BILL, Category.BILLS, dueAt, allDay = true, amount = amount)

    private fun row(
        key: String,
        status: SuggestionStatus = SuggestionStatus.NEW,
        dueAt: Long? = null,
        createdAt: Long = now.toEpochMilli(),
        fingerprint: String = key,
        source: SuggestionSource = SuggestionSource.NOTIFICATION,
    ) = SuggestionEntity(
        source = source, sourceKey = key, title = key, kind = TaskKind.TASK, category = Category.OTHER, dueAt = dueAt,
        allDay = false, amount = null, snippet = key, createdAt = createdAt, status = status, taskId = null,
        fingerprint = fingerprint, origin = null,
    )

    // B13

    @Test
    fun `markAdded claims a NEW row once and keeps the first task`() = runBlocking {
        assertEquals(OfferResult.ADDED, repo.offer(SuggestionSource.SMS, "sms:1", bill(), "text", "AX-AIRTEL", kolkata))
        val id = dao.rows.single().id
        assertTrue(repo.markAdded(id, taskId = 100))
        assertEquals(SuggestionStatus.ADDED, dao.rows.single().status)
        assertEquals(100L, dao.rows.single().taskId)
        // A second save from another form (or Add tapped meanwhile) doesn't take it over.
        assertFalse(repo.markAdded(id, taskId = 101))
        assertEquals(100L, dao.rows.single().taskId)
        assertFalse(repo.markAdded(id = 999, taskId = 102))
    }

    @Test
    fun `markAdded is false after Add or Dismiss`() = runBlocking {
        repo.offer(SuggestionSource.SMS, "sms:1", bill(), "text", null, kolkata)
        repo.offer(SuggestionSource.SMS, "sms:2", bill(title = "Pay rent", amount = "₹15,000"), "text", null, kolkata)
        val (a, b) = dao.rows.map { it.id }
        val taskId = repo.accept(a)
        assertEquals(1L, taskId)
        assertNull(repo.accept(a))
        assertFalse(repo.markAdded(a, taskId = 50))
        assertEquals(taskId, dao.get(a)!!.taskId)
        assertTrue(repo.dismiss(b))
        assertFalse(repo.markAdded(b, taskId = 51))
        assertEquals(SuggestionStatus.DISMISSED, dao.get(b)!!.status)
        assertEquals(1, tasks.added.size)
    }

    // B11

    @Test
    fun `prune drops NEW undated suggestions first seen over 14 days ago`() = runBlocking {
        val ms = now.toEpochMilli()
        dao.rows += row("undated-15d", createdAt = ms - 15 * day)
        dao.rows += row("undated-13d", createdAt = ms - 13 * day)
        dao.rows += row("undated-dismissed-15d", SuggestionStatus.DISMISSED, createdAt = ms - 15 * day)
        dao.rows += row("due-yesterday", dueAt = at(9, 18).toEpochMilli())
        dao.rows += row("due-this-morning", dueAt = at(10, 9).toEpochMilli())
        dao.rows += row("history-121d", SuggestionStatus.ADDED, createdAt = ms - 121 * day)
        repo.prune(kolkata)
        assertEquals(
            listOf("undated-13d", "undated-dismissed-15d", "due-this-morning"),
            dao.rows.map { it.sourceKey },
        )
    }

    @Test
    fun `prune cut-offs`() {
        val c = SuggestionRepository.pruneCutoffs(now, kolkata)
        assertEquals(at(10, 0).toEpochMilli(), c.expiredBefore)
        assertEquals(now.toEpochMilli() - 14 * day, c.undatedBefore)
        assertEquals(now.toEpochMilli() - 120 * day, c.historyBefore)
    }

    @Test
    fun `an undated nudge is deduped over 14 days, a dated one over 45`() = runBlocking {
        val ms = now.toEpochMilli()
        assertEquals(ms - 14 * day, SuggestionRepository.dedupeSince(dueAt = null, now = ms))
        assertEquals(ms - 45 * day, SuggestionRepository.dedupeSince(dueAt = 5L, now = ms))

        val lic = bill(dueAt = null, title = "Pay LIC premium", amount = null)
        dao.rows += row("n:lic:old", createdAt = ms - 15 * day, fingerprint = "pay lic premium|undated")
        // Last month's (15 days back) doesn't block this month's.
        assertEquals(OfferResult.ADDED, repo.offer(SuggestionSource.NOTIFICATION, "n:lic:new", lic, "LIC premium due", null, kolkata))
        // Today's re-post (another key) is the same thing.
        assertEquals(
            OfferResult.SAME_AS_ANOTHER,
            repo.offer(SuggestionSource.NOTIFICATION, "n:lic:repost", lic, "LIC premium due", null, kolkata),
        )
        // A dated bill seen 30 days ago still blocks.
        dao.rows += row("sms:old", createdAt = ms - 30 * day, fingerprint = "BILL|2026-10-18|499")
        assertEquals(OfferResult.SAME_AS_ANOTHER, repo.offer(SuggestionSource.SMS, "sms:new", bill(), "text", null, kolkata))
    }

    // B12

    private fun dentist(begin: Instant) = CalendarEvent(
        eventId = 7, title = "Dentist appointment", begin = begin.toEpochMilli(),
        end = begin.toEpochMilli() + Duration.ofHours(1).toMillis(), allDay = false, calendarName = "Personal",
    )

    @Test
    fun `an event moved later the same day replaces its suggestion`() = runBlocking {
        val ingest = SuggestionIngest(repo, clock)
        val from = now.toEpochMilli()
        val to = from + 14 * day
        assertEquals(1, ingest.syncCalendar(listOf(dentist(at(12, 10))), from, to, kolkata))
        // Moved to 16:00 the same day: the old instance is forgotten first, so the same-day fingerprint can't block it.
        assertEquals(1, ingest.syncCalendar(listOf(dentist(at(12, 16))), from, to, kolkata))
        val new = dao.rows.filter { it.status == SuggestionStatus.NEW }
        assertEquals(listOf(at(12, 16).toEpochMilli()), new.map { it.dueAt })
        // Deleted from the calendar: its NEW suggestion goes.
        assertEquals(0, ingest.syncCalendar(emptyList(), from, to, kolkata))
        assertTrue(dao.rows.none { it.status == SuggestionStatus.NEW })
    }

    @Test
    fun `offering before forgetting would have lost the moved event`() = runBlocking {
        val ingest = SuggestionIngest(repo, clock)
        assertEquals(1, ingest.fromCalendar(listOf(dentist(at(12, 10))), kolkata))
        assertEquals(0, ingest.fromCalendar(listOf(dentist(at(12, 16))), kolkata))
    }

    @Test
    fun `a dismissed event stays dismissed after it moves`() = runBlocking {
        val ingest = SuggestionIngest(repo, clock)
        val from = now.toEpochMilli()
        ingest.syncCalendar(listOf(dentist(at(12, 10))), from, from + 14 * day, kolkata)
        repo.dismiss(dao.rows.single().id)
        assertEquals(0, ingest.syncCalendar(listOf(dentist(at(12, 16))), from, from + 14 * day, kolkata))
    }
}

private class FakeTasks : InboxTasks {
    val added = mutableListOf<Task>()
    override suspend fun openTasks(): List<Task> = added.toList()
    override suspend fun add(task: Task): Long {
        added += task.copy(id = added.size + 1L)
        return added.size.toLong()
    }
    override suspend fun deleteIfUntouched(id: Long): Boolean = added.removeIf { it.id == id }
}

/** Mirrors the queries in `InsightDaos.SuggestionDao`. */
private class FakeSuggestionDao : SuggestionDao {
    val rows = mutableListOf<SuggestionEntity>()
    private var nextId = 1L

    private fun update(id: Long, where: (SuggestionEntity) -> Boolean, change: (SuggestionEntity) -> SuggestionEntity): Int {
        val i = rows.indexOfFirst { it.id == id && where(it) }
        if (i < 0) return 0
        rows[i] = change(rows[i])
        return 1
    }

    private fun deleteWhere(where: (SuggestionEntity) -> Boolean): Int {
        val before = rows.size
        rows.removeAll(where)
        return before - rows.size
    }

    private val SuggestionEntity.isNew get() = status == SuggestionStatus.NEW

    override fun observeNew(): Flow<List<SuggestionEntity>> = flowOf(rows.filter { it.isNew })
    override fun observeNewCount(): Flow<Int> = flowOf(rows.count { it.isNew })
    override suspend fun get(id: Long): SuggestionEntity? = rows.firstOrNull { it.id == id }

    override suspend fun insert(row: SuggestionEntity): Long {
        if (rows.any { it.sourceKey == row.sourceKey }) return -1
        if (row.id == 0L) {
            val saved = row.copy(id = nextId++)
            rows += saved
            return saved.id
        }
        rows += row
        return row.id
    }

    override suspend fun hasKey(key: String): Boolean = rows.any { it.sourceKey == key }
    override suspend fun hasFingerprint(fingerprint: String, since: Long): Boolean =
        rows.any { it.fingerprint == fingerprint && it.createdAt >= since }

    override suspend fun claim(id: Long): Int = update(id, { it.isNew }) { it.copy(status = SuggestionStatus.ADDED, taskId = null) }
    override suspend fun unlinkAllTasks(): Int {
        val linked = rows.count { it.taskId != null }
        rows.replaceAll { it.copy(taskId = null) }
        return linked
    }
    override suspend fun setTask(id: Long, taskId: Long) {
        update(id, { true }) { it.copy(taskId = taskId) }
    }
    override suspend fun claimForTask(id: Long, taskId: Long): Int =
        update(id, { it.isNew }) { it.copy(status = SuggestionStatus.ADDED, taskId = taskId) }
    override suspend fun dismiss(id: Long): Int = update(id, { it.isNew }) { it.copy(status = SuggestionStatus.DISMISSED) }
    override suspend fun reopen(id: Long) {
        update(id, { true }) { it.copy(status = SuggestionStatus.NEW, taskId = null) }
    }
    override suspend fun deleteExpired(before: Long): Int = deleteWhere { it.isNew && it.dueAt != null && it.dueAt < before }
    override suspend fun deleteStaleUndated(before: Long): Int = deleteWhere { it.isNew && it.dueAt == null && it.createdAt < before }
    override suspend fun deleteUnseenCalendar(from: Long, to: Long, seen: List<String>): Int = deleteWhere {
        it.isNew && it.source == SuggestionSource.CALENDAR && it.dueAt != null && it.dueAt >= from && it.dueAt < to &&
            it.sourceKey !in seen
    }
    override suspend fun deleteAllCalendarIn(from: Long, to: Long): Int = deleteWhere {
        it.isNew && it.source == SuggestionSource.CALENDAR && it.dueAt != null && it.dueAt >= from && it.dueAt < to
    }
    override suspend fun pruneHistory(before: Long): Int = deleteWhere { !it.isNew && it.createdAt < before }
    override suspend fun recent(limit: Int): List<SuggestionEntity> = rows.sortedByDescending { it.createdAt }.take(limit)
    override suspend fun deleteAll() {
        rows.clear()
    }
}
