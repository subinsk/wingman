package com.wingman.app.backup

import com.wingman.app.data.DataSnapshot
import com.wingman.app.data.LogEntry
import com.wingman.app.domain.Category
import com.wingman.app.domain.Completion
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.TaskSource
import com.wingman.app.domain.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupFormatTest {

    private val rent = Task(
        id = 4,
        title = "Pay rent",
        notes = "UPI to landlord",
        kind = TaskKind.BILL,
        category = Category.BILLS,
        importance = Importance.HIGH,
        dueAt = 1_791_000_000_000,
        allDay = true,
        recurrence = "MONTHLY:5",
        leadMinutes = 4_320,
        status = TaskStatus.SNOOZED,
        snoozedUntil = 1_791_003_600_000,
        createdAt = 1_790_000_000_000,
        updatedAt = 1_790_500_000_000,
        source = TaskSource.AI,
        sourceText = "rent on the 5th every month",
        lastRemindedAt = 1_790_900_000_000,
    )
    private val milk = Task(id = 9, title = "Buy milk", createdAt = 5, updatedAt = 6, status = TaskStatus.DONE)
    private val snapshot = DataSnapshot(
        tasks = listOf(rent, milk),
        completions = listOf(Completion(1, 4, 1_790_400_000_000, 1_790_000_000_000), Completion(2, 9, 7, null)),
        actionLog = listOf(LogEntry(100, "pay rent on the 5th", """{"outputs":["{}"]}""", true, "saved:create_task#4")),
    )

    private fun encode(s: DataSnapshot = snapshot) =
        BackupFormat.encode(s, appVersion = "1.0.0", appVersionCode = 3, databaseVersion = 2, exportedAt = 1_790_999_000_000)

    private inline fun <reified E : BackupException> expect(json: String): E {
        try {
            BackupFormat.decode(json.toByteArray())
        } catch (e: BackupException) {
            if (e is E) return e
            fail("expected ${E::class.simpleName}, got $e")
        }
        fail("expected ${E::class.simpleName}, decoded fine")
        throw AssertionError()
    }

    /** The encoded backup with [from] replaced by [to] (once). */
    private fun edited(from: String, to: String): String {
        val json = encode().toString(Charsets.UTF_8)
        assertTrue("\"$from\" not in the JSON", json.contains(from))
        return json.replaceFirst(from, to)
    }

    @Test
    fun `round trip keeps every field`() {
        val (info, back) = BackupFormat.decode(encode())
        assertEquals(snapshot, back)
        assertEquals(BackupInfo("1.0.0", 1_790_999_000_000, tasks = 2, completions = 2, logEntries = 1), info)
    }

    @Test
    fun `the file says what it is`() {
        val json = encode().toString(Charsets.UTF_8)
        assertTrue(json.startsWith("{"))
        assertTrue(json.contains("\"format\":\"wingman-backup\""))
        assertTrue(json.contains("\"schemaVersion\":1"))
        assertTrue(json.contains("\"appVersion\":\"1.0.0\""))
        assertTrue(json.contains("\"databaseVersion\":2"))
        assertTrue(json.contains("\"kind\":\"BILL\""))
    }

    @Test
    fun `without the action log there's no log, not an empty one`() {
        val (info, back) = BackupFormat.decode(encode(snapshot.copy(actionLog = null)))
        assertNull(back.actionLog)
        assertNull(info.logEntries)
    }

    @Test
    fun `an empty database is a valid backup`() {
        val (info, back) = BackupFormat.decode(encode(DataSnapshot(emptyList(), emptyList(), null)))
        assertEquals(0, info.tasks)
        assertTrue(back.tasks.isEmpty())
    }

    @Test
    fun `unknown fields from a later minor version are ignored`() {
        val (_, back) = BackupFormat.decode(edited("\"tasks\":[", "\"futureThing\":{\"x\":1},\"tasks\":[").toByteArray())
        assertEquals(snapshot, back)
    }

    @Test
    fun `a newer schema is TooNew`() {
        expect<BackupException.TooNew>(edited("\"schemaVersion\":1", "\"schemaVersion\":2"))
    }

    @Test
    fun `other JSON, other files and broken JSON`() {
        expect<BackupException.NotABackup>("""{"format":"something-else","schemaVersion":1}""")
        expect<BackupException.NotABackup>("""{"hello":"world"}""")
        expect<BackupException.NotABackup>("PK\u0003\u0004 a zip file")
        expect<BackupException.NotABackup>("")
        val json = encode().toString(Charsets.UTF_8)
        expect<BackupException.Damaged>(json.substring(0, json.length / 2))
    }

    @Test
    fun `invalid rows make the whole file Damaged`() {
        val cases = mapOf(
            "\"kind\":\"BILL\"" to "\"kind\":\"PARCEL\"",
            "\"category\":\"BILLS\"" to "\"category\":\"MOVIES\"",
            "\"status\":\"SNOOZED\"" to "\"status\":\"LOST\"",
            "\"source\":\"AI\"" to "\"source\":\"EMAIL\"",
            "\"importance\":3" to "\"importance\":7",
            "\"recurrence\":\"MONTHLY:5\"" to "\"recurrence\":\"MONTHLY:0\"",
            "\"title\":\"Pay rent\"" to "\"title\":\"   \"",
            "\"leadMinutes\":4320" to "\"leadMinutes\":-5",
            "\"id\":9," to "\"id\":4,", // a repeated task id
            "\"taskId\":9" to "\"taskId\":77", // history for a task that isn't there
        )
        for ((from, to) in cases) {
            val e = expect<BackupException.Damaged>(edited(from, to))
            assertTrue(e.message!!.startsWith("This backup is damaged"))
        }
    }

    @Test
    fun `a repeat rule needs a due date`() {
        val noDue = snapshot.copy(tasks = listOf(rent.copy(dueAt = null)), completions = emptyList())
        expect<BackupException.Damaged>(encode(noDue).toString(Charsets.UTF_8))
    }

    @Test
    fun `looksLikeBackup turns other files away from their first bytes`() {
        assertTrue(BackupFormat.looksLikeBackup(encode().copyOf(BackupFormat.PEEK_BYTES)))
        assertTrue(BackupFormat.looksLikeBackup("WGMX\u0001".toByteArray()))
        assertTrue(BackupFormat.looksLikeBackup("\uFEFF  \n\t{".toByteArray()))
        // An MP4, a JPEG, a zip, text, empty, only spaces.
        assertTrue(!BackupFormat.looksLikeBackup(byteArrayOf(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70)))
        assertTrue(!BackupFormat.looksLikeBackup(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertTrue(!BackupFormat.looksLikeBackup("PK\u0003\u0004".toByteArray()))
        assertTrue(!BackupFormat.looksLikeBackup("Dear landlord, {".toByteArray()))
        assertTrue(!BackupFormat.looksLikeBackup(ByteArray(0)))
        assertTrue(!BackupFormat.looksLikeBackup("     ".toByteArray()))
        assertTrue(!BackupFormat.looksLikeBackup("WGM".toByteArray()))
    }

    @Test
    fun `a UTF-8 byte order mark is fine`() {
        val (_, back) = BackupFormat.decode("﻿".toByteArray() + encode())
        assertEquals(snapshot, back)
    }
}
