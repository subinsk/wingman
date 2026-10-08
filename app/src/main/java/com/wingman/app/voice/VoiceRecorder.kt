package com.wingman.app.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** One finished recording: a complete 16 kHz mono PCM16 WAV file, ready for [VoiceParser.transcribe]. */
class VoiceClip(
    val wav: ByteArray,
    val durationMs: Long,
    /** False when the detector never heard speech (the UI can say so without asking the model). */
    val heardSpeech: Boolean,
    val stopReason: StopReason,
    /** The rate the mic actually ran at (16 kHz, or 48/44.1 kHz resampled to 16 kHz). */
    val captureRate: Int,
)

/** Recording couldn't start or broke off; [message] is plain enough to show. */
open class VoiceRecordException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** RECORD_AUDIO isn't granted. The UI asks for it (the manifest declares it). */
class MicPermissionException : VoiceRecordException("I need the microphone permission to listen.")

/**
 * Records one voice note from the mic while the app is on screen (no foreground service, so never in the
 * background: Android hands background apps silence anyway).
 *
 * - AudioRecord, `VOICE_RECOGNITION` source, mono PCM16 at 16 kHz. Only 44.1 kHz is guaranteed on every device,
 *   so if 16 kHz won't open it captures at 48 kHz (then 44.1 kHz) and [Resampler] converts at the end.
 * - Stops on its own after about 1.5 s of quiet once speech was heard, after 8 s with no speech, or at 30 s
 *   ([SpeechDetector]); [stop] ends it early and keeps what was said. Cancelling the caller discards it.
 * - [level] (0..1) drives the UI's level meter; [recording] and [elapsedMs] its state.
 * - One recording at a time: a second [record] while one runs throws.
 */
@Singleton
class VoiceRecorder @Inject constructor(@ApplicationContext private val context: Context) {

    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val stopLatch = StopLatch()

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * Ends the recording in progress; [record] returns what was captured ([StopReason.STOPPED]). A tap just before
     * the recording starts counts too ([StopLatch]): that [record] returns an empty clip without opening the mic.
     */
    fun stop() {
        stopLatch.request(SystemClock.elapsedRealtime())
    }

    /**
     * Records until the speaker stops, [stop], or [maxMs]. Runs on IO; cancellation releases the mic and discards
     * the audio. Throws [MicPermissionException] or [VoiceRecordException].
     */
    suspend fun record(maxMs: Int = MAX_CLIP_MS): VoiceClip = withContext(Dispatchers.IO) {
        if (!hasPermission()) throw MicPermissionException()
        if (!_recording.compareAndSet(expect = false, update = true)) throw VoiceRecordException("Already listening.")
        _elapsedMs.value = 0
        try {
            if (stopLatch.begin(SystemClock.elapsedRealtime())) {
                Log.i(TAG, "Stopped before it started")
                return@withContext VoiceClip(WavWriter.wav(ShortArray(0)), 0, false, StopReason.STOPPED, VOICE_SAMPLE_RATE)
            }
            capture(maxMs.coerceIn(1_000, MAX_CLIP_MS))
        } finally {
            stopLatch.end()
            _level.value = 0f
            _recording.value = false
        }
    }

    @SuppressLint("MissingPermission") // Checked in record().
    private suspend fun capture(maxMs: Int): VoiceClip {
        val (mic, rate) = open()
        val chunk = ShortArray(rate / 50) // 20 ms
        val pcm = ShortArray((rate.toLong() * maxMs / 1000).toInt())
        var filled = 0
        val detector = SpeechDetector(rate, maxMs = maxMs)
        var reason: StopReason
        try {
            try {
                mic.startRecording()
            } catch (e: IllegalStateException) {
                throw VoiceRecordException("The microphone is busy. Close any app that's recording and try again.", e)
            }
            if (mic.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw VoiceRecordException("The microphone is busy. Close any app that's recording and try again.")
            }
            while (true) {
                currentCoroutineContext().ensureActive()
                val wanted = minOf(chunk.size, pcm.size - filled)
                val read = mic.read(chunk, 0, wanted, AudioRecord.READ_BLOCKING)
                if (read < 0) throw VoiceRecordException("The microphone stopped working (error $read).")
                chunk.copyInto(pcm, filled, 0, read)
                filled += read
                val decision = detector.feed(chunk, read)
                _level.value = detector.level
                _elapsedMs.value = detector.elapsedMs
                if (stopLatch.stopRequested) {
                    reason = StopReason.STOPPED
                    break
                }
                if (decision != null) {
                    reason = decision
                    break
                }
                if (filled >= pcm.size) {
                    reason = StopReason.MAX_LENGTH
                    break
                }
            }
        } finally {
            runCatching { mic.stop() }
            mic.release()
        }
        val samples = if (rate == VOICE_SAMPLE_RATE) pcm else Resampler.resample(pcm, rate, VOICE_SAMPLE_RATE, filled)
        val count = if (rate == VOICE_SAMPLE_RATE) filled else samples.size
        Log.i(TAG, "Recorded ${count * 1000L / VOICE_SAMPLE_RATE} ms at $rate Hz, stopped: $reason")
        return VoiceClip(
            wav = WavWriter.wav(samples, VOICE_SAMPLE_RATE, count),
            durationMs = count * 1000L / VOICE_SAMPLE_RATE,
            heardSpeech = detector.heardSpeech,
            stopReason = reason,
            captureRate = rate,
        )
    }

    /** 16 kHz first, then the 48 kHz and 44.1 kHz fallbacks. */
    @SuppressLint("MissingPermission")
    private fun open(): Pair<AudioRecord, Int> {
        var last: Exception? = null
        for (rate in CAPTURE_RATES) {
            val min = AudioRecord.getMinBufferSize(rate, CHANNEL, ENCODING)
            if (min <= 0) continue
            try {
                val record = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(rate).setChannelMask(CHANNEL).setEncoding(ENCODING).build(),
                    )
                    .setBufferSizeInBytes(maxOf(min * 2, rate)) // at least 0.5 s
                    .build()
                if (record.state == AudioRecord.STATE_INITIALIZED) return record to rate
                record.release()
            } catch (e: SecurityException) {
                throw MicPermissionException()
            } catch (e: Exception) {
                last = e
                Log.w(TAG, "Mic didn't open at $rate Hz", e)
            }
        }
        throw VoiceRecordException("I couldn't open the microphone.", last)
    }

    private companion object {
        const val TAG = "VoiceRecorder"
        val CAPTURE_RATES = intArrayOf(VOICE_SAMPLE_RATE, 48_000, 44_100)
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }
}
