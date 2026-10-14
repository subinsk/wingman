package com.wingman.app.backup

import java.io.ByteArrayOutputStream
import java.io.InputStream

// Reading a picked file without trusting its size. Plain Kotlin (java.io only): unit tested.

/**
 * The bytes of a backup file from [input], read with care because the user may have picked anything (a video by
 * mistake): the first [BackupFormat.PEEK_BYTES] are checked ([BackupFormat.looksLikeBackup]) before the rest is
 * read, so another kind of file is turned away at once ([BackupException.NotABackup]); a file is never read past
 * [maxBytes] ([BackupException.TooLarge]). Stream errors are the caller's to map.
 */
fun readBackupBytes(input: InputStream, maxBytes: Int): ByteArray {
    val head = readUpTo(input, BackupFormat.PEEK_BYTES)
    if (!BackupFormat.looksLikeBackup(head)) throw BackupException.NotABackup()
    val rest = readUpTo(input, maxBytes + 1 - head.size)
    if (head.size + rest.size > maxBytes) throw BackupException.TooLarge()
    return head + rest
}

/** At most [limit] bytes from [input] (InputStream.readNBytes is API 33+). */
internal fun readUpTo(input: InputStream, limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(minOf(64 * 1024, maxOf(limit, 1)))
    while (out.size() < limit) {
        val read = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}
