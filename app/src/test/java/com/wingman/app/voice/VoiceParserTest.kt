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

    private val clip = WavWriter.wav(ShortArray(16_000) { (it % 100).toShort() })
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
        for (reply in listOf("", "  \n ", "[silence]", "(no speech)", "<inaudible>", "Silence.", "No audio", "Nothing.", "The audio is silent.")) {
            assertNull("\"$reply\"", cleanTranscript(reply))
        }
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
