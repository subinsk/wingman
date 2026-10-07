package com.wingman.app.widget

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

/**
 * Runs [action] at most once at a time and folds bursts together: a call returns once an [action] that
 * *started after the call* has finished. Calls arriving while one runs share the single next run, so ten
 * quick task changes cost two widget updates, not ten. If [action] throws, the caller gets the exception
 * and the next call runs it again.
 */
class Coalescer(private val action: suspend () -> Unit) {
    private val mutex = Mutex()
    private val requested = AtomicLong(0)

    /** The newest request number already covered by a finished run. Only touched under [mutex]. */
    private var served = 0L

    suspend fun run() {
        val ticket = requested.incrementAndGet()
        mutex.withLock {
            if (served >= ticket) return
            val upTo = requested.get()
            action()
            served = upTo
        }
    }
}
