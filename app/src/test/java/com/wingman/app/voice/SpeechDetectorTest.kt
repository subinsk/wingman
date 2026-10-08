package com.wingman.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

class SpeechDetectorTest {

    private val rate = 16_000

    /** [ms] of a 220 Hz tone whose RMS is [db] dBFS (a sine's peak is √2 × its RMS). */
    private fun tone(ms: Int, db: Double): ShortArray {
        val amplitude = 32_768 * 10.0.pow(db / 20) * sqrt2
        return ShortArray(rate * ms / 1000) { i -> (amplitude * sin(2 * PI * 220 * i / rate)).toInt().toShort() }
    }

    /** White-ish noise at roughly [db] dBFS RMS. */
    private fun noise(ms: Int, db: Double, seed: Int = 1): ShortArray {
        val random = Random(seed)
        val amplitude = 32_768 * 10.0.pow(db / 20) * sqrt3 // uniform noise: RMS = amplitude / √3
        return ShortArray(rate * ms / 1000) { (amplitude * (random.nextDouble() * 2 - 1)).toInt().toShort() }
    }

    private fun silence(ms: Int) = ShortArray(rate * ms / 1000)

    /** Feeds [audio] in 20 ms chunks (like the recorder); returns the first stop and when it happened. */
    private fun SpeechDetector.run(vararg audio: ShortArray): Pair<StopReason?, Long> {
        val all = audio.reduce { a, b -> a + b }
        var i = 0
        while (i < all.size) {
            val chunk = all.copyOfRange(i, minOf(all.size, i + 320))
            feed(chunk)?.let { return it to elapsedMs }
            i += 320
        }
        return null to elapsedMs
    }

    @Test
    fun `speech then 1_5 s of quiet stops on silence`() {
        val detector = SpeechDetector(rate)
        val (reason, at) = detector.run(silence(500), tone(2_000, -25.0), silence(3_000))
        assertEquals(StopReason.SILENCE, reason)
        assertTrue(detector.heardSpeech)
        assertEquals(2_500L + 1_500, at)
    }

    @Test
    fun `a pause shorter than the silence limit doesn't stop it`() {
        val detector = SpeechDetector(rate)
        val (reason, _) = detector.run(tone(1_000, -25.0), silence(1_200), tone(1_000, -25.0), silence(1_000))
        assertNull(reason)
        assertTrue(detector.heardSpeech)
    }

    @Test
    fun `nothing said stops at the no-speech timeout`() {
        val detector = SpeechDetector(rate, noSpeechTimeoutMs = 8_000)
        val (reason, at) = detector.run(silence(10_000))
        assertEquals(StopReason.NO_SPEECH, reason)
        assertFalse(detector.heardSpeech)
        assertEquals(8_000L, at)
    }

    /** Syllables: 240 ms of voice, 60 ms between, as long as [ms]. */
    private fun talking(ms: Int, db: Double = -20.0): ShortArray {
        val syllable = tone(240, db) + silence(60)
        return (0 until ms / 300).map { syllable }.reduce { a, b -> a + b }
    }

    @Test
    fun `talking without a break stops at the clip limit`() {
        val detector = SpeechDetector(rate)
        val (reason, at) = detector.run(talking(31_000))
        assertEquals(StopReason.MAX_LENGTH, reason)
        assertEquals(MAX_CLIP_MS.toLong(), at)
        assertTrue(detector.heardSpeech)
    }

    @Test
    fun `talking from the very first moment still counts`() {
        val detector = SpeechDetector(rate)
        val (reason, _) = detector.run(talking(3_000), silence(2_000))
        assertEquals(StopReason.SILENCE, reason)
        assertTrue(detector.heardSpeech)
    }

    @Test
    fun `a steady hum from the start is background, not speech`() {
        val detector = SpeechDetector(rate)
        val (reason, at) = detector.run(tone(9_000, -30.0))
        assertEquals(StopReason.NO_SPEECH, reason)
        assertEquals(8_000L, at)
    }

    @Test
    fun `a hum that starts later is learned as background after a few seconds`() {
        val detector = SpeechDetector(rate)
        val (reason, at) = detector.run(silence(500), tone(20_000, -30.0))
        // It sounds like speech at first, until the floor has crept up to it; then it's quiet that stops it.
        assertEquals(StopReason.SILENCE, reason)
        assertTrue("stopped at $at", at < 20_000)
    }

    @Test
    fun `a click is not speech`() {
        val detector = SpeechDetector(rate, noSpeechTimeoutMs = 3_000)
        val (reason, _) = detector.run(silence(500), tone(60, -10.0), silence(3_000))
        assertEquals(StopReason.NO_SPEECH, reason)
        assertFalse(detector.heardSpeech)
    }

    @Test
    fun `steady background noise isn't speech, talking over it is`() {
        val quietRoom = SpeechDetector(rate, noSpeechTimeoutMs = 4_000)
        assertEquals(StopReason.NO_SPEECH, quietRoom.run(noise(5_000, -40.0)).first)

        val detector = SpeechDetector(rate)
        val (reason, _) = detector.run(noise(1_000, -40.0), tone(1_500, -18.0), noise(2_000, -40.0, seed = 2))
        assertEquals(StopReason.SILENCE, reason)
        assertTrue(detector.heardSpeech)
    }

    @Test
    fun `very quiet audio is never speech, even in a silent room`() {
        val detector = SpeechDetector(rate, noSpeechTimeoutMs = 3_000)
        assertEquals(StopReason.NO_SPEECH, detector.run(silence(500), tone(3_000, -55.0)).first)
    }

    @Test
    fun `the meter rises with speech and falls back in silence`() {
        val detector = SpeechDetector(rate)
        detector.run(tone(500, -20.0))
        val loud = detector.level
        assertTrue("loud level $loud", loud > 0.7f)
        detector.run(silence(400))
        assertTrue("after silence ${detector.level}", detector.level < 0.1f)
        assertTrue(detector.level >= 0f)
    }

    @Test
    fun `chunk size doesn't matter`() {
        val audio = silence(300) + tone(1_000, -25.0) + silence(2_000)
        val whole = SpeechDetector(rate)
        val reasonWhole = whole.feed(audio)
        val odd = SpeechDetector(rate)
        var reasonOdd: StopReason? = null
        var i = 0
        while (i < audio.size && reasonOdd == null) {
            reasonOdd = odd.feed(audio.copyOfRange(i, minOf(audio.size, i + 77)))
            i += 77
        }
        assertEquals(StopReason.SILENCE, reasonWhole)
        assertEquals(reasonWhole, reasonOdd)
    }

    @Test
    fun `dBFS of full-scale and silence`() {
        assertEquals(0.0, SpeechDetector.dbfs(32_768.0 * 32_768.0), 1e-9)
        assertEquals(-100.0, SpeechDetector.dbfs(0.0), 0.0)
        assertEquals(-6.02, SpeechDetector.dbfs(16_384.0 * 16_384.0), 0.01)
    }

    private companion object {
        val sqrt2 = kotlin.math.sqrt(2.0)
        val sqrt3 = kotlin.math.sqrt(3.0)
    }
}
