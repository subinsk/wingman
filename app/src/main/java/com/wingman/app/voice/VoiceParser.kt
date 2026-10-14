package com.wingman.app.voice

import com.wingman.app.ai.AiParser
import com.wingman.app.ai.AudioEngine
import com.wingman.app.ai.MAX_INPUT_CHARS
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.Prompt
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.sqrt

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
        // On silence the model makes things up (E2B: "Okay, I'm ready.", E4B: "buy milk"), so it never hears it.
        if (info.dataBytes == 0 || isSilent(wav, info)) throw NoSpeechException()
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
         * match Latin script ("bijli ka bill bhar diya"), not Devanagari. Digits because the v4 date grammar reads
         * "5th", not "the fifth" (laptop check: "pay rent on the fifth" failed with both models). The model never
         * returns an empty reply, so no speech gets an explicit token, which [cleanTranscript] drops.
         */
        val TRANSCRIBE_PROMPT = Prompt(
            system = "You transcribe short voice notes for a to-do app.",
            user = "Transcribe exactly what is said in this audio. Reply with the words only: no quotes, no labels, " +
                "no comments. Write numbers, dates and times in digits, like 5th, 12th, 6 pm. If Hindi or Hinglish " +
                "is spoken, write it in Latin letters. If no words are spoken, reply exactly: NO_SPEECH",
        )
    }
}

private val LABEL_LINE = Regex(
    """^(?:sure[,!.]?\s*)?(?:here(?:'s| is)\s+(?:the|your)\s+)?transcript(?:ion)?\b[^\n:]*:\s*""",
    RegexOption.IGNORE_CASE,
)
private val NO_SPEECH = Regex(
    """^(?:no[ _]speech(?: detected)?|silence|inaudible|no audio|nothing|none|""" +
        // Assistant-style acknowledgements the model gives a silent clip.
        """(?:(?:okay|ok|sure|alright|all right)[,.!]?\s*)?""" +
        """(?:(?:i['’]?m|i am) (?:ready|listening)(?: to transcribe| when you are)?|go ahead|ready)|""" +
        """(?:please )?(?:provide|share|play|send|upload) the audio(?: file| clip| recording)?|""" +
        """no words (?:are|were) spoken|""" +
        """(?:there is|there's|there was) no (?:speech|audio)(?: in (?:the|this) (?:audio|clip|recording))?|""" +
        """the audio is (?:silent|empty))$""",
    RegexOption.IGNORE_CASE,
)

/** "6 p.m." / "7:30 A.M." → "6 pm" / "7:30 am" (the v4 time grammar reads am/pm). Only right after a digit, so
 *  initials ("A. Mehta") are left alone. */
private val DOTTED_MERIDIEM = Regex("""(\d)\s?([AaPp])\.\s?[Mm]\.?(?![A-Za-z])""")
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
    text = DOTTED_MERIDIEM.replace(text) { "${it.groupValues[1]} ${it.groupValues[2].lowercase()}m" }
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

/**
 * Whether a clip ([wav], the canonical header [WavInfo] checked) is too quiet to hold speech: its loudest sample is
 * under [peakFloor] (about 1.5 % of full scale) or its RMS under [rmsFloor] (about 0.3 %). Such clips never go to
 * the model, which invents text for silence.
 */
internal fun isSilent(wav: ByteArray, info: WavInfo, peakFloor: Int = 500, rmsFloor: Double = 100.0): Boolean {
    val buffer = ByteBuffer.wrap(wav, WavWriter.HEADER_BYTES, info.dataBytes).order(ByteOrder.LITTLE_ENDIAN)
    var peak = 0
    var sumSquares = 0.0
    var count = 0
    while (buffer.remaining() >= 2) {
        val sample = buffer.short.toInt()
        peak = maxOf(peak, abs(sample))
        sumSquares += sample.toDouble() * sample
        count++
    }
    return count == 0 || peak < peakFloor || sqrt(sumSquares / count) < rmsFloor
}
