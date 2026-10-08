package com.wingman.app.ui.settings

import com.wingman.app.backup.ExportResult
import com.wingman.app.data.RestoreMode
import com.wingman.app.data.RestoreResult
import com.wingman.app.sync.gmail.SyncStatus
import com.wingman.app.sync.gmail.SyncSummary
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SettingsTextTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 10, 8, 18, 0, 0, 0, zone).toInstant()
    private fun ago(minutes: Long) = now.toEpochMilli() - minutes * 60_000

    @Test
    fun `passphrase strength`() {
        assertEquals(PassphraseStrength.TOO_SHORT, passphraseStrength(""))
        assertEquals(PassphraseStrength.TOO_SHORT, passphraseStrength("abc1234"))
        assertEquals(PassphraseStrength.WEAK, passphraseStrength("aaaaaaaa"))
        assertEquals(PassphraseStrength.WEAK, passphraseStrength("abcdefgh"))
        assertEquals(PassphraseStrength.OK, passphraseStrength("Abcdefg1"))
        assertEquals(PassphraseStrength.OK, passphraseStrength("plainwords"))
        assertEquals(PassphraseStrength.STRONG, passphraseStrength("Rent-due-5th"))
        assertEquals(PassphraseStrength.STRONG, passphraseStrength("correct horse battery"))
    }

    @Test
    fun `export summary`() {
        assertEquals(
            "Saved 23 tasks, locked with your passphrase.",
            exportSummary(ExportResult(23, 40, null, 9_000, encrypted = true)),
        )
        assertEquals(
            "Saved 1 task and 12 AI log entries, as plain text.",
            exportSummary(ExportResult(1, 0, 12, 900, encrypted = false)),
        )
    }

    @Test
    fun `restore summary`() {
        fun merge(added: Int, skipped: Int) = restoreSummary(RestoreResult(RestoreMode.MERGE, added, skipped, 0, 0))
        assertEquals("Added 3 tasks, 20 were already here.", merge(3, 20))
        assertEquals("Added 1 task, 1 was already here.", merge(1, 1))
        assertEquals("Added 4 tasks.", merge(4, 0))
        assertEquals("Everything in it was already here. Nothing changed.", merge(0, 7))
        assertEquals("That backup had no tasks in it.", merge(0, 0))
        assertEquals(
            "Replaced everything with 23 tasks from the backup.",
            restoreSummary(RestoreResult(RestoreMode.REPLACE, 23, 0, 40, 0)),
        )
    }

    @Test
    fun `backup description and time ago`() {
        assertEquals("23 tasks, saved Thu 8 Oct", backupDescription(23, ago(30), now, zone))
        assertEquals("just now", timeAgo(ago(0), now, zone))
        assertEquals("just now", timeAgo(now.toEpochMilli() + 60_000, now, zone))
        assertEquals("5 min ago", timeAgo(ago(5), now, zone))
        assertEquals("3 h ago", timeAgo(ago(180), now, zone))
        assertEquals("yesterday", timeAgo(ago(20 * 60), now, zone))
    }

    @Test
    fun `gmail status line`() {
        assertEquals("Not checked yet. The first check reads the last 30 days.", gmailStatusLine(null, null, now, zone))
        assertEquals(
            "Last checked 5 min ago · found 2 new",
            gmailStatusLine(ago(5), SyncSummary(ago(5), SyncStatus.OK, 2, 30, 0), now, zone),
        )
        assertEquals(
            "Last checked 5 min ago · nothing new",
            gmailStatusLine(ago(5), SyncSummary(ago(5), SyncStatus.OK, 0, 30, 0), now, zone),
        )
        assertEquals(
            "Last checked 3 h ago · couldn't finish: No connection",
            gmailStatusLine(ago(600), SyncSummary(ago(180), SyncStatus.FAILED, 0, 0, 1, "No connection"), now, zone),
        )
        assertEquals("Last checked 3 h ago", gmailStatusLine(ago(180), null, now, zone))
    }
}
