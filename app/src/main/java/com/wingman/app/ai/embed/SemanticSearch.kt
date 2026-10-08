package com.wingman.app.ai.embed

import android.util.Log
import com.wingman.app.data.db.EmbeddingDao
import com.wingman.app.data.db.MemoryDao
import com.wingman.app.data.toDomain
import com.wingman.app.domain.Completion
import com.wingman.app.domain.Task
import com.wingman.app.domain.embed.EmbeddingText
import com.wingman.app.domain.embed.SearchHit
import com.wingman.app.domain.embed.Vectors
import com.wingman.app.domain.embed.rankByCosine
import com.wingman.app.domain.memory.MemoryAnswer
import com.wingman.app.domain.memory.MemoryMatch
import com.wingman.app.domain.memory.MemoryQuestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Semantic search over every task (done ones too) with EmbeddingGemma 2: the query is embedded with the query prefix
 * ([EmbeddingText.query]) and ranked against the stored task vectors by cosine similarity ([rankByCosine]).
 * Foreground use (Chat); it never indexes by itself ([EmbeddingIndexer] does).
 */
@Singleton
class SemanticSearch @Inject constructor(
    private val manager: EmbeddingManager,
    private val embeddingDao: EmbeddingDao,
) {
    /** The model can run and at least one task is indexed. */
    suspend fun isReady(): Boolean = manager.isAvailable && embeddingDao.hashes(manager.modelTag).isNotEmpty()

    /**
     * The [k] tasks closest to [query], best first, at least [minScore] similar. Empty when the model isn't
     * available, nothing is indexed, or the query is blank. Throws only on cancellation.
     */
    suspend fun search(query: String, k: Int = 5, minScore: Float = MIN_SCORE): List<SearchHit> = withContext(Dispatchers.IO) {
        if (query.isBlank() || !manager.isAvailable) return@withContext emptyList()
        // Skipped rows (dim 0: the engine refused that task's text) have no vector.
        val docs = embeddingDao.all(manager.modelTag).filter { it.dim > 0 }.map { it.taskId to Vectors.fromBytes(it.vector) }
        if (docs.isEmpty()) return@withContext emptyList()
        val vector = try {
            manager.embed(listOf(EmbeddingText.query(query))).single()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Query embedding failed", e)
            return@withContext emptyList()
        }
        rankByCosine(vector, docs, k, minScore)
    }

    companion object {
        private const val TAG = "Embedding"

        /**
         * Below this a hit is noise. EmbeddingGemma 2's cosines sit high for any two short texts: measured on the
         * emulator with the real model (NOTES.md, v3), unrelated task titles scored 0.69–0.79 and the right one
         * 0.87–0.90 ("bijli ka bill" → Electricity bill 0.874, "passport" → Renew passport 0.884).
         */
        const val MIN_SCORE = 0.80f
    }
}

/**
 * Answers "when did I last …?" questions from task history, for Chat (see NOTES.md, v3 "UI integration"): finds the
 * task by [SemanticSearch] when EmbeddingGemma is imported and indexed, else by [MemoryMatch] over titles, then reads
 * its completions: "You last paid Electricity bill on Tue 7 Oct (it was due Mon 5 Oct)."
 *
 * [answer] returns null when the message isn't a history question, so the caller goes on to the normal parser.
 */
@Singleton
class MemoryAnswerer @Inject constructor(
    private val search: SemanticSearch,
    private val memoryDao: MemoryDao,
    private val clock: Clock,
) {
    /** How a question was matched, for Debug and the action log. */
    enum class Method { SEMANTIC, TITLES }

    data class Result(val text: String, val taskId: Long?, val method: Method)

    /** Cheap and synchronous: does [message] look like a history question? */
    fun isHistoryQuestion(message: String): Boolean = MemoryQuestion.isHistoryQuestion(message)

    suspend fun answer(message: String, zone: ZoneId = ZoneId.systemDefault()): String? = answerDetailed(message, zone)?.text

    suspend fun answerDetailed(message: String, zone: ZoneId = ZoneId.systemDefault()): Result? = withContext(Dispatchers.IO) {
        val query = MemoryQuestion.parse(message) ?: return@withContext null
        val tasks = memoryDao.allTasks().map { it.toDomain() }
        val byId = tasks.associateBy { it.id }
        val completions = HashMap<Long, List<Completion>>()
        suspend fun history(id: Long): List<Completion> = completions.getOrPut(id) {
            memoryDao.completions(id).map { it.toDomain() }
        }

        // Semantic first: among the close hits (within a small margin of the best), prefer one with history.
        val hits = search.search(query.subject, k = 5)
        var method = Method.SEMANTIC
        var task: Task? = null
        if (hits.isNotEmpty()) {
            val top = hits.first().score
            val close = hits.filter { top - it.score <= MARGIN }.mapNotNull { byId[it.taskId] }
            task = close.firstOrNull { history(it.id).isNotEmpty() } ?: close.firstOrNull()
        }
        if (task == null) {
            method = Method.TITLES
            val lastDone = memoryDao.lastCompletions().associate { it.taskId to it.doneAt }
            task = MemoryMatch.best(query.subject, tasks, lastDone)
        }
        if (task == null) return@withContext Result(MemoryAnswer.notFound(query.subject), null, method)
        Result(MemoryAnswer.compose(task, history(task.id), query.verb, clock.instant(), zone), task.id, method)
    }

    private companion object {
        /** Hits this close to the best one count as equally good (then the one with history wins). */
        const val MARGIN = 0.02f
    }
}
