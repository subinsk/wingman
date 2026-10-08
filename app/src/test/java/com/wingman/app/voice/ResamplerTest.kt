package com.wingman.app.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class ResamplerTest {

    private fun tone(rate: Int, hz: Double, seconds: Double, amplitude: Double = 10_000.0) =
        ShortArray((rate * seconds).toInt()) { i -> (amplitude * sin(2 * PI * hz * i / rate)).roundToInt().toShort() }

    private fun rms(samples: ShortArray, from: Int = 0, to: Int = samples.size): Double {
        var sum = 0.0
        for (i in from until to) sum += samples[i].toDouble() * samples[i]
        return sqrt(sum / (to - from))
    }

    @Test
    fun `48 kHz to 16 kHz gives a third of the samples`() {
        assertEquals(16_000, Resampler.resample(ShortArray(48_000), 48_000, 16_000).size)
        assertEquals(16_000, Resampler.outputCount(48_000, 48_000, 16_000))
        assertEquals(333, Resampler.resample(ShortArray(1_000), 48_000, 16_000).size)
    }

    @Test
    fun `44_1 kHz to 16 kHz length`() {
        assertEquals(16_000, Resampler.resample(ShortArray(44_100), 44_100, 16_000).size)
        assertEquals(Resampler.outputCount(12_345, 44_100, 16_000), Resampler.resample(ShortArray(12_345), 44_100, 16_000).size)
    }

    @Test
    fun `same rate is a copy of the counted part`() {
        val input = shortArrayOf(1, 2, 3, 4, 5)
        assertArrayEquals(shortArrayOf(1, 2, 3), Resampler.resample(input, 16_000, 16_000, count = 3))
    }

    @Test
    fun `empty input gives empty output`() {
        assertEquals(0, Resampler.resample(ShortArray(10), 48_000, 16_000, count = 0).size)
    }

    @Test
    fun `a constant level stays the same, edges included`() {
        val out = Resampler.resample(ShortArray(4_800) { 1_000 }, 48_000, 16_000)
        assertTrue(out.all { abs(it - 1_000) <= 1 })
        val out44 = Resampler.resample(ShortArray(4_410) { -2_500 }, 44_100, 16_000)
        assertTrue(out44.all { abs(it + 2_500) <= 1 })
    }

    @Test
    fun `a speech-band tone comes through with the same pitch and level`() {
        for (from in intArrayOf(48_000, 44_100)) {
            val out = Resampler.resample(tone(from, 440.0, 1.0), from, 16_000)
            val expected = tone(16_000, 440.0, 1.0)
            // Away from the edges, sample by sample.
            var worst = 0
            for (i in 500 until out.size - 500) worst = maxOf(worst, abs(out[i] - expected[i]))
            assertTrue("$from Hz: worst error $worst", worst < 150) // 1.5 % of the amplitude
        }
    }

    @Test
    fun `a tone above the new Nyquist is filtered out instead of folding into the speech band`() {
        val input = tone(48_000, 12_000.0, 1.0)
        val out = Resampler.resample(input, 48_000, 16_000)
        val ratio = rms(out, 200, out.size - 200) / rms(input)
        assertTrue("12 kHz leaked through at ${"%.4f".format(ratio)}", ratio < 0.01)
    }

    @Test
    fun `loud input is clamped, never wraps around`() {
        val square = ShortArray(4_800) { if ((it / 24) % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE }
        val out = Resampler.resample(square, 48_000, 16_000)
        // Ringing past full scale clamps; a wrapped sample would flip sign mid-plateau.
        for (i in 20 until out.size - 20) {
            val phase = ((i * 3) / 24) % 2
            if ((i * 3) % 24 in 6..18) assertTrue("sample $i = ${out[i]}", if (phase == 0) out[i] > 0 else out[i] < 0)
        }
    }

    @Test
    fun `upsampling works too`() {
        val out = Resampler.resample(tone(8_000, 300.0, 0.5), 8_000, 16_000)
        assertEquals(8_000, out.size)
        val expected = tone(16_000, 300.0, 0.5)
        for (i in 200 until out.size - 200) assertTrue(abs(out[i] - expected[i]) < 200)
    }
}
