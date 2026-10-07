package com.wingman.app.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Room migrations against the exported schemas in app/schemas/. The user has real data, so every version
 * bump gets a test here. Uses its own database file, never wingman.db.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), WingmanDatabase::class.java)

    @Test
    fun migrate1To2_keepsTasksAndAddsLastRemindedAt() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                """
                INSERT INTO tasks (id, title, notes, kind, category, importance, dueAt, allDay, recurrence,
                    leadMinutes, status, snoozedUntil, createdAt, updatedAt, source, sourceText)
                VALUES (1, 'Pay rent', 'UPI', 'BILL', 'BILLS', 3, 1791000000000, 1, 'MONTHLY:5',
                    4320, 'SNOOZED', 1791003600000, 1790000000000, 1790500000000, 'MANUAL', NULL)
                """.trimIndent(),
            )
            execSQL("INSERT INTO completions (id, taskId, completedAt, dueAtThen) VALUES (1, 1, 1790400000000, 1790000000000)")
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 2, true)

        db.query("SELECT title, status, snoozedUntil, updatedAt, lastRemindedAt FROM tasks WHERE id = 1").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Pay rent", c.getString(0))
            assertEquals("SNOOZED", c.getString(1))
            assertEquals(1_791_003_600_000L, c.getLong(2))
            assertEquals(1_790_500_000_000L, c.getLong(3))
            assertTrue(c.isNull(4))
        }
        db.query("SELECT COUNT(*) FROM completions").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        db.close()
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
