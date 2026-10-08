package com.wingman.app.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

// Plain Kotlin, no Android imports: unit tested.

/** What the model is fed: 16 kHz, mono, 16-bit PCM (LiteRT-LM decodes WAV/FLAC/MP3 with miniaudio, not raw PCM). */
const val VOICE_SAMPLE_RATE = 16_000

/** Gemma's audio encoder takes at most 30 s per clip. */
const val MAX_CLIP_MS = 30_000

/**
 * A complete in-memory WAV file: the canonical 44-byte RIFF header (PCM, mono, 16-bit) followed by the samples,
 * little-endian. This is what `Content.AudioBytes` needs.
 */
object WavWriter {
    const val HEADER_BYTES = 44

    fun wav(samples: ShortArray, sampleRate: Int = VOICE_SAMPLE_RATE, count: Int = samples.size): ByteArray {
        require(sampleRate > 0) { "sample rate must be positive" }
        require(count in 0..samples.size) { "count out of range" }
        val dataBytes = count * BYTES_PER_SAMPLE
        val buffer = ByteBuffer.allocate(HEADER_BYTES + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(ascii("RIFF"))
        buffer.putInt(36 + dataBytes) // the rest of the file after this field
        buffer.put(ascii("WAVE"))
        buffer.put(ascii("fmt "))
        buffer.putInt(16) // fmt chunk size for PCM
        buffer.putShort(1) // audio format: PCM
        buffer.putShort(CHANNELS.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * CHANNELS * BYTES_PER_SAMPLE) // byte rate
        buffer.putShort((CHANNELS * BYTES_PER_SAMPLE).toShort()) // block align
        buffer.putShort(16) // bits per sample
        buffer.put(ascii("data"))
        buffer.putInt(dataBytes)
        for (i in 0 until count) buffer.putShort(samples[i])
        return buffer.array()
    }

    private fun ascii(tag: String) = tag.toByteArray(Charsets.US_ASCII)

    private const val CHANNELS = 1
    private const val BYTES_PER_SAMPLE = 2
}

/** The fields of a PCM WAV header, read back (tests, and a sanity check before a clip goes to the model). */
data class WavInfo(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val dataBytes: Int,
) {
    val durationMs: Long get() = dataBytes.toLong() * 1000 / (sampleRate.toLong() * channels * (bitsPerSample / 8))

    companion object {
        /** Null unless [bytes] starts with the canonical 44-byte PCM header [WavWriter] writes. */
        fun parse(bytes: ByteArray): WavInfo? {
            if (bytes.size < WavWriter.HEADER_BYTES) return null
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun tag(at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
            if (tag(0) != "RIFF" || tag(8) != "WAVE" || tag(12) != "fmt " || tag(36) != "data") return null
            if (b.getInt(4) != bytes.size - 8 || b.getShort(20).toInt() != 1) return null
            val dataBytes = b.getInt(40)
            if (dataBytes != bytes.size - WavWriter.HEADER_BYTES) return null
            return WavInfo(
                sampleRate = b.getInt(24),
                channels = b.getShort(22).toInt(),
                bitsPerSample = b.getShort(34).toInt(),
                dataBytes = dataBytes,
            )
        }
    }
}
