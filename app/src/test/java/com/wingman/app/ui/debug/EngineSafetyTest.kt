package com.wingman.app.ui.debug

import com.wingman.app.ai.AiUnavailableException
import com.wingman.app.ai.BackgroundedException
import com.wingman.app.ai.EngineStuckException
import com.wingman.app.ai.ExitRecord
import com.wingman.app.ai.GuardedCall
import com.wingman.app.ai.ModelTimeoutException
import com.wingman.app.ai.crashedDuringGpuTrial
import com.wingman.app.ai.isGpuBackendFailure
import com.wingman.app.ai.looksLikeInputError
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** ModelManager's safety rules (in `ai/EngineSafety.kt`, plain Kotlin). */
class EngineSafetyTest {

    /** Stands in for LiteRtLmJniException (the AAR's Java 21 classes don't load in these JDK 17 tests). */
    private class NativeError(message: String) : RuntimeException(message)

    private fun gpuFailure(e: Throwable) = isGpuBackendFailure(e) { it is NativeError }

    @Test
    fun `only timeouts and native errors that aren't about the input send the GPU to the CPU`() {
        assertTrue(gpuFailure(ModelTimeoutException("slow")))
        assertTrue(gpuFailure(NativeError("Failed to execute GPU program: INTERNAL")))
        assertFalse(gpuFailure(NativeError("Input token ids are too long. Exceeding the maximum number of tokens allowed: 4129 >= 4096")))
        assertFalse(gpuFailure(AiUnavailableException("The AI model isn't imported yet.")))
        assertFalse(gpuFailure(BackgroundedException()))
        assertFalse(gpuFailure(EngineStuckException()))
        assertFalse(gpuFailure(CancellationException()))
        assertFalse(gpuFailure(IllegalStateException("Conversation is not alive")))
        // The real check goes by class name.
        assertFalse(isGpuBackendFailure(NativeError("Failed to execute GPU program")))
    }

    @Test
    fun `input-size errors are recognised`() {
        assertTrue(looksLikeInputError("Input token ids are too long"))
        assertTrue(looksLikeInputError("prefill sequence exceeds max_num_tokens"))
        assertTrue(looksLikeInputError("context overflow: 5000 tokens"))
        assertFalse(looksLikeInputError("Failed to create engine: UNAVAILABLE"))
        assertFalse(looksLikeInputError(null))
    }

    private val crash = setOf(4, 5) // ApplicationExitInfo.REASON_CRASH, REASON_CRASH_NATIVE

    @Test
    fun `the GPU goes off only when that run crashed`() {
        assertTrue(crashedDuringGpuTrial(1234, listOf(ExitRecord(1234, 5)), crash)) // native crash
        assertTrue(crashedDuringGpuTrial(1234, listOf(ExitRecord(1234, 4)), crash)) // Java crash
        assertFalse(crashedDuringGpuTrial(1234, listOf(ExitRecord(1234, 3)), crash)) // low memory kill
        assertFalse(crashedDuringGpuTrial(1234, listOf(ExitRecord(1234, 10)), crash)) // user request (swipe)
        assertFalse(crashedDuringGpuTrial(1234, listOf(ExitRecord(999, 5)), crash)) // another run crashed
        assertFalse(crashedDuringGpuTrial(1234, emptyList(), crash)) // no record (reinstall, reboot)
        assertFalse(crashedDuringGpuTrial(0, listOf(ExitRecord(0, 5)), crash)) // no trial was running
    }

    private class FakeConversation {
        var cancels = 0
        var closes = 0
        var freed = false
    }

    private fun guarded() = GuardedCall<FakeConversation>(
        cancelNative = { check(!it.freed) { "cancel after free" }; it.cancels++ },
        closeNative = { it.closes++; it.freed = true },
    )

    @Test
    fun `cancel reaches a live call, and close happens once`() {
        val call = guarded()
        val conversation = FakeConversation()
        assertTrue(call.attach(conversation))
        call.cancel()
        assertEquals(1, conversation.cancels)
        call.close()
        call.close()
        assertEquals(1, conversation.closes)
        call.cancel() // after close: never touches freed memory
        assertEquals(1, conversation.cancels)
    }

    @Test
    fun `a call cancelled before it starts is skipped`() {
        val call = guarded()
        call.cancel(background = true)
        val conversation = FakeConversation()
        assertFalse(call.attach(conversation))
        assertTrue(call.backgrounded)
        assertEquals(1, conversation.closes)
        assertEquals(0, conversation.cancels)
    }

    @Test
    fun `cancel and close from two threads never overlap`() {
        repeat(200) {
            val call = guarded()
            val conversation = FakeConversation()
            call.attach(conversation)
            val pool = Executors.newFixedThreadPool(2)
            val start = CountDownLatch(1)
            val cancelled = pool.submit { start.await(); call.cancel() }
            val closed = pool.submit { start.await(); call.close() }
            start.countDown()
            cancelled.get(1, TimeUnit.SECONDS) // would throw "cancel after free" if they raced
            closed.get(1, TimeUnit.SECONDS)
            pool.shutdown()
            assertEquals(1, conversation.closes)
        }
    }
}
