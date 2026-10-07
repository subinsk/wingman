package com.wingman.app.widget

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CoalescerTest {

    @Test
    fun `one call runs the action once`() = runBlocking {
        var runs = 0
        Coalescer { runs++ }.run()
        assertEquals(1, runs)
    }

    @Test
    fun `calls one after another each run`() = runBlocking {
        var runs = 0
        val coalescer = Coalescer { runs++ }
        repeat(3) { coalescer.run() }
        assertEquals(3, runs)
    }

    @Test
    fun `a burst during a run shares one follow-up run`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var runs = 0
        val coalescer = Coalescer {
            runs++
            if (runs == 1) gate.await()
        }
        val first = launch { coalescer.run() }
        yield() // the first run is now waiting on the gate
        val burst = (1..10).map { async { coalescer.run() } }
        yield()
        gate.complete(Unit)
        first.join()
        burst.awaitAll()
        assertEquals(2, runs) // the first, plus one covering all ten
    }

    @Test
    fun `a call returns only after a run that started after it`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val startedRuns = mutableListOf<Int>()
        var runs = 0
        val coalescer = Coalescer {
            runs++
            startedRuns += runs
            if (runs == 1) gate.await()
        }
        launch { coalescer.run() }
        yield()
        val late = async { coalescer.run() }
        yield()
        gate.complete(Unit)
        late.await()
        assertTrue(startedRuns.contains(2)) // the late call wasn't satisfied by the run already in progress
    }

    @Test
    fun `a failed run is retried by the next call`() = runBlocking {
        var runs = 0
        val coalescer = Coalescer {
            runs++
            if (runs == 1) error("boom")
        }
        try {
            coalescer.run()
            fail("expected the failure to reach the caller")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
        coalescer.run()
        assertEquals(2, runs)
    }
}
