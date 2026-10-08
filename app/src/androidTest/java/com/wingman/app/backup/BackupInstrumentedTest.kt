package com.wingman.app.backup

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wingman.app.data.RestoreMode
import com.wingman.app.data.TaskChange
import com.wingman.app.data.TaskChangeListener
import com.wingman.app.data.TaskRepository
import com.wingman.app.data.db.SuggestionEntity
import com.wingman.app.data.db.WingmanDatabase
import com.wingman.app.debugtools.DebugEntryPoint
import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.suggest.SuggestionSource
import com.wingman.app.domain.suggest.SuggestionStatus
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock

/**
 * Backup and restore end to end on the device: SAF-style URIs (file:// here), the real Room schema, transactions,
 * cascades and the change listeners. Uses in-memory databases, never wingman.db, except for one read-only export
 * through the app's real singletons. Run with `am instrument` (see NOTES.md), not connectedAndroidTest.
 */
@RunWith(AndroidJUnit4::class)
class BackupInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = Clock.systemUTC()
    private val dir = File(context.cacheDir, "backup-test").apply { mkdirs() }
    private val opened = mutableListOf<WingmanDatabase>()

    private class Recorder : TaskChangeListener {
        val changes = mutableListOf<TaskChange>()
        override suspend fun onTaskChanged(change: TaskChange) {
            changes += change
        }
    }

    private inner class Phone {
        val db = Room.inMemoryDatabaseBuilder(context, WingmanDatabase::class.java).build().also { opened += it }
        val listener = Recorder()
        val repository = TaskRepository(db, db.taskDao(), db.completionDao(), clock, setOf(listener))
        var resets = 0
        val backups = BackupManager(context, repository, db, clock) { resets++ }
    }

    private fun file(name: String): Uri = Uri.fromFile(File(dir, name).apply { delete() })

    @Before
    fun setUp() {
        dir.listFiles()?.forEach { it.delete() }
    }

    @After
    fun tearDown() {
        opened.forEach { it.close() }
        dir.listFiles()?.forEach { it.delete() }
    }

    private suspend fun Phone.seed(): Long {
        val now = clock.millis()
        val rent = repository.add(
            Task(
                title = "Pay rent", kind = TaskKind.BILL, category = Category.BILLS, importance = Importance.HIGH,
                dueAt = now + 86_400_000, allDay = true, recurrence = "MONTHLY:5", leadMinutes = 4_320,
                createdAt = 0, updatedAt = 0,
            ),
        )
        repository.add(Task(title = "Buy milk", createdAt = 0, updatedAt = 0))
        repository.complete(rent)
        return rent
    }

    private inline fun <reified E : BackupException> expect(block: () -> Unit) {
        try {
            block()
        } catch (e: BackupException) {
            if (e is E) return
            fail("expected ${E::class.simpleName}, got $e")
        }
        fail("expected ${E::class.simpleName}")
    }

    @Test
    fun encryptedExportThenReplaceOnAnotherPhone() = runBlocking<Unit> {
        val source = Phone()
        source.seed()
        val uri = file("backup.wgmx")
        val export = source.backups.export(uri, "correct horse".toCharArray(), includeActionLog = true)
        assertEquals(2, export.tasks)
        assertEquals(1, export.completions)
        assertTrue(export.encrypted)
        assertTrue(source.backups.isEncrypted(uri))
        val raw = File(uri.path!!).readBytes()
        assertEquals("WGMX", String(raw, 0, 4, Charsets.US_ASCII))
        assertEquals(export.bytes, raw.size)

        val target = Phone()
        val oldId = target.repository.add(Task(title = "Will be replaced", createdAt = 0, updatedAt = 0))
        // A suggestion added as that task; after the replace its id belongs to a restored task.
        val suggestion = target.db.suggestionDao().insert(
            SuggestionEntity(
                source = SuggestionSource.SMS, sourceKey = "sms:1", title = "Will be replaced", kind = TaskKind.TASK,
                category = Category.OTHER, dueAt = null, allDay = false, amount = null, snippet = "…", createdAt = 1,
                status = SuggestionStatus.ADDED, taskId = oldId, fingerprint = "f", origin = "AX-BANK",
            ),
        )
        expect<BackupException.PassphraseRequired> { target.backups.load(uri, null) }
        expect<BackupException.WrongPassphrase> { target.backups.load(uri, "wrong horse".toCharArray()) }

        val loaded = target.backups.load(uri, "correct horse".toCharArray())
        assertEquals(2, loaded.info.tasks)
        target.listener.changes.clear()
        val result = target.backups.apply(loaded, RestoreMode.REPLACE)
        assertEquals(2, result.tasksAdded)
        assertEquals(1, result.completionsAdded)

        val before = source.repository.snapshot(includeActionLog = false)
        val after = target.repository.snapshot(includeActionLog = false)
        assertEquals(before.tasks.map { it.copy(lastRemindedAt = null) }, after.tasks.map { it.copy(lastRemindedAt = null) })
        assertEquals(before.completions.map { it.taskId to it.completedAt }, after.completions.map { it.taskId to it.completedAt })
        // Reminders re-armed and the widget refreshed through the listeners: one "everything changed".
        assertEquals(listOf<TaskChange>(TaskChange.All), target.listener.changes)
        // Per-id reminder state was cleared before the ids were reused, and the suggestion no longer points anywhere.
        assertEquals(1, target.resets)
        assertEquals(null, target.db.suggestionDao().get(suggestion)!!.taskId)
        assertEquals(SuggestionStatus.ADDED, target.db.suggestionDao().get(suggestion)!!.status)
    }

    @Test
    fun plainExportThenMergeSkipsWhatsAlreadyThere() = runBlocking<Unit> {
        val phone = Phone()
        phone.seed()
        val uri = file("backup.json")
        phone.backups.export(uri, passphrase = null)
        assertTrue(!phone.backups.isEncrypted(uri))
        assertTrue(File(uri.path!!).readText().startsWith("{"))

        // Delete one task, then merge the backup back: only that one comes back, with its history.
        val milk = phone.repository.snapshot(false).tasks.first { it.title == "Buy milk" }
        phone.repository.delete(milk.id)
        val rentId = phone.repository.snapshot(false).tasks.single().id
        phone.repository.delete(rentId)
        phone.repository.add(Task(title = "New since the backup", createdAt = 0, updatedAt = 0))

        val result = phone.backups.restore(uri, null, RestoreMode.MERGE)
        assertEquals(2, result.tasksAdded)
        assertEquals(0, result.tasksSkipped)
        assertEquals(1, result.completionsAdded)
        val titles = phone.repository.snapshot(false).tasks.map { it.title }.sorted()
        assertEquals(listOf("Buy milk", "New since the backup", "Pay rent"), titles)

        // A second merge of the same file changes nothing.
        val again = phone.backups.restore(uri, null, RestoreMode.MERGE)
        assertEquals(0, again.tasksAdded)
        assertEquals(2, again.tasksSkipped)
    }

    @Test
    fun damagedAndForeignFilesChangeNothing() = runBlocking<Unit> {
        val phone = Phone()
        phone.seed()
        val uri = file("backup.wgmx")
        phone.backups.export(uri, "correct horse".toCharArray())
        val path = File(uri.path!!)
        path.writeBytes(path.readBytes().copyOf(30))
        expect<BackupException.Damaged> { phone.backups.restore(uri, "correct horse".toCharArray(), RestoreMode.REPLACE) }
        path.writeText("just some notes")
        expect<BackupException.NotABackup> { phone.backups.restore(uri, null, RestoreMode.REPLACE) }
        expect<BackupException.WeakPassphrase> { phone.backups.export(uri, "short".toCharArray()) }
        assertEquals(2, phone.repository.snapshot(false).tasks.size)
    }

    @Test
    fun aBigFileOfAnotherKindIsTurnedAwayWithoutReadingItAll() = runBlocking<Unit> {
        val phone = Phone()
        val uri = file("holiday.mp4")
        // 40 MB that starts like an MP4: refused from its first bytes (it used to be read whole, then parsed).
        File(uri.path!!).outputStream().use { out ->
            out.write(byteArrayOf(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70))
            val block = ByteArray(1024 * 1024)
            repeat(40) { out.write(block) }
        }
        val started = System.nanoTime()
        expect<BackupException.NotABackup> { phone.backups.load(uri, null) }
        assertTrue("took ${(System.nanoTime() - started) / 1_000_000} ms", System.nanoTime() - started < 2_000_000_000L)

        // Starts like JSON but is over the 8 MB cap: refused as too large, not parsed.
        val big = file("big.json")
        File(big.path!!).outputStream().use { out ->
            out.write("{\"format\":\"wingman-backup\",\"pad\":\"".toByteArray())
            val block = ByteArray(1024 * 1024) { 'x'.code.toByte() }
            repeat(9) { out.write(block) }
        }
        expect<BackupException.TooLarge> { phone.backups.load(big, null) }
    }

    /** The app's real wiring (Hilt), read-only: exports the device's actual data and checks it decodes. */
    @Test
    fun realBackupManagerExportsTheAppsData() = runBlocking<Unit> {
        val app = EntryPointAccessors.fromApplication(context, DebugEntryPoint::class.java)
        val uri = file("real.json")
        val export = app.backupManager().export(uri, passphrase = null, includeActionLog = true)
        val (info, snapshot) = BackupFormat.decode(File(uri.path!!).readBytes())
        assertEquals(export.tasks, info.tasks)
        assertEquals(app.taskRepository().snapshot(includeActionLog = false).tasks.size, snapshot.tasks.size)
        android.util.Log.i("BackupTest", "Real data: ${info.tasks} tasks, ${info.completions} completions, ${info.logEntries} log rows")
    }
}
