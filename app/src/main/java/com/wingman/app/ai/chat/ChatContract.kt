package com.wingman.app.ai.chat

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// General chat (additive to AiContract.kt): ordinary questions answered by Gemma in one multi-turn conversation.
// Plain Kotlin, no Android imports. The chat model never sees or writes tasks; replies are only shown.

/** One finished exchange in the chat conversation. */
data class ChatTurn(val user: String, val reply: String)

/**
 * One chat message for the model. [conversationId] names the conversation [history] belongs to: the engine keeps its
 * live conversation only while the id and the number of turns still match, and otherwise rebuilds it from [system]
 * and [history] (after a trim, a new chat, a stopped reply, or the task parser having used the engine meanwhile).
 */
data class ChatRequest(
    val conversationId: Long,
    val system: String,
    val history: List<ChatTurn>,
    val message: String,
)

/** How a reply ended. */
enum class ChatEnd {
    DONE,

    /** Stopped on request: the text is what came before. */
    STOPPED,

    /** Hit the overall time cap mid-reply: the text is what came before. */
    TIME_CAP,

    /** The app went to the background mid-reply: the text is what came before. */
    BACKGROUND,
}

/** [tokenCount]: the conversation's size after the reply as LiteRT-LM counts it, when it says. */
data class ChatReply(val text: String, val end: ChatEnd = ChatEnd.DONE, val tokenCount: Int? = null)

/** The chat model behind an interface, so the controller is tested with a fake. */
interface ChatModel {
    /**
     * Streams the reply to [request]: [onPartial] gets the whole text so far each time more arrives (possibly on a
     * native thread). Returns the full reply. Cancelling the caller stops generation (`cancelProcess()`). Throws
     * `AiUnavailableException` kinds (timeout, backgrounded, stuck, not loaded) like the task engine.
     */
    suspend fun reply(request: ChatRequest, onPartial: (String) -> Unit): ChatReply

    /** Frees the live chat conversation (a new chat, the screen closed). Safe to call any time. */
    fun release()
}

/** The engine's context window (EngineConfig.maxNumTokens), input plus output. */
const val CHAT_CONTEXT_TOKENS = 4096

/** Longest chat reply. */
const val CHAT_MAX_OUTPUT_TOKENS = 512

/** Sampling for chat: modest, unlike the task parser's greedy sampler. */
const val CHAT_TEMPERATURE = 0.7
const val CHAT_TOP_P = 0.95
const val CHAT_TOP_K = 64

/**
 * The chat system prompt in Wingman's voice: offline, no current information, honest when unsure, concise, and it
 * can't change tasks itself (it suggests saying "remind me…" instead).
 */
fun chatSystemPrompt(today: LocalDate): String {
    val date = today.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH))
    return """
You are Wingman, a warm, slightly cheeky friend who lives in the user's phone and has their back.
You run fully offline on the phone. You have no internet, no live data and no news, and your knowledge stops at your training, so you can't know today's prices, scores, weather or events. If asked, say so plainly.
Today is $date.
Be honest: if you're not sure, say so instead of guessing, and never make up facts, numbers or sources.
Keep answers short and clear: a few sentences, or a short list when that helps. Use simple markdown (bold, bullet or numbered lists, code) only when it makes things clearer.
You can't see or change the user's tasks, reminders or bills from here. If they want something remembered or scheduled, tell them to just say it, for example "remind me to pay rent on the 5th", and Wingman will set it up.
The user may write in English or Hinglish; reply in the same style. Be kind, never preachy.
""".trim()
}

/**
 * The chat history for one session and its token budget. Kept in memory only (with the screen's ViewModel), never on
 * disk. When the conversation would come near the context window (about 4 characters a token, or LiteRT-LM's own
 * count when it gave one), it starts again from the system prompt and the last few turns, and says it trimmed.
 */
class ChatSession(
    private val system: () -> String,
    private val contextTokens: Int = CHAT_CONTEXT_TOKENS,
    private val maxOutputTokens: Int = CHAT_MAX_OUTPUT_TOKENS,
    private val keepTurns: Int = KEEP_TURNS,
) {
    private var prompt: String = system()
    private val _turns = mutableListOf<ChatTurn>()
    val turns: List<ChatTurn> get() = _turns.toList()

    var conversationId: Long = newConversationId()
        private set

    /** LiteRT-LM's token count after the last reply, while the history hasn't changed since. */
    private var measuredTokens: Int? = null

    /** What one [prepare] gives: the request, and whether older turns were dropped to make room. */
    data class Prepared(val request: ChatRequest, val trimmed: Boolean)

    /** The request for [message], trimming the history first when it wouldn't fit with a full reply. */
    fun prepare(message: String): Prepared {
        var trimmed = false
        if (estimate(message) > inputBudget()) {
            // Start a fresh conversation from the last few turns (fewer if they still don't fit).
            val kept = _turns.takeLast(keepTurns).toMutableList()
            while (kept.isNotEmpty() && estimate(message, kept, measured = null) > inputBudget()) kept.removeAt(0)
            // Only LiteRT-LM's own count said it's full: drop at least one turn.
            if (kept.size == _turns.size && kept.isNotEmpty()) kept.removeAt(0)
            if (kept.size < _turns.size) {
                _turns.clear()
                _turns += kept
                trimmed = true
                restart()
            }
        }
        return Prepared(ChatRequest(conversationId, prompt, turns, message), trimmed)
    }

    /** The reply to [request] arrived (or the part of it that did, after a stop). */
    fun commit(request: ChatRequest, reply: String, tokenCount: Int? = null) {
        if (request.conversationId != conversationId) return // a new chat started meanwhile
        _turns += ChatTurn(request.message, reply)
        measuredTokens = tokenCount?.takeIf { it > 0 }
    }

    /** "New chat": no history, a fresh conversation. */
    fun reset() {
        _turns.clear()
        restart()
    }

    /** Tokens the history plus [message] would take, before the reply. */
    fun estimate(message: String, history: List<ChatTurn> = _turns, measured: Int? = measuredTokens): Int {
        val byChars = estimateTokens(prompt) + history.sumOf { estimateTokens(it.user) + estimateTokens(it.reply) + TURN_OVERHEAD } +
            estimateTokens(message) + TURN_OVERHEAD
        val byModel = measured?.let { it + estimateTokens(message) + TURN_OVERHEAD } ?: 0
        return maxOf(byChars, byModel)
    }

    /** Room for the prompt and history: the window less a full reply and a safety margin. */
    fun inputBudget(): Int = contextTokens - maxOutputTokens - SAFETY_TOKENS

    private fun restart() {
        prompt = system()
        conversationId = newConversationId()
        measuredTokens = null
    }

    companion object {
        /** Turns kept when the history is trimmed. */
        const val KEEP_TURNS = 4

        /** Template markers around each turn (start/end of turn, role). */
        const val TURN_OVERHEAD = 8

        const val SAFETY_TOKENS = 256

        private var lastId = 0L

        /** Unique across sessions, so a new screen never picks up another session's live conversation. */
        @Synchronized
        private fun newConversationId(): Long = ++lastId

        fun estimateTokens(text: String): Int = (text.length + 3) / 4
    }
}
