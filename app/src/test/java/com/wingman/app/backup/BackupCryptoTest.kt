package com.wingman.app.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer

class BackupCryptoTest {

    private val plain = """{"format":"wingman-backup","tasks":[{"title":"Pay rent ₹"}]}""".toByteArray()
    private val pass = "correct horse battery".toCharArray()

    /** The real iteration count once; the rest use the minimum the format accepts, to keep the tests quick. */
    private fun seal(data: ByteArray = plain, passphrase: CharArray = pass) =
        BackupCrypto.encrypt(data, passphrase, iterations = 100_000)

    private inline fun <reified E : BackupException> expect(block: () -> Unit): E {
        try {
            block()
        } catch (e: BackupException) {
            if (e is E) return e
            fail("expected ${E::class.simpleName}, got $e")
        }
        fail("expected ${E::class.simpleName}, nothing thrown")
        throw AssertionError()
    }

    @Test
    fun `round trip at the real 600k iterations`() {
        val sealed = BackupCrypto.encrypt(plain, pass)
        assertArrayEquals(plain, BackupCrypto.decrypt(sealed, pass))
        assertEquals(600_000, ByteBuffer.wrap(sealed, 5, 4).int)
    }

    @Test
    fun `file layout is magic, version, iterations, salt, iv, then ciphertext and tag`() {
        val sealed = seal()
        assertEquals("WGMX", String(sealed, 0, 4, Charsets.US_ASCII))
        assertEquals(1, sealed[4].toInt())
        assertEquals(100_000, ByteBuffer.wrap(sealed, 5, 4).int)
        assertEquals(37, BackupCrypto.HEADER_BYTES)
        // AES-GCM adds a 16-byte tag and no padding.
        assertEquals(37 + plain.size + 16, sealed.size)
        assertTrue(BackupCrypto.isEncrypted(sealed))
        assertFalse(BackupCrypto.isEncrypted(plain))
    }

    @Test
    fun `salt and iv are fresh every time`() {
        val a = seal()
        val b = seal()
        assertNotEquals(a.copyOfRange(9, 37).toList(), b.copyOfRange(9, 37).toList())
        assertNotEquals(a.toList(), b.toList())
    }

    @Test
    fun `a wrong passphrase is WrongPassphrase`() {
        val sealed = seal()
        expect<BackupException.WrongPassphrase> { BackupCrypto.decrypt(sealed, "correct horse battery!".toCharArray()) }
        expect<BackupException.WrongPassphrase> { BackupCrypto.decrypt(sealed, CharArray(0)) }
    }

    @Test
    fun `the passphrase is case- and unicode-exact`() {
        val sealed = seal(passphrase = "Ünïcødé pass".toCharArray())
        assertArrayEquals(plain, BackupCrypto.decrypt(sealed, "Ünïcødé pass".toCharArray()))
        expect<BackupException.WrongPassphrase> { BackupCrypto.decrypt(sealed, "ünïcødé pass".toCharArray()) }
    }

    @Test
    fun `a changed byte anywhere fails the tag check`() {
        val sealed = seal()
        // The salt, the iv, the ciphertext and the tag; the header is authenticated too (AAD).
        for (index in listOf(9, 25, 30, 40, sealed.size - 1)) {
            val tampered = sealed.copyOf().also { it[index] = (it[index].toInt() xor 0x01).toByte() }
            expect<BackupException.WrongPassphrase> { BackupCrypto.decrypt(tampered, pass) }
        }
    }

    @Test
    fun `a changed iteration count fails too`() {
        val sealed = seal()
        ByteBuffer.wrap(sealed).putInt(5, 100_001)
        expect<BackupException.WrongPassphrase> { BackupCrypto.decrypt(sealed, pass) }
    }

    @Test
    fun `a truncated file is Damaged`() {
        val sealed = seal()
        expect<BackupException.Damaged> { BackupCrypto.decrypt(sealed.copyOf(20), pass) }
        expect<BackupException.Damaged> { BackupCrypto.decrypt(sealed.copyOf(37 + 15), pass) }
        // Cut inside the ciphertext: the tag no longer matches.
        expect<BackupException.WrongPassphrase> { BackupCrypto.decrypt(sealed.copyOf(sealed.size - 3), pass) }
    }

    @Test
    fun `iteration counts outside the sane range are Damaged, before any key work`() {
        for (iterations in listOf(0, 99_999, 10_000_001, -1)) {
            val sealed = seal()
            ByteBuffer.wrap(sealed).putInt(5, iterations)
            expect<BackupException.Damaged> { BackupCrypto.decrypt(sealed, pass) }
        }
    }

    @Test
    fun `a newer format version is TooNew, an unknown older one Damaged`() {
        val newer = seal().also { it[4] = 2 }
        expect<BackupException.TooNew> { BackupCrypto.decrypt(newer, pass) }
        val zero = seal().also { it[4] = 0 }
        expect<BackupException.Damaged> { BackupCrypto.decrypt(zero, pass) }
    }

    @Test
    fun `something that isn't an encrypted backup is NotABackup`() {
        expect<BackupException.NotABackup> { BackupCrypto.decrypt(plain, pass) }
        expect<BackupException.NotABackup> { BackupCrypto.decrypt(ByteArray(0), pass) }
    }

    @Test
    fun `an empty payload round-trips`() {
        assertArrayEquals(ByteArray(0), BackupCrypto.decrypt(seal(ByteArray(0)), pass))
    }
}
