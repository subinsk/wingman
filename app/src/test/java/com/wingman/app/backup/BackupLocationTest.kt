package com.wingman.app.backup

import com.wingman.app.data.DataSnapshot
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** v3: the location columns (database version 3) and the SUGGESTION source go through a backup. */
class BackupLocationTest {

    private val milk = Task(
        id = 3,
        title = "Buy milk",
        createdAt = 10,
        updatedAt = 11,
        source = TaskSource.SUGGESTION,
        sourceText = "Your DMart order…",
        locationLabel = "DMart",
        lat = 12.9716,
        lng = 77.5946,
        radiusMeters = 150,
        locationTrigger = LocationTrigger.ARRIVE,
    )
    private val plain = Task(id = 4, title = "Call mom", createdAt = 12, updatedAt = 12)
    private val snapshot = DataSnapshot(listOf(milk, plain), emptyList(), null)

    private fun json() =
        BackupFormat.encode(snapshot, "1.0.0", 3, databaseVersion = 3, exportedAt = 99).toString(Charsets.UTF_8)

    @Test
    fun `location fields round trip`() {
        val (_, back) = BackupFormat.decode(json().toByteArray())
        assertEquals(snapshot, back)
        assertEquals(LocationTrigger.ARRIVE, back.tasks[0].locationTrigger)
        assertNull(back.tasks[1].lat)
    }

    @Test
    fun `a version-2 file without location fields still reads`() {
        val old = json()
            .replace(",\"locationLabel\":\"DMart\",\"lat\":12.9716,\"lng\":77.5946,\"radiusMeters\":150,\"locationTrigger\":\"ARRIVE\"", "")
            .replace(",\"locationLabel\":null,\"lat\":null,\"lng\":null,\"radiusMeters\":null,\"locationTrigger\":null", "")
        assertTrue(!old.contains("locationLabel"))
        val (_, back) = BackupFormat.decode(old.toByteArray())
        assertNull(back.tasks[0].lat)
        assertNull(back.tasks[0].locationTrigger)
    }

    @Test
    fun `a suggestion task is exported as MANUAL with the detail, so older apps can read it`() {
        val json = json()
        assertTrue(json.contains("\"source\":\"MANUAL\""))
        assertTrue(json.contains("\"sourceDetail\":\"SUGGESTION\""))
        assertTrue(!json.contains("\"source\":\"SUGGESTION\""))
        // This app restores the real source; a reader without the detail (an older app) sees MANUAL.
        assertEquals(TaskSource.SUGGESTION, BackupFormat.decode(json.toByteArray()).second.tasks[0].source)
        val withoutDetail = json.replace(",\"sourceDetail\":\"SUGGESTION\"", "")
        assertEquals(TaskSource.MANUAL, BackupFormat.decode(withoutDetail.toByteArray()).second.tasks[0].source)
        // An unknown detail from a future version falls back to the plain source.
        val future = json.replace("\"sourceDetail\":\"SUGGESTION\"", "\"sourceDetail\":\"WATCH\"")
        assertEquals(TaskSource.MANUAL, BackupFormat.decode(future.toByteArray()).second.tasks[0].source)
    }

    @Test
    fun `bad coordinates or trigger make the file Damaged`() {
        val cases = mapOf(
            "\"lat\":12.9716" to "\"lat\":95.0",
            "\"lng\":77.5946" to "\"lng\":-181.5",
            "\"radiusMeters\":150" to "\"radiusMeters\":0",
            "\"locationTrigger\":\"ARRIVE\"" to "\"locationTrigger\":\"HOVER\"",
        )
        for ((from, to) in cases) {
            val edited = json().replaceFirst(from, to)
            assertTrue(from, edited != json())
            try {
                BackupFormat.decode(edited.toByteArray())
                fail("$to decoded fine")
            } catch (e: BackupException.Damaged) {
                assertTrue(e.message!!.startsWith("This backup is damaged"))
            }
        }
    }
}
