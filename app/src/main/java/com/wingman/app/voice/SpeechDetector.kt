package com.wingman.app.voice

import kotlin.math.log10
import kotlin.math.max

/** Why a recording ended. */
enum class StopReason {
    /** Speech, then [SpeechDetector.silenceToStopMs] of quiet. */
    SILENCE,

    /** Nothing that sounded like speech within [SpeechDetector.noSpeechTimeoutMs]. */
    NO_SPEECH,

    /** Hit the clip limit ([MAX_CLIP_MS]). */
    MAX_LENGTH,

    /** The user tapped stop. */
    STOPPED,
}

/**
 * A simple energy VAD for "stop when they've finished talking", plus the level meter. Fed raw PCM in any chunk
 * size; it works on 20 ms frames.
 *
 * - A frame is speech when its RMS is above both [MIN_SPEECH_DB] and the noise floor + [SPEECH_MARGIN_DB].
 * - The floor starts as the quietest of the first [CALIBRATION_FRAMES] frames (nobody starts talking within
 *   100 ms of the tap), then drops at once to any quieter frame and otherwise rises by [FLOOR_RISE_DB] a frame.
 *   Speech keeps dipping between words, which pulls the floor back down; a steady hum (a fan, traffic) doesn't,
 *   so it's learned as background.
 * - Speech counts as heard after [minSpeechMs] of speech frames in total, so a click or a cough isn't enough.
 * - Stops: [StopReason.SILENCE] after [silenceToStopMs] of quiet following speech; [StopReason.NO_SPEECH] when
 *   nothing was heard by [noSpeechTimeoutMs]; [StopReason.MAX_LENGTH] at [maxMs].
 *
 * Plain Kotlin: unit tested.
 */
class SpeechDetector(
    sampleRate: Int,
    val silenceToStopMs: Int = 1_500,
    val minSpeechMs: Int = 300,
    val noSpeechTimeoutMs: Int = 8_000,
    val maxMs: Int = MAX_CLIP_MS,
) {
    private val frameSamples = max(1, sampleRate / FRAMES_PER_SECOND)
    private var frameSumSquares = 0.0
    private var frameFill = 0

    private var noiseFloorDb: Double? = null
    private var framesSeen = 0L
    private var speechFrames = 0L
    private var framesSinceSpeech = 0L

    /** Whether enough speech has been heard to count ([minSpeechMs]). */
    var heardSpeech: Boolean = false
        private set

    /** 0..1 for the level meter: fast attack, slow release. */
    var level: Float = 0f
        private set

    /** How much audio has been fed, in milliseconds. */
    val elapsedMs: Long get() = framesSeen * FRAME_MS

    /** Feeds [count] samples of [chunk]; returns why to stop, or null to keep recording. */
    fun feed(chunk: ShortArray, count: Int = chunk.size): StopReason? {
        var decision: StopReason? = null
        for (i in 0 until count) {
            val s = chunk[i].toDouble()
            frameSumSquares += s * s
            frameFill++
            if (frameFill == frameSamples) {
                val reason = endFrame()
                if (decision == null) decision = reason
            }
        }
        return decision
    }

    private fun endFrame(): StopReason? {
        val meanSquare = frameSumSquares / frameFill
        frameSumSquares = 0.0
        frameFill = 0
        val db = dbfs(meanSquare)
        framesSeen++

        val calibrating = framesSeen <= CALIBRATION_FRAMES
        val floor = noiseFloorDb
        val speech = !calibrating && floor != null && db > max(MIN_SPEECH_DB, floor + SPEECH_MARGIN_DB)
        noiseFloorDb = when {
            floor == null -> db
            calibrating -> minOf(floor, db)
            else -> minOf(db, floor + FLOOR_RISE_DB)
        }
        if (speech) {
            speechFrames++
            framesSinceSpeech = 0
            if (speechFrames * FRAME_MS >= minSpeechMs) heardSpeech = true
        } else {
            framesSinceSpeech++
        }

        val target = ((db - METER_FLOOR_DB) / (METER_CEILING_DB - METER_FLOOR_DB)).coerceIn(0.0, 1.0).toFloat()
        level = if (target >= level) target else max(target, level * METER_RELEASE)

        return when {
            heardSpeech && framesSinceSpeech * FRAME_MS >= silenceToStopMs -> StopReason.SILENCE
            elapsedMs >= maxMs -> StopReason.MAX_LENGTH
            !heardSpeech && elapsedMs >= noSpeechTimeoutMs -> StopReason.NO_SPEECH
            else -> null
        }
    }

    companion object {
        private const val FRAMES_PER_SECOND = 50
        const val FRAME_MS = 1000L / FRAMES_PER_SECOND

        /** Anything quieter than this is never speech, however quiet the room. */
        const val MIN_SPEECH_DB = -50.0

        /** How far above the noise floor a frame must be to count as speech. */
        const val SPEECH_MARGIN_DB = 12.0

        /** The first 100 ms only measure the room. */
        const val CALIBRATION_FRAMES = 5

        /** How fast the floor creeps up towards a steady sound: 0.1 dB a frame, 5 dB a second. */
        private const val FLOOR_RISE_DB = 0.1

        private const val METER_FLOOR_DB = -60.0
        private const val METER_CEILING_DB = -10.0
        private const val METER_RELEASE = 0.85f

        /** Mean square of 16-bit samples to dB relative to full scale; digital silence is -100 dB. */
        fun dbfs(meanSquare: Double): Double {
            if (meanSquare <= 0.0) return -100.0
            return max(-100.0, 10 * log10(meanSquare / (32_768.0 * 32_768.0)))
        }
    }
}
