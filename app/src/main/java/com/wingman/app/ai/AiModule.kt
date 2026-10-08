package com.wingman.app.ai

import com.wingman.app.ai.pipeline.DefaultAiParser
import com.wingman.app.ai.pipeline.DefaultParsePipeline
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext

/** The parser backed by the real model, whatever Debug's "Use fake AI" says (Debug → Run test sentences). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ModelParser

/**
 * The model's parser, run off the main thread (the pipeline's prompt building and fuzzy matching are CPU work) and
 * refusing input too long for the prompt budget, whoever calls it (Chat, Debug's test sentences).
 */
class OffMainParser(
    private val inner: AiParser,
    private val work: CoroutineContext = Dispatchers.Default,
) : AiParser {
    override suspend fun parse(input: String, context: ParseContext): ParseOutcome {
        // A clarify reply carries the earlier message and the question too, so allow some room over the input cap.
        if (input.length > MAX_PARSER_INPUT_CHARS) return ParseOutcome.Fallback(input, "input too long (${input.length} chars)")
        return withContext(work) { inner.parse(input, context) }
    }

    companion object {
        const val MAX_PARSER_INPUT_CHARS = 3 * MAX_INPUT_CHARS
    }
}

/** Chat's parser: the model, or in debug builds with Debug → "Use fake AI", the keyword [FakeAiParser]. */
class ChatAiParser @Inject constructor(
    @ModelParser private val model: AiParser,
    private val fake: FakeAiParser,
    private val settings: AiSettings,
) : AiParser {
    override suspend fun parse(input: String, context: ParseContext): ParseOutcome =
        if (settings.useFakeAi.value) fake.parse(input, context) else model.parse(input, context)
}

/**
 * Voice's engine: the model, or in debug builds with Debug → "Use fake AI", a canned transcript after a short pause
 * (so the voice flow can be checked on an emulator without the model or a real mic).
 */
class ChatAudioEngine @Inject constructor(
    private val model: LiteRtEngine,
    private val settings: AiSettings,
) : AudioEngine {
    override suspend fun generateAudio(prompt: Prompt, wav: ByteArray): String {
        if (!settings.useFakeAi.value) return model.generateAudio(prompt, wav)
        delay(FAKE_TRANSCRIBE_MS)
        return FAKE_TRANSCRIPT
    }

    companion object {
        const val FAKE_TRANSCRIPT = "Remind me to pay the electricity bill on Friday"
        private const val FAKE_TRANSCRIBE_MS = 800L
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AiModule {

    @Binds
    abstract fun bindPipeline(impl: DefaultParsePipeline): ParsePipeline

    @Binds
    abstract fun bindEngine(impl: LiteRtEngine): LlmEngine

    @Binds
    abstract fun bindParser(impl: ChatAiParser): AiParser

    /** Voice input (v2): the same LiteRT-LM engine, with its audio encoder. */
    @Binds
    abstract fun bindAudioEngine(impl: ChatAudioEngine): AudioEngine

    companion object {
        private const val PARSER_TIMEOUT_MS = 5 * 60_000L

        @Provides
        @Singleton
        @ModelParser
        fun provideModelParser(engine: LlmEngine, pipeline: ParsePipeline): AiParser =
            // ModelManager already times each call out per backend (GPU 45 s, CPU 120 s) with a plain message, and a
            // slow GPU reply is retried on the CPU; the parser's own limit sits above all that plus model loads.
            OffMainParser(DefaultAiParser(engine, pipeline, timeoutMillis = PARSER_TIMEOUT_MS))
    }
}
