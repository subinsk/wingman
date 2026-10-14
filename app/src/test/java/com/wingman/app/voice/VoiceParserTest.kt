package com.wingman.app.voice

import com.wingman.app.ai.AiParser
import com.wingman.app.ai.AudioEngine
import com.wingman.app.ai.AudioUnsupportedException
import com.wingman.app.ai.MAX_INPUT_CHARS
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.Prompt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class VoiceParserTest {

    private class FakeAudio(private val reply: () -> String) : AudioEngine {
        val prompts = mutableListOf<Prompt>()
        val clips = mutableListOf<ByteArray>()
        override suspend fun generateAudio(prompt: Prompt, wav: ByteArray): String {
            prompts += prompt
            clips += wav
            return reply()
        }
    }

    private class RecordingParser : AiParser {
        val inputs = mutableListOf<String>()
        override suspend fun parse(input: String, context: ParseContext): ParseOutcome {
            inputs += input
            return ParseOutcome.Actions(emptyList(), emptyList())
        }
    }

    /** One second of a 220 Hz tone at about -16 dBFS: loud enough to be sent to the model. */
    private val clip = WavWriter.wav(ShortArray(16_000) { (5_000 * kotlin.math.sin(2 * Math.PI * 220 * it / 16_000)).toInt().toShort() })
    private val context = ParseContext(ZonedDateTime.of(2026, 10, 8, 9, 0, 0, 0, ZoneId.of("Asia/Kolkata")), emptyList())

    @Test
    fun `transcribe sends the clip with the transcription prompt and cleans the reply`() = runBlocking {
        val engine = FakeAudio { "  \"Pay rent on the 5th.\"\n" }
        val transcript = VoiceParser(engine, RecordingParser()).transcribe(clip)
        assertEquals("Pay rent on the 5th.", transcript)
        assertSame(clip, engine.clips.single())
        assertEquals(VoiceParser.TRANSCRIBE_PROMPT, engine.prompts.single())
        assertTrue(engine.prompts.single().user.startsWith("Transcribe exactly"))
    }

    @Test
    fun `parse is transcribe then the text parser on the transcript`() = runBlocking {
        val parser = RecordingParser()
        val result = VoiceParser(FakeAudio { "Transcript: bijli ka bill bhar diya" }, parser).parse(clip, context)
        assertEquals("bijli ka bill bhar diya", result.transcript)
        assertEquals(listOf("bijli ka bill bhar diya"), parser.inputs)
    }

    @Test
    fun `a no-speech reply is NoSpeechException and the parser isn't called`() = runBlocking {
        for (reply in listOf("", "   ", "[silence]", "(inaudible)", "No speech detected.", "There is no speech in the audio.")) {
            val parser = RecordingParser()
            try {
                VoiceParser(FakeAudio { reply }, parser).parse(clip, context)
                fail("expected NoSpeechException for \"$reply\"")
            } catch (e: NoSpeechException) {
                assertTrue(parser.inputs.isEmpty())
            }
        }
    }

    @Test
    fun `a silent or near-silent clip doesn't reach the model`() = runBlocking {
        val engine = FakeAudio { "buy milk" } // what E4B invented for 2 s of silence
        val quiet = listOf(
            WavWriter.wav(ShortArray(32_000)), // digital silence
            WavWriter.wav(ShortArray(32_000) { ((it % 7) * 60 - 180).toShort() }), // hiss, peak 180
            WavWriter.wav(ShortArray(32_000) { if (it == 100) 2_000 else 20 }), // one click, RMS ~ 25
        )
        for (wav in quiet) {
            try {
                VoiceParser(engine, RecordingParser()).transcribe(wav)
                fail()
            } catch (e: NoSpeechException) {
                // expected
            }
        }
        assertTrue(engine.clips.isEmpty())
    }

    @Test
    fun `isSilent thresholds`() {
        fun tone(amplitude: Int) = WavWriter.wav(ShortArray(16_000) { (amplitude * kotlin.math.sin(it / 5.0)).toInt().toShort() })
        assertTrue(isSilent(tone(400), WavInfo.parse(tone(400))!!)) // peak under 500
        assertTrue(!isSilent(tone(2_000), WavInfo.parse(tone(2_000))!!))
        assertTrue(isSilent(WavWriter.wav(ShortArray(0)), WavInfo.parse(WavWriter.wav(ShortArray(0)))!!))
    }

    @Test
    fun `the prompt asks for digits and an explicit no-speech token`() {
        val user = VoiceParser.TRANSCRIBE_PROMPT.user
        assertTrue(user.contains("Write numbers, dates and times in digits, like 5th, 12th, 6 pm."))
        assertTrue(user.endsWith("If no words are spoken, reply exactly: NO_SPEECH"))
        assertTrue(!user.contains("reply with nothing"))
    }

    @Test
    fun `an empty clip doesn't reach the model`() = runBlocking {
        val engine = FakeAudio { "hello" }
        try {
            VoiceParser(engine, RecordingParser()).transcribe(WavWriter.wav(ShortArray(0)))
            fail()
        } catch (e: NoSpeechException) {
            assertTrue(engine.clips.isEmpty())
        }
    }

    @Test
    fun `raw PCM, the wrong rate and an over-long clip are refused before the model`() = runBlocking {
        val engine = FakeAudio { "hello" }
        val voice = VoiceParser(engine, RecordingParser())
        val bad = listOf(
            ByteArray(2_000),
            WavWriter.wav(ShortArray(48_000), sampleRate = 48_000),
            WavWriter.wav(ShortArray(16_000 * 32)),
        )
        for (wav in bad) {
            try {
                voice.transcribe(wav)
                fail()
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
        assertTrue(engine.clips.isEmpty())
    }

    @Test
    fun `a model without audio support surfaces its own error`() = runBlocking {
        val engine = object : AudioEngine {
            override suspend fun generateAudio(prompt: Prompt, wav: ByteArray): String = throw AudioUnsupportedException()
        }
        try {
            VoiceParser(engine, RecordingParser()).transcribe(clip)
            fail()
        } catch (e: AudioUnsupportedException) {
            assertTrue(e.message!!.contains("can't listen"))
        }
    }

    // --- cleanTranscript ---

    @Test
    fun `cleanTranscript strips labels, quotes, fences and bold, and joins lines`() {
        assertEquals("Call the plumber at 6", cleanTranscript("Here's the transcription:\n\"Call the plumber at 6\""))
        assertEquals("Call the plumber at 6", cleanTranscript("Sure! Here is the transcript of the audio: Call the plumber at 6"))
        assertEquals("Buy milk tomorrow", cleanTranscript("```\nBuy milk\ntomorrow\n```"))
        assertEquals("Pay rent", cleanTranscript("**Pay rent**"))
        assertEquals("Pay rent", cleanTranscript("“Pay rent”"))
        assertEquals("it's done", cleanTranscript("'it's done'"))
    }

    @Test
    fun `cleanTranscript keeps ordinary sentences as they are`() {
        assertEquals("Text mom: dinner at 8", cleanTranscript("Text mom: dinner at 8"))
        assertEquals("Remind me tonight", cleanTranscript("Remind me tonight"))
        assertEquals("Nothing much, just pay rent", cleanTranscript("Nothing much, just pay rent"))
    }

    @Test
    fun `cleanTranscript reads no-speech remarks as nothing`() {
        for (reply in listOf(
            "", "  \n ", "[silence]", "(no speech)", "<inaudible>", "Silence.", "No audio", "Nothing.", "The audio is silent.",
            "NO_SPEECH", "no_speech", "None", "Okay, I'm ready.", "OK, I'm listening.", "I'm ready!", "Sure, go ahead.",
            "Please provide the audio.", "\"NO_SPEECH\"",
            // B3: more chatter seen (or likely) for a silent clip.
            "Okay, I'm ready to transcribe.", "I am listening.", "Alright, I'm ready when you are!", "Ready.",
            "Please share the audio file.", "Upload the audio clip.", "No words were spoken.",
            "There was no speech in the recording.", "none", "NONE.",
        )) {
            assertNull("\"$reply\"", cleanTranscript(reply))
        }
    }

    @Test
    fun `cleanTranscript writes a_m_ and p_m_ the way the time grammar reads them`() {
        assertEquals("Remind me to call mom tomorrow at 6 pm", cleanTranscript("Remind me to call mom tomorrow at 6 p.m."))
        assertEquals("Meeting at 7:30 am today", cleanTranscript("Meeting at 7:30 A.M. today"))
        assertEquals("Gym at 6 am", cleanTranscript("Gym at 6a.m."))
        assertEquals("Call A. Mehta at 5 pm", cleanTranscript("Call A. Mehta at 5 P. M."))
        assertEquals("Buy milk at 6 pm", cleanTranscript("Buy milk at 6 pm"))
    }

    @Test
    fun `cleanTranscript keeps sentences that merely contain those words`() {
        assertEquals("I'm ready to pay rent", cleanTranscript("I'm ready to pay rent"))
        assertEquals("None of the bills are paid", cleanTranscript("None of the bills are paid"))
        assertEquals("Ready the car for the trip", cleanTranscript("Ready the car for the trip"))
        assertEquals("Send the audio file to Ravi", cleanTranscript("Send the audio file to Ravi"))
    }

    @Test
    fun `cleanTranscript caps at the input limit on a word boundary`() {
        val long = (1..200).joinToString(" ") { "word$it" }
        val cut = cleanTranscript(long)!!
        assertTrue(cut.length <= MAX_INPUT_CHARS)
        assertTrue(long.startsWith(cut))
        assertTrue(cut.endsWith(cut.substringAfterLast(' ')) && long.split(' ').contains(cut.substringAfterLast(' ')))
        val noSpaces = "x".repeat(800)
        assertEquals(MAX_INPUT_CHARS, cleanTranscript(noSpaces)!!.length)
    }
}
