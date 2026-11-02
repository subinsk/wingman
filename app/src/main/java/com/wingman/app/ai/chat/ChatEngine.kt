package com.wingman.app.ai.chat

import com.wingman.app.ai.AiSettings
import com.wingman.app.ai.ModelManager
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

/**
 * General chat on the phone: Gemma through [ModelManager.chat] (one persistent multi-turn conversation, streamed, on
 * the same LiteRT thread and lock as task parsing, with the same background-cancel, stuck-engine, timeout and input
 * rules). In debug builds with Debug → "Use fake AI", a canned reply streams in word by word instead, so the chat UI
 * can be checked on an emulator without the model.
 */
@Singleton
class ChatEngine @Inject constructor(
    private val manager: ModelManager,
    private val settings: AiSettings,
) : ChatModel {

    override suspend fun reply(request: ChatRequest, onPartial: (String) -> Unit): ChatReply {
        if (!settings.useFakeAi.value) return manager.chat(request, onPartial)
        val words = fakeReply(request).split(' ')
        val text = StringBuilder()
        delay(FAKE_FIRST_TOKEN_MS)
        words.forEachIndexed { i, word ->
            if (i > 0) text.append(' ')
            text.append(word)
            onPartial(text.toString())
            delay(FAKE_WORD_MS) // cancellable, like Stop on the real model
        }
        return ChatReply(text.toString())
    }

    override fun release() = manager.releaseChat()

    private fun fakeReply(request: ChatRequest): String =
        "I'm the **fake brain** for testing, so I can't really answer that. Here's what I'd do:\n" +
            "- read your question: `${request.message.take(40)}`\n" +
            "- think about it *very* hard\n" +
            "- reply in about ${CHAT_MAX_OUTPUT_TOKENS} tokens or less\n\n" +
            "This chat has ${request.history.size} earlier turns."

    private companion object {
        const val FAKE_FIRST_TOKEN_MS = 600L
        const val FAKE_WORD_MS = 45L
    }
}
