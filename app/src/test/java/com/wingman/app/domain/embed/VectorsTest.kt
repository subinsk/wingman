package com.wingman.app.domain.embed

import com.wingman.app.domain.Category
import com.wingman.app.domain.Task
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class VectorsTest {

    private fun norm(v: FloatArray) = sqrt(v.sumOf { it.toDouble() * it })

    @Test
    fun `truncation keeps the first dims and re-normalises`() {
        val v = FloatArray(768) { if (it < 256) 1f else 5f }
        val t = Vectors.truncateAndNormalize(v, 256)
        assertEquals(256, t.size)
        assertEquals(1.0, norm(t), 1e-5)
        assertEquals(1f / 16f, t[0], 1e-6f) // 1 / sqrt(256)
        // Shorter than dim: kept, normalised.
        val short = Vectors.truncateAndNormalize(floatArrayOf(3f, 4f), 256)
        assertArrayEquals(floatArrayOf(0.6f, 0.8f), short, 1e-6f)
        // Zero stays zero (no NaN).
        assertArrayEquals(floatArrayOf(0f, 0f), Vectors.truncateAndNormalize(floatArrayOf(0f, 0f), 2), 0f)
        // The input isn't changed.
        assertEquals(5f, v[300])
    }

    @Test
    fun `cosine similarity`() {
        assertEquals(1f, Vectors.cosine(floatArrayOf(1f, 2f), floatArrayOf(2f, 4f)), 1e-6f)
        assertEquals(0f, Vectors.cosine(floatArrayOf(1f, 0f), floatArrayOf(0f, 3f)), 1e-6f)
        assertEquals(-1f, Vectors.cosine(floatArrayOf(1f, 1f), floatArrayOf(-1f, -1f)), 1e-6f)
        assertEquals(0f, Vectors.cosine(floatArrayOf(1f), floatArrayOf(1f, 2f)), 0f) // size mismatch
        assertEquals(0f, Vectors.cosine(floatArrayOf(0f, 0f), floatArrayOf(1f, 2f)), 0f) // zero vector
        assertEquals(0f, Vectors.cosine(FloatArray(0), FloatArray(0)), 0f)
    }

    @Test
    fun `bytes round trip as little-endian float32`() {
        val v = floatArrayOf(1f, -0.5f, 3.25e-3f, Float.MIN_VALUE)
        val bytes = Vectors.toBytes(v)
        assertEquals(16, bytes.size)
        // 1.0f little-endian is 00 00 80 3f.
        assertArrayEquals(byteArrayOf(0, 0, 0x80.toByte(), 0x3f), bytes.copyOf(4))
        assertArrayEquals(v, Vectors.fromBytes(bytes), 0f)
    }

    @Test
    fun `ranking is best first, capped at k, above the minimum, ties by id`() {
        val q = floatArrayOf(1f, 0f)
        val docs = listOf(
            5L to floatArrayOf(0f, 1f), // 0
            2L to floatArrayOf(1f, 1f), // 0.707
            9L to floatArrayOf(1f, 0f), // 1
            3L to floatArrayOf(2f, 0f), // 1 (tie with 9)
            4L to floatArrayOf(-1f, 0f), // -1
        )
        assertEquals(listOf(3L, 9L, 2L), rankByCosine(q, docs, k = 3).map { it.taskId })
        assertEquals(listOf(3L, 9L, 2L), rankByCosine(q, docs, k = 10, minScore = 0.5f).map { it.taskId })
        assertEquals(1f, rankByCosine(q, docs, k = 1).single().score, 1e-6f)
        assertTrue(rankByCosine(q, docs, k = 0).isEmpty())
        assertTrue(rankByCosine(q, emptyList(), k = 5).isEmpty())
    }

    @Test
    fun `index plan embeds new and changed tasks and deletes gone ones`() {
        val plan = planIndex(
            current = mapOf(1L to "a", 2L to "b2", 3L to "c"),
            stored = mapOf(1L to "a", 2L to "b", 4L to "d"),
        )
        assertEquals(listOf(2L, 3L), plan.embed)
        assertEquals(listOf(4L), plan.delete)
        assertEquals(IndexPlan(emptyList(), emptyList()), planIndex(mapOf(1L to "a"), mapOf(1L to "a")))
    }

    @Test
    fun `document and query texts use the LiteRT-LM prefixes, trimmed`() {
        val task = Task(title = "  Electricity bill ", notes = " BESCOM a/c 1234 ", category = Category.BILLS, createdAt = 1, updatedAt = 1)
        assertEquals("task: search result | text: Electricity bill. Bills. BESCOM a/c 1234", EmbeddingText.document(task))
        assertEquals(
            "task: search result | text: Buy milk",
            EmbeddingText.document(Task(title = "Buy milk", notes = "  ", createdAt = 1, updatedAt = 1)),
        )
        assertEquals("task: search query | text: pay electricity", EmbeddingText.query("  pay electricity "))
    }

    @Test
    fun `texts are cut to a token-safe length at a word boundary`() {
        val long = Task(title = "Rent", notes = "word ".repeat(200), createdAt = 1, updatedAt = 1)
        val doc = EmbeddingText.document(long)
        assertTrue(doc.length <= EmbeddingText.MAX_TEXT_CHARS)
        assertTrue(doc.startsWith(EmbeddingText.DOCUMENT_PREFIX))
        assertTrue(doc.endsWith("word"))
        assertTrue(EmbeddingText.query("x".repeat(2_000)).length <= EmbeddingText.MAX_TEXT_CHARS)
        // No space near the end: a hard cut.
        assertEquals(EmbeddingText.MAX_TEXT_CHARS, EmbeddingText.fit("y".repeat(1_000)).length)
        assertEquals("short", EmbeddingText.fit("short"))
        // Idempotent (the manager fits again).
        assertEquals(doc, EmbeddingText.fit(doc))
    }

    @Test
    fun `the hash changes with title, notes and category but not with other fields`() {
        val base = Task(title = "Pay rent", notes = "UPI", category = Category.BILLS, createdAt = 1, updatedAt = 1)
        val h = EmbeddingText.hash(EmbeddingText.document(base))
        assertEquals(64, h.length)
        assertEquals(h, EmbeddingText.hash(EmbeddingText.document(base.copy(dueAt = 5, importance = 3, updatedAt = 9))))
        assertNotEquals(h, EmbeddingText.hash(EmbeddingText.document(base.copy(title = "Pay the rent"))))
        assertNotEquals(h, EmbeddingText.hash(EmbeddingText.document(base.copy(notes = "cash"))))
        assertNotEquals(h, EmbeddingText.hash(EmbeddingText.document(base.copy(category = Category.PERSONAL))))
    }
}
