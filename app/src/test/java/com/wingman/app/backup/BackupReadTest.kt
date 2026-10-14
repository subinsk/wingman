package com.wingman.app.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

/** B6: a picked file is peeked at before it's read, and never read past the cap. */
class BackupReadTest {

    /** Counts what was read, to show a wrong file isn't read in full. */
    private class Counting(private val inner: InputStream) : InputStream() {
        var bytesRead = 0L
        override fun read(): Int = inner.read().also { if (it >= 0) bytesRead++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) bytesRead += it }
    }

    /** An endless stream of [byte] after [head]: a "file" too big to ever read whole. */
    private class Endless(private val head: ByteArray, private val byte: Int) : InputStream() {
        private var pos = 0L
        var bytesRead = 0L
        override fun read(): Int = (if (pos < head.size) head[pos.toInt()].toInt() and 0xFF else byte).also { pos++; bytesRead++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            for (i in 0 until len) b[off + i] = read().toByte()
            return len
        }
    }

    @Test
    fun `a backup under the cap comes back whole`() {
        val json = """{"format":"wingman-backup","tasks":[]}""".toByteArray()
        assertArrayEquals(json, readBackupBytes(ByteArrayInputStream(json), maxBytes = 1_000))
        val encrypted = "WGMX".toByteArray() + ByteArray(200) { it.toByte() }
        assertArrayEquals(encrypted, readBackupBytes(ByteArrayInputStream(encrypted), maxBytes = 1_000))
    }

    @Test
    fun `exactly at the cap is fine, one byte over is TooLarge`() {
        val at = "{".toByteArray() + ByteArray(999) { ' '.code.toByte() }
        assertEquals(1_000, readBackupBytes(ByteArrayInputStream(at), maxBytes = 1_000).size)
        try {
            readBackupBytes(ByteArrayInputStream(at + ' '.code.toByte()), maxBytes = 1_000)
            fail()
        } catch (e: BackupException.TooLarge) {
            assertEquals("That file is far too big to be a Wingman backup.", e.message)
        }
    }

    @Test
    fun `a video is refused from its first 64 bytes without reading the rest`() {
        val mp4 = byteArrayOf(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70) + ByteArray(5_000_000)
        val stream = Counting(ByteArrayInputStream(mp4))
        try {
            readBackupBytes(stream, maxBytes = BackupManager.MAX_BYTES)
            fail()
        } catch (e: BackupException.NotABackup) {
            assertEquals("That file isn't a Wingman backup.", e.message)
        }
        assertEquals(BackupFormat.PEEK_BYTES.toLong(), stream.bytesRead)
    }

    @Test
    fun `an endless file that starts like a backup stops at the cap`() {
        val stream = Endless("WGMX".toByteArray(), 0x41)
        try {
            readBackupBytes(stream, maxBytes = 1_000_000)
            fail()
        } catch (e: BackupException.TooLarge) {
            // expected
        }
        assertEquals(1_000_001L, stream.bytesRead)
    }

    @Test
    fun `empty and tiny files aren't backups`() {
        for (bytes in listOf(ByteArray(0), "WGM".toByteArray(), "  ".toByteArray(), "hello".toByteArray())) {
            try {
                readBackupBytes(ByteArrayInputStream(bytes), maxBytes = 1_000)
                fail(String(bytes))
            } catch (e: BackupException.NotABackup) {
                // expected
            }
        }
    }

    @Test
    fun `readUpTo stops at the limit`() {
        val data = ByteArray(300_000) { (it % 251).toByte() }
        val got = readUpTo(ByteArrayInputStream(data), 100_000)
        assertEquals(100_000, got.size)
        assertArrayEquals(data.copyOf(100_000), got)
        assertTrue(readUpTo(ByteArrayInputStream(data), 0).isEmpty())
        assertEquals(300_000, readUpTo(ByteArrayInputStream(data), 1_000_000).size)
    }
}
