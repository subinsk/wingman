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

    @Test
    fun migrate2To3_keepsTasksAndAddsLocationColumnsAndNewTables() {
        helper.createDatabase(TEST_DB, 2).apply {
            execSQL(
                """
                INSERT INTO tasks (id, title, notes, kind, category, importance, dueAt, allDay, recurrence,
                    leadMinutes, status, snoozedUntil, createdAt, updatedAt, source, sourceText, lastRemindedAt)
                VALUES (1, 'Pay rent', 'UPI', 'BILL', 'BILLS', 3, 1791000000000, 1, 'MONTHLY:5',
                    4320, 'ACTIVE', NULL, 1790000000000, 1790500000000, 'AI', 'rent on the 5th', 1790900000000)
                """.trimIndent(),
            )
            execSQL("INSERT INTO completions (id, taskId, completedAt, dueAtThen) VALUES (1, 1, 1790400000000, 1790000000000)")
            execSQL(
                "INSERT INTO action_log (id, createdAt, inputText, modelOutputJson, parsedOk, finalAction) " +
                    "VALUES (1, 1790000000000, 'pay rent', NULL, 1, 'saved:create_task#1')",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true)

        db.query(
            "SELECT title, recurrence, lastRemindedAt, locationLabel, lat, lng, radiusMeters, locationTrigger FROM tasks WHERE id = 1",
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Pay rent", c.getString(0))
            assertEquals("MONTHLY:5", c.getString(1))
            assertEquals(1_790_900_000_000L, c.getLong(2))
            for (i in 3..7) assertTrue("column $i should be null", c.isNull(i))
        }
        db.query("SELECT COUNT(*) FROM completions").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM action_log").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
        }
        // The new tables exist and work: a suggestion (sourceKey is unique) and an embedding that goes with its task.
        db.execSQL(
            "INSERT INTO suggestions (source, sourceKey, title, kind, category, dueAt, allDay, amount, snippet, createdAt, " +
                "status, taskId, fingerprint, origin) VALUES ('SMS', 'sms:AXAIRTEL:1:ab', 'Pay Airtel bill', 'BILL', " +
                "'BILLS', 1791000000000, 1, '₹499', 'Your Airtel bill…', 1790000000000, 'NEW', NULL, 'pay airtel bill|2026-10-18', 'AX-AIRTEL')",
        )
        val duplicate = runCatching {
            db.execSQL(
                "INSERT INTO suggestions (source, sourceKey, title, kind, category, dueAt, allDay, amount, snippet, createdAt, " +
                    "status, taskId, fingerprint, origin) VALUES ('SMS', 'sms:AXAIRTEL:1:ab', 'x', 'BILL', 'BILLS', NULL, 0, " +
                    "NULL, 'x', 1, 'NEW', NULL, 'x', NULL)",
            )
        }
        assertTrue("a repeated sourceKey must be refused", duplicate.isFailure)
        db.execSQL(
            "INSERT INTO embeddings (taskId, model, textHash, dim, vector, updatedAt) VALUES (1, 'm', 'h', 1, x'0000803f', 5)",
        )
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM tasks WHERE id = 1")
        db.query("SELECT COUNT(*) FROM embeddings").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        db.close()
    }

    @Test
    fun migrate1To3_runsBothSteps() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                """
                INSERT INTO tasks (id, title, notes, kind, category, importance, dueAt, allDay, recurrence,
                    leadMinutes, status, snoozedUntil, createdAt, updatedAt, source, sourceText)
                VALUES (7, 'Buy milk', NULL, 'TASK', 'GROCERY', 2, NULL, 0, NULL, 0, 'ACTIVE', NULL, 5, 6, 'MANUAL', NULL)
                """.trimIndent(),
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true)
        db.query("SELECT title, lastRemindedAt, locationTrigger FROM tasks WHERE id = 7").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Buy milk", c.getString(0))
            assertTrue(c.isNull(1))
            assertTrue(c.isNull(2))
        }
        db.close()
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
