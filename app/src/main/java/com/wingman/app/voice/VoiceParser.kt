package com.wingman.app.voice

import com.wingman.app.ai.AiParser
import com.wingman.app.ai.AudioEngine
import com.wingman.app.ai.MAX_INPUT_CHARS
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.Prompt
import javax.inject.Inject

/** Nothing usable came back: silence, or the model said it heard nothing. [message] is plain enough to show. */
class NoSpeechException : Exception("I didn't catch anything. Try again a little closer to the mic.")

/** A transcript and what the text parser made of it. */
data class VoiceResult(val transcript: String, val outcome: ParseOutcome)

/**
 * Voice input in two steps, which holds up better with a 2B model than asking for the JSON straight from audio:
 * 1. [transcribe]: Gemma hears the clip with a short "transcribe exactly" prompt and returns plain text.
 * 2. That text goes through the normal text [AiParser], so the v4 hints, guards and validation and the
 *    confirmation cards all apply unchanged. Chat should send the transcript as an ordinary message (marked
 *    "(from voice)"); [parse] does both steps for callers that want them together.
 *
 * Plain Kotlin (the engine and parser are interfaces): unit tested with fakes.
 */
class VoiceParser @Inject constructor(
    private val engine: AudioEngine,
    private val parser: AiParser,
) {
    /**
     * What was said, cleaned up and capped at [MAX_INPUT_CHARS]. Throws [NoSpeechException] when nothing usable
     * came back, [IllegalArgumentException] for a clip that isn't the 16 kHz mono WAV [VoiceRecorder] makes, and
     * the engine's own exceptions ([com.wingman.app.ai.AiUnavailableException] and its kinds) otherwise.
     */
    suspend fun transcribe(wav: ByteArray): String {
        val info = requireNotNull(WavInfo.parse(wav)) { "not a PCM WAV file" }
        require(info.sampleRate == VOICE_SAMPLE_RATE && info.channels == 1 && info.bitsPerSample == 16) {
            "expected 16 kHz mono 16-bit audio, got ${info.sampleRate} Hz × ${info.channels}, ${info.bitsPerSample}-bit"
        }
        require(info.durationMs <= MAX_CLIP_MS + CLIP_SLACK_MS) { "clip too long (${info.durationMs} ms)" }
        if (info.dataBytes == 0) throw NoSpeechException()
        val reply = engine.generateAudio(TRANSCRIBE_PROMPT, wav)
        return cleanTranscript(reply) ?: throw NoSpeechException()
    }

    /** [transcribe], then the text parser on the transcript. */
    suspend fun parse(wav: ByteArray, context: ParseContext): VoiceResult {
        val transcript = transcribe(wav)
        return VoiceResult(transcript, parser.parse(transcript, context))
    }

    companion object {
        private const val CLIP_SLACK_MS = 500

        /**
         * Short on purpose. Hinglish is asked for in Latin letters because the text pipeline's hints and guards
         * match Latin script ("bijli ka bill bhar diya"), not Devanagari.
         */
        val TRANSCRIBE_PROMPT = Prompt(
            system = "You transcribe short voice notes for a to-do app.",
            user = "Transcribe exactly what is said in this audio. Reply with the words only: no quotes, no labels, " +
                "no comments. If Hindi or Hinglish is spoken, write it in Latin letters. If nothing is said, reply " +
                "with nothing.",
        )
    }
}

private val LABEL_LINE = Regex(
    """^(?:sure[,!.]?\s*)?(?:here(?:'s| is)\s+(?:the|your)\s+)?transcript(?:ion)?\b[^\n:]*:\s*""",
    RegexOption.IGNORE_CASE,
)
private val NO_SPEECH = Regex(
    """^(?:no speech(?: detected)?|silence|inaudible|no audio|nothing|""" +
        """(?:there is|there's) no (?:speech|audio)(?: in (?:the|this) audio)?|the audio is (?:silent|empty))$""",
    RegexOption.IGNORE_CASE,
)
private val BRACKETED = Regex("""^[\[(<{].*[\])>}]$""")
private val QUOTES = "\"'“”‘’`"

/**
 * The model's reply as plain text for the parser, or null when it amounts to "nothing was said".
 * - Drops code fences, markdown bold, a leading label ("Transcript:", "Here's the transcription:") and quotes
 *   around the whole reply.
 * - Collapses whitespace (including newlines) to single spaces.
 * - Null for an empty reply, a no-speech remark ("No speech detected.", "[silence]", "(inaudible)").
 * - Capped at [maxChars] (Chat's input limit), cut at a word boundary when there is one near the end.
 */
fun cleanTranscript(reply: String, maxChars: Int = MAX_INPUT_CHARS): String? {
    var text = reply.replace("```", " ").replace("**", "")
    text = text.trim()
    text = LABEL_LINE.replace(text, "")
    text = text.replace(Regex("""\s+"""), " ").trim()
    while (text.length >= 2 && text.first() in QUOTES && text.last() in QUOTES) {
        text = text.substring(1, text.length - 1).trim()
    }
    if (text.isEmpty()) return null
    val bare = text.trimEnd('.', '!', ' ')
    if (BRACKETED.matches(bare) || NO_SPEECH.matches(bare)) return null
    if (text.length <= maxChars) return text
    val cut = text.substring(0, maxChars)
    val space = cut.lastIndexOf(' ')
    return (if (space >= maxChars * 3 / 4) cut.substring(0, space) else cut).trimEnd()
}
