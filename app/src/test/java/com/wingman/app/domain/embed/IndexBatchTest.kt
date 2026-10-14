package com.wingman.app.domain.embed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v3 review fix B10: one refused text is a skip, not a stalled index; a whole failed batch is the engine. */
class IndexBatchTest {

    private val v = floatArrayOf(1f, 0f)

    @Test
    fun `one refused text in a batch is skipped, the run goes on`() {
        assertFalse(batchFailedEntirely(listOf(v, null, v)))
        assertFalse(batchFailedEntirely(listOf(null, v)))
        assertFalse(batchFailedEntirely(listOf(v)))
        // A lone text that fails can't be told apart from a bad text: it's stored as a skip.
        assertFalse(batchFailedEntirely(listOf(null)))
        assertFalse(batchFailedEntirely(emptyList()))
    }

    @Test
    fun `every text of a batch failing stops the run`() {
        assertTrue(batchFailedEntirely(listOf(null, null)))
        assertTrue(batchFailedEntirely(List(16) { null }))
    }

    @Test
    fun `a stored skip is not retried until the task's text changes`() {
        // A skip row keeps the hash of the text it refused (dim 0, no vector).
        val skipped = EmbeddingText.hash("task: search result | text: \u0000\u0000")
        assertEquals(emptyList<Long>(), planIndex(mapOf(5L to skipped), mapOf(5L to skipped)).embed)
        assertEquals(listOf(5L), planIndex(mapOf(5L to EmbeddingText.hash("task: search result | text: Rent")), mapOf(5L to skipped)).embed)
    }
}
