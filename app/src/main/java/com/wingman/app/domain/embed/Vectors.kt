package com.wingman.app.domain.embed

import com.wingman.app.domain.Category
import com.wingman.app.domain.Task
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.sqrt

// Semantic search over tasks with EmbeddingGemma 2 (v3). Plain Kotlin, unit tested; the model call is in
// ai/embed/EmbeddingManager.

/**
 * The prompt scheme, one for documents and one for queries, both from the LiteRT-LM embedding docs
 * (developers.google.com/edge/litert-lm/embedding_models): `task: search result | text: …` for what's indexed and
 * `task: search query | text: …` for what's asked, each trimmed before the prefix. (The Hugging Face model card shows
 * a different, v1-style scheme; the LiteRT-LM page is newer and specific to this runtime. Changing the scheme means
 * re-embedding everything, so it's part of the stored model tag.)
 */
object EmbeddingText {
    const val DOCUMENT_PREFIX = "task: search result | text: "
    const val QUERY_PREFIX = "task: search query | text: "

    /** Bump with any change to the prefixes or [document]: stored vectors of another scheme are dropped. */
    const val SCHEME = "litert-docs-v1"

    /** Vectors are cut to this many dimensions (Matryoshka truncation) and re-normalised. */
    const val DIM = 256

    /**
     * What a task is indexed as: its title, category and notes ("Electricity bill. Bills. BESCOM a/c 1234"), cut to
     * [MAX_TEXT_CHARS] ([fit]).
     */
    fun document(task: Task): String {
        val parts = listOfNotNull(
            task.title.trim(),
            task.category.takeIf { it != Category.OTHER }?.label(),
            task.notes?.trim()?.takeIf { it.isNotEmpty() },
        )
        return fit(DOCUMENT_PREFIX + parts.joinToString(". "))
    }

    fun query(text: String): String = fit(QUERY_PREFIX + text.trim())

    /**
     * At most [MAX_TEXT_CHARS] characters, cut at a word boundary when one is near. The engine takes 256 tokens; at
     * worst about 2 characters per token for Hinglish or digits, so this stays inside it with the prefix.
     */
    fun fit(text: String): String {
        if (text.length <= MAX_TEXT_CHARS) return text
        val cut = text.take(MAX_TEXT_CHARS)
        val space = cut.lastIndexOf(' ')
        return if (space >= MAX_TEXT_CHARS - 40) cut.take(space) else cut
    }

    /** See [fit]. */
    const val MAX_TEXT_CHARS = 480

    /** SHA-256 of the exact text embedded, hex. */
    fun hash(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(Locale.ROOT, it) }

    private fun Category.label(): String = name.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }

}

object Vectors {
    /** The first [dim] values, L2-normalised (MRL truncation). A zero vector stays zero. */
    fun truncateAndNormalize(v: FloatArray, dim: Int = EmbeddingText.DIM): FloatArray {
        val cut = if (v.size > dim) v.copyOf(dim) else v.copyOf()
        var sum = 0.0
        for (x in cut) sum += x.toDouble() * x
        val norm = sqrt(sum)
        if (norm == 0.0 || norm.isNaN()) return cut
        for (i in cut.indices) cut[i] = (cut[i] / norm).toFloat()
        return cut
    }

    /** Cosine similarity; 0 for mismatched sizes or a zero vector. */
    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i].toDouble() * b[i]
            na += a[i].toDouble() * a[i]
            nb += b[i].toDouble() * b[i]
        }
        if (na == 0.0 || nb == 0.0) return 0f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    /** Little-endian float32, as stored in the `embeddings.vector` BLOB. */
    fun toBytes(v: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(v.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        v.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    fun fromBytes(bytes: ByteArray): FloatArray {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / Float.SIZE_BYTES) { buffer.getFloat() }
    }
}

/** One search result: a task and how close it is to the query (cosine, -1..1). */
data class SearchHit(val taskId: Long, val score: Float)

/**
 * The [k] documents closest to [query] by cosine similarity, best first, dropping anything under [minScore]. Ties go
 * to the lower id, so results are stable.
 */
fun rankByCosine(query: FloatArray, documents: List<Pair<Long, FloatArray>>, k: Int, minScore: Float = -1f): List<SearchHit> =
    documents.asSequence()
        .map { (id, v) -> SearchHit(id, Vectors.cosine(query, v)) }
        .filter { it.score >= minScore }
        .sortedWith(compareByDescending<SearchHit> { it.score }.thenBy { it.taskId })
        .take(k.coerceAtLeast(0))
        .toList()

/** Which tasks need (re-)embedding: [current] text hashes by task id against what's [stored]. */
data class IndexPlan(val embed: List<Long>, val delete: List<Long>)

fun planIndex(current: Map<Long, String>, stored: Map<Long, String>): IndexPlan = IndexPlan(
    embed = current.filter { (id, hash) -> stored[id] != hash }.keys.sorted(),
    delete = stored.keys.filter { it !in current }.sorted(),
)

/**
 * One index batch's results from the engine (null = that text was refused). Every text of a batch of two or more
 * failing is the engine's trouble, not the texts': the run stops and a later one retries, instead of storing a skip for
 * each. Otherwise a refused text is stored as a skip (its hash, no vector) and the run goes on.
 */
fun batchFailedEntirely(results: List<FloatArray?>): Boolean = results.size > 1 && results.all { it == null }
