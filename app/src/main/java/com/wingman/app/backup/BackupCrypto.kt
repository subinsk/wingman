package com.wingman.app.backup

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based encryption for backups, JDK crypto only (`javax.crypto`; works the same on Android API 26+ and
 * in JVM unit tests). PBKDF2-HMAC-SHA256 at [ITERATIONS] iterations with a random 16-byte salt derives an AES-256
 * key; AES-GCM with a random 12-byte IV and a 128-bit tag encrypts.
 *
 * File format (`.wgmx`), as in the research notes:
 * `"WGMX"(4) | version(1) | iterations u32 big-endian(4) | salt(16) | iv(12) | ciphertext + tag`.
 * The whole 37-byte header is the GCM associated data, so changing any of it (say, the iteration count) fails
 * the tag check like a wrong passphrase. GCM can't tell a wrong passphrase from a changed file; both are
 * [BackupException.WrongPassphrase].
 */
object BackupCrypto {
    private val MAGIC = "WGMX".toByteArray(Charsets.US_ASCII)
    const val VERSION: Byte = 1

    /** OWASP's figure for PBKDF2-HMAC-SHA256. About a second on a phone; always run it off the main thread. */
    const val ITERATIONS = 600_000

    /** What a file may ask for: below is too weak to have come from us, above is a denial of service. */
    private val ITERATION_RANGE = 100_000..10_000_000

    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    const val HEADER_BYTES = 4 + 1 + 4 + SALT_BYTES + IV_BYTES

    /** Whether [bytes] start like an encrypted backup (the magic only; [decrypt] checks the rest). */
    fun isEncrypted(bytes: ByteArray): Boolean =
        bytes.size >= MAGIC.size && MAGIC.indices.all { bytes[it] == MAGIC[it] }

    fun encrypt(
        plain: ByteArray,
        passphrase: CharArray,
        iterations: Int = ITERATIONS,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        require(iterations in ITERATION_RANGE) { "iterations out of range" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC).put(VERSION).putInt(iterations).put(salt).put(iv)
            .array()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(passphrase, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(header)
        return header + cipher.doFinal(plain)
    }

    /** Throws [BackupException.WrongPassphrase], [BackupException.TooNew] or [BackupException.Damaged]. */
    fun decrypt(file: ByteArray, passphrase: CharArray): ByteArray {
        if (!isEncrypted(file)) throw BackupException.NotABackup()
        if (file.size < HEADER_BYTES + TAG_BITS / 8) throw BackupException.Damaged("the file is cut short")
        val buffer = ByteBuffer.wrap(file)
        buffer.position(MAGIC.size)
        val version = buffer.get()
        if (version > VERSION) throw BackupException.TooNew()
        if (version != VERSION) throw BackupException.Damaged("unknown format version $version")
        val iterations = buffer.int
        if (iterations !in ITERATION_RANGE) throw BackupException.Damaged("bad key settings")
        val salt = ByteArray(SALT_BYTES).also(buffer::get)
        val iv = ByteArray(IV_BYTES).also(buffer::get)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        return try {
            cipher.init(Cipher.DECRYPT_MODE, key(passphrase, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(file, 0, HEADER_BYTES)
            cipher.doFinal(file, HEADER_BYTES, file.size - HEADER_BYTES)
        } catch (e: AEADBadTagException) {
            throw BackupException.WrongPassphrase(e)
        } catch (e: GeneralSecurityException) {
            throw BackupException.Damaged("it couldn't be decrypted", e)
        }
    }

    private fun key(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
}
