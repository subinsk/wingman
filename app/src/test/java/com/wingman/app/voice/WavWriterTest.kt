package com.wingman.app.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavWriterTest {

    private fun le(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private fun tag(bytes: ByteArray, at: Int) = String(bytes, at, 4, Charsets.US_ASCII)

    @Test
    fun `writes the canonical 44-byte PCM header`() {
        val wav = WavWriter.wav(ShortArray(16_000), 16_000)
        val b = le(wav)
        assertEquals(44 + 32_000, wav.size)
        assertEquals("RIFF", tag(wav, 0))
        assertEquals(wav.size - 8, b.getInt(4))
        assertEquals("WAVE", tag(wav, 8))
        assertEquals("fmt ", tag(wav, 12))
        assertEquals(16, b.getInt(16)) // fmt chunk size
        assertEquals(1, b.getShort(20).toInt()) // PCM
        assertEquals(1, b.getShort(22).toInt()) // mono
        assertEquals(16_000, b.getInt(24))
        assertEquals(32_000, b.getInt(28)) // byte rate
        assertEquals(2, b.getShort(32).toInt()) // block align
        assertEquals(16, b.getShort(34).toInt()) // bits
        assertEquals("data", tag(wav, 36))
        assertEquals(32_000, b.getInt(40))
    }

    @Test
    fun `samples follow the header, little-endian, including negatives and extremes`() {
        val samples = shortArrayOf(1, -1, Short.MAX_VALUE, Short.MIN_VALUE, 0x1234)
        val wav = WavWriter.wav(samples)
        val data = wav.copyOfRange(44, wav.size)
        assertArrayEquals(
            byteArrayOf(1, 0, -1, -1, -1, 0x7F, 0, -128, 0x34, 0x12),
            data,
        )
    }

    @Test
    fun `count writes only the filled part of a buffer`() {
        val wav = WavWriter.wav(ShortArray(1_000) { 7 }, count = 3)
        assertEquals(44 + 6, wav.size)
        assertEquals(6, le(wav).getInt(40))
        assertEquals(42, le(wav).getInt(4))
    }

    @Test
    fun `an empty clip is a valid header with no data`() {
        val wav = WavWriter.wav(ShortArray(0))
        assertEquals(44, wav.size)
        assertEquals(WavInfo(16_000, 1, 16, 0), WavInfo.parse(wav))
    }

    @Test
    fun `WavInfo reads back what was written, with the duration`() {
        val info = WavInfo.parse(WavWriter.wav(ShortArray(48_000), 16_000))!!
        assertEquals(16_000, info.sampleRate)
        assertEquals(1, info.channels)
        assertEquals(16, info.bitsPerSample)
        assertEquals(3_000, info.durationMs)
    }

    @Test
    fun `WavInfo rejects raw PCM, a truncated file and a wrong size field`() {
        assertNull(WavInfo.parse(ByteArray(100)))
        val wav = WavWriter.wav(ShortArray(100))
        assertNull(WavInfo.parse(wav.copyOf(60)))
        assertNull(WavInfo.parse(wav.copyOf(30)))
        val grown = wav + byteArrayOf(0, 0)
        assertNull(WavInfo.parse(grown))
    }
}
