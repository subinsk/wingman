package com.wingman.app.voice

import android.content.Context
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wingman.app.MainActivity
import com.wingman.app.ai.ChatAudioEngine
import com.wingman.app.debugtools.DebugEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Voice on the device. The recorder tests need `adb shell pm grant com.wingman.app android.permission.RECORD_AUDIO`
 * (they're skipped otherwise); on an emulator without host audio the mic hears silence, which still exercises the
 * whole capture path. The transcription test is opt-in (`-e realModel true`) and needs an imported model; it runs
 * the real Gemma on the CPU with a speech clip made by a desktop text-to-speech voice, and takes a minute or two.
 */
@RunWith(AndroidJUnit4::class)
class VoiceInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val app = EntryPointAccessors.fromApplication(context, DebugEntryPoint::class.java)

    @Test
    fun recordsAValidClipAndStopsAtTheLimit() = runBlocking<Unit> {
        val recorder = app.voiceRecorder()
        assumeTrue("RECORD_AUDIO not granted", recorder.hasPermission())
        val clip = recorder.record(maxMs = 2_000)
        val info = WavInfo.parse(clip.wav)!!
        assertEquals(VOICE_SAMPLE_RATE, info.sampleRate)
        assertEquals(1, info.channels)
        assertEquals(16, info.bitsPerSample)
        assertTrue("duration ${clip.durationMs}", clip.durationMs in 1_900..2_100)
        assertTrue(clip.stopReason == StopReason.MAX_LENGTH || clip.stopReason == StopReason.SILENCE)
        assertEquals(false, recorder.recording.value)
        Log.i(TAG, "Recorded ${clip.durationMs} ms at ${clip.captureRate} Hz, heard speech: ${clip.heardSpeech}, ${clip.stopReason}")
    }

    @Test
    fun stopEndsItEarlyAndKeepsTheAudio() = runBlocking<Unit> {
        val recorder = app.voiceRecorder()
        assumeTrue("RECORD_AUDIO not granted", recorder.hasPermission())
        val running = async { recorder.record() }
        delay(1_000)
        assertTrue(recorder.recording.value)
        recorder.stop()
        val clip = running.await()
        assertEquals(StopReason.STOPPED, clip.stopReason)
        assertTrue("duration ${clip.durationMs}", clip.durationMs in 500..2_000)
        assertNotNull(WavInfo.parse(clip.wav))
    }

    @Test
    fun transcribesASpokenSentenceWithTheRealModel() {
        // Opt-in: loading Gemma needs about 2.5 GB on the device and plenty free on the host.
        val optedIn = InstrumentationRegistry.getArguments().getString("realModel") == "true"
        assumeTrue("pass -e realModel true to run it", optedIn)
        assumeTrue("no model imported", app.modelFiles().isImported())
        val settings = app.aiSettings()
        val wasForceCpu = settings.forceCpu.value
        val wasFake = settings.useFakeAi.value
        // The emulator's GPU path is far too slow (see NOTES.md, M4b); the fake would skip the model.
        settings.setForceCpu(true)
        settings.setUseFakeAi(false)
        try {
            // The model only runs with the app in the foreground.
            ActivityScenario.launch(MainActivity::class.java).use {
                val wav = speechClip()
                val transcript = runBlocking { withTimeout(10 * 60_000L) { app.voiceParser().transcribe(wav) } }
                Log.i(TAG, "Transcript: \"$transcript\"")
                assertTrue(transcript, transcript.contains("rent", ignoreCase = true))
            }
        } finally {
            settings.setForceCpu(wasForceCpu)
            settings.setUseFakeAi(wasFake)
            persistNow("force_cpu" to wasForceCpu, "use_fake_ai" to wasFake)
        }
    }

    /** The app's real wiring (VoiceParser → ChatAudioEngine) with Debug's fake AI: no model is loaded. */
    @Test
    fun voiceParserIsWiredThroughTheDebugFake() {
        val settings = app.aiSettings()
        val wasFake = settings.useFakeAi.value
        settings.setUseFakeAi(true)
        try {
            val transcript = runBlocking { app.voiceParser().transcribe(speechClip()) }
            assertEquals(ChatAudioEngine.FAKE_TRANSCRIPT, transcript)
        } finally {
            settings.setUseFakeAi(wasFake)
            persistNow("use_fake_ai" to wasFake)
        }
    }

    /**
     * AiSettings saves with apply(), and the runner kills the process right after the test, which can lose that write
     * and leave the device's Debug switches changed. Commit the restored values synchronously.
     */
    private fun persistNow(vararg values: Pair<String, Boolean>) {
        val edit = context.getSharedPreferences("ai-settings", Context.MODE_PRIVATE).edit()
        values.forEach { (key, value) -> edit.putBoolean(key, value) }
        edit.commit()
    }

    /** The test clip's samples (Windows SAPI wrote it with an 18-byte fmt chunk), re-wrapped by [WavWriter]. */
    private fun speechClip(): ByteArray {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("voice/pay-rent.wav").use { it.readBytes() }
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var at = 12
        while (at + 8 <= bytes.size) {
            val id = String(bytes, at, 4, Charsets.US_ASCII)
            val size = b.getInt(at + 4)
            if (id == "data") {
                val samples = ShortArray(size / 2) { b.getShort(at + 8 + it * 2) }
                return WavWriter.wav(samples)
            }
            at += 8 + size + (size and 1)
        }
        error("no data chunk")
    }

    private companion object {
        const val TAG = "VoiceTest"
    }
}
