package com.wingman.app.voice

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Sample-rate conversion for the 48 kHz (or 44.1 kHz) capture fallback: only 44.1 kHz is guaranteed by
 * AudioRecord, 16 kHz "may work". Windowed-sinc interpolation (Blackman window, [ZERO_CROSSINGS] zero crossings
 * each side) with the cut-off just under the lower Nyquist, so going down doesn't fold high frequencies back
 * into the speech band. Each output's weights are normalised to sum to 1 (a constant signal stays constant);
 * samples past the ends repeat the edge sample.
 *
 * The weights depend only on the fractional phase, and for rates with a common divisor there are few phases
 * (one for 48 → 16 kHz, 160 for 44.1 → 16 kHz), so they're computed once per phase. Plain Kotlin: unit tested.
 */
object Resampler {
    private const val ZERO_CROSSINGS = 16

    /** The cut-off as a fraction of the lower Nyquist frequency; the rest is the filter's transition band. */
    private const val ROLLOFF = 0.9

    /** Above this many distinct phases the weights aren't cached (no common rates get near it). */
    private const val MAX_CACHED_PHASES = 2_048

    fun resample(input: ShortArray, fromRate: Int, toRate: Int, count: Int = input.size): ShortArray {
        require(fromRate > 0 && toRate > 0) { "rates must be positive" }
        require(count in 0..input.size) { "count out of range" }
        if (count == 0) return ShortArray(0)
        if (fromRate == toRate) return input.copyOf(count)

        val divisor = gcd(fromRate, toRate)
        val up = toRate / divisor // output steps per `down` input samples
        val down = fromRate / divisor
        val outCount = (count.toLong() * up / down).toInt()
        // Relative to the input's Nyquist: below 1 when going down, so the filter also removes what would alias.
        val cutoff = min(1.0, toRate.toDouble() / fromRate) * ROLLOFF
        val half = ceil(ZERO_CROSSINGS / cutoff).toInt()
        val width = 2 * half
        val cache = if (up <= MAX_CACHED_PHASES) arrayOfNulls<DoubleArray>(up) else null

        val output = ShortArray(outCount)
        for (n in 0 until outCount) {
            val position = n.toLong() * down
            val base = (position / up).toInt() // the input sample at or just before this output
            val phase = (position % up).toInt()
            val weights = cache?.let { it[phase] ?: weights(phase.toDouble() / up, half, cutoff).also { w -> it[phase] = w } }
                ?: weights(phase.toDouble() / up, half, cutoff)
            var sum = 0.0
            val first = base - half + 1
            for (j in 0 until width) {
                val k = (first + j).coerceIn(0, count - 1)
                sum += weights[j] * input[k]
            }
            output[n] = sum.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return output
    }

    /**
     * The [half] × 2 weights for an output [frac] of a sample after the base input sample; weight j applies to
     * input `base - half + 1 + j`, at distance `frac + half - 1 - j` from the output.
     */
    private fun weights(frac: Double, half: Int, cutoff: Double): DoubleArray {
        val w = DoubleArray(2 * half)
        var total = 0.0
        for (j in w.indices) {
            val distance = frac + half - 1 - j
            val value = sinc(cutoff * distance) * blackman(distance / half)
            w[j] = value
            total += value
        }
        for (j in w.indices) w[j] /= total
        return w
    }

    private fun sinc(x: Double): Double = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)

    /** Blackman window over [-1, 1]; zero outside. */
    private fun blackman(x: Double): Double =
        if (x <= -1.0 || x >= 1.0) 0.0 else 0.42 + 0.5 * cos(PI * x) + 0.08 * cos(2 * PI * x)

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    /** How many output samples [resample] makes from [count] input samples. */
    fun outputCount(count: Int, fromRate: Int, toRate: Int): Int {
        if (fromRate == toRate) return count
        val divisor = gcd(fromRate, toRate)
        return (count.toLong() * (toRate / divisor) / (fromRate / divisor)).toInt()
    }
}
