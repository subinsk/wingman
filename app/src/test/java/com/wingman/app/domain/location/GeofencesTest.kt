package com.wingman.app.domain.location

import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeofencesTest {

    private fun placed(
        id: Long,
        dueAt: Long? = null,
        status: TaskStatus = TaskStatus.ACTIVE,
        radius: Int = 150,
        trigger: LocationTrigger = LocationTrigger.ARRIVE,
        updatedAt: Long = 1,
        snoozedUntil: Long? = null,
    ) = Task(
        id = id, title = "Task $id", dueAt = dueAt, status = status, createdAt = 1, updatedAt = updatedAt,
        snoozedUntil = snoozedUntil, locationLabel = "DMart", lat = 12.97, lng = 77.59, radiusMeters = radius,
        locationTrigger = trigger,
    )

    @Test
    fun `only open tasks with a full place get a fence, radius clamped`() {
        assertEquals(FenceSpec(1, 12.97, 77.59, 150, LocationTrigger.ARRIVE), placed(1).fence())
        assertNull(placed(2, status = TaskStatus.DONE).fence())
        assertNull(placed(3, status = TaskStatus.ARCHIVED).fence())
        assertEquals(LocationTrigger.LEAVE, placed(4, status = TaskStatus.SNOOZED, trigger = LocationTrigger.LEAVE).fence()?.trigger)
        assertEquals(100, placed(5, radius = 20).fence()?.radiusMeters)
        assertEquals(5_000, placed(6, radius = 90_000).fence()?.radiusMeters)
        assertNull(placed(7).copy(lat = null).fence())
        assertNull(placed(8).copy(locationTrigger = null).fence())
        assertNull(placed(9).copy(lat = 95.0).fence())
        assertNull(Task(id = 10, title = "x", createdAt = 1, updatedAt = 1).fence())
    }

    @Test
    fun `selection keeps the nearest due, then the newest undated, within the limit`() {
        val tasks = listOf(
            placed(1, dueAt = 500),
            placed(2), // undated, older
            placed(3, dueAt = 100),
            placed(4, updatedAt = 50), // undated, newer
            placed(5, dueAt = 900, status = TaskStatus.SNOOZED, snoozedUntil = 50), // snooze counts: 50
            placed(6, dueAt = 1, status = TaskStatus.DONE),
            Task(id = 7, title = "no place", dueAt = 0, createdAt = 1, updatedAt = 1),
        )
        assertEquals(listOf(5L, 3L, 1L, 4L, 2L), selectFences(tasks, now = 10).map { it.taskId })
        assertEquals(listOf(5L, 3L), selectFences(tasks, now = 10, limit = 2).map { it.taskId })
        val many = (1L..150L).map { placed(it, dueAt = 1_000 - it) }
        val kept = selectFences(many, now = 0)
        assertEquals(MAX_GEOFENCES, kept.size)
        assertEquals(150L, kept.first().taskId)
        assertFalse(kept.any { it.taskId <= 50 })
    }

    @Test
    fun `an elapsed snooze no longer counts as the due time`() {
        // An undated task snoozed until 50: first while the snooze is ahead, back among the undated ones after.
        val snoozed = placed(1, status = TaskStatus.SNOOZED, snoozedUntil = 50, updatedAt = 1)
        val dated = placed(2, dueAt = 500)
        val newerUndated = placed(3, updatedAt = 40)
        assertEquals(listOf(1L, 2L, 3L), selectFences(listOf(snoozed, dated, newerUndated), now = 10).map { it.taskId })
        assertEquals(listOf(2L, 3L, 1L), selectFences(listOf(snoozed, dated, newerUndated), now = 60).map { it.taskId })
        assertEquals(50L, snoozed.fenceDue(now = 10))
        assertNull(snoozed.fenceDue(now = 50))
        // A dated task whose snooze ended counts at its due time.
        assertEquals(900L, placed(4, dueAt = 900, status = TaskStatus.SNOOZED, snoozedUntil = 50).fenceDue(now = 60))
    }

    @Test
    fun `sync adds new and changed fences and removes the rest`() {
        val a = placed(1).fence()!!
        val b = placed(2).fence()!!
        val bMoved = placed(2, radius = 300).fence()!!
        val registered = mapOf(a.requestId to a.signature, b.requestId to b.signature, "task:9" to "x")
        val plan = planFenceSync(listOf(a, bMoved, placed(3).fence()!!), registered)
        assertEquals(listOf(2L, 3L), plan.add.map { it.taskId })
        assertEquals(listOf("task:9"), plan.remove)
        assertTrue(planFenceSync(listOf(a), mapOf(a.requestId to a.signature)).isEmpty)
        assertEquals(listOf("task:1"), planFenceSync(emptyList(), mapOf(a.requestId to a.signature)).remove)
    }

    @Test
    fun `request ids and signatures`() {
        val spec = placed(42, trigger = LocationTrigger.LEAVE).fence()!!
        assertEquals("task:42", spec.requestId)
        assertEquals(42L, FenceSpec.taskIdOf("task:42"))
        assertNull(FenceSpec.taskIdOf("other:42"))
        assertNull(FenceSpec.taskIdOf("task:x"))
        assertEquals("12.970000,77.590000,150,LEAVE", spec.signature)
    }

    @Test
    fun `typed coordinates`() {
        assertEquals(12.9716 to 77.5946, parseCoordinates("12.9716, 77.5946"))
        assertEquals(12.9716 to 77.5946, parseCoordinates(" 12.9716 77.5946 "))
        assertEquals(12.9716 to 77.5946, parseCoordinates("12.9716° N, 77.5946° E"))
        assertEquals(-33.8688 to 151.2093, parseCoordinates("33.8688° S, 151.2093° E"))
        assertEquals(40.7128 to -74.006, parseCoordinates("40.7128 N 74.006 W"))
        assertEquals(19.076 to 72.8777, parseCoordinates("https://maps.google.com/@19.076,72.8777,15z"))
        assertEquals(28.6139 to 77.209, parseCoordinates("geo:28.6139,77.209"))
        assertEquals(-12.5 to -45.25, parseCoordinates("-12.5,-45.25"))
        assertNull(parseCoordinates("91, 77"))
        assertNull(parseCoordinates("12.9, 181"))
        assertNull(parseCoordinates("home"))
        assertNull(parseCoordinates("12.97"))
        assertNull(parseCoordinates("0, 0"))
        assertTrue(validCoordinates(-90.0, 180.0))
        assertFalse(validCoordinates(Double.NaN, 1.0))
    }

    @Test
    fun `when a transition notifies`() {
        val arrive = placed(1)
        assertTrue(shouldNotifyFence(arrive, LocationTrigger.ARRIVE, now = 10_000_000, lastFiredAt = null))
        assertFalse(shouldNotifyFence(arrive, LocationTrigger.LEAVE, now = 10_000_000, lastFiredAt = null))
        assertFalse(shouldNotifyFence(null, LocationTrigger.ARRIVE, now = 1, lastFiredAt = null))
        assertFalse(shouldNotifyFence(placed(2, status = TaskStatus.DONE), LocationTrigger.ARRIVE, 1, null))
        // Snoozed into the future: quiet; an ended snooze doesn't block.
        assertFalse(shouldNotifyFence(placed(3, status = TaskStatus.SNOOZED, snoozedUntil = 5_000), LocationTrigger.ARRIVE, 4_000, null))
        assertTrue(shouldNotifyFence(placed(3, status = TaskStatus.SNOOZED, snoozedUntil = 5_000), LocationTrigger.ARRIVE, 6_000, null))
        // Cooldown: GPS jitter (in, out, in) within 30 minutes is one visit.
        val now = 100 * 60_000L
        assertFalse(shouldNotifyFence(arrive, LocationTrigger.ARRIVE, now, lastFiredAt = now - 29 * 60_000L))
        assertTrue(shouldNotifyFence(arrive, LocationTrigger.ARRIVE, now, lastFiredAt = now - 30 * 60_000L))
        // A clock that went backwards doesn't block forever.
        assertTrue(shouldNotifyFence(arrive, LocationTrigger.ARRIVE, now, lastFiredAt = now + 60_000L))
    }

    @Test
    fun `copy`() {
        assertEquals(
            LocationCopy("You're at DMart", "Task 1. Tick it off while you're there."),
            locationReminderCopy(placed(1), LocationTrigger.ARRIVE),
        )
        assertEquals(
            LocationCopy("Leaving DMart?", "Task 1. Before you go too far!"),
            locationReminderCopy(placed(1), LocationTrigger.LEAVE),
        )
        assertEquals("You're there", locationReminderCopy(placed(1).copy(locationLabel = " "), LocationTrigger.ARRIVE).title)
        assertEquals("Heading out?", locationReminderCopy(placed(1).copy(locationLabel = null), LocationTrigger.LEAVE).title)
    }
}
