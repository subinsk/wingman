package com.wingman.app.voice

// Plain Kotlin: unit tested.

/**
 * The recorder's stop button. A stop that arrives while a recording runs ends it. A stop that arrives just
 * *before* one starts (the UI launched `record()` and the user tapped Stop before it got going) is kept for
 * [PRESTART_WINDOW_MS] and ends that recording at once; an older one (a tap after the last recording had already
 * stopped on its own) is forgotten, so it can't cut the next recording short. Times are `elapsedRealtime`.
 * Synchronized: [request] comes from the UI thread while [begin] and [end] run on the recorder's, and a tap
 * landing between [begin]'s check and its reset must not be lost.
 */
class StopLatch {
    @Volatile
    private var requestedAt: Long? = null

    @Volatile
    private var running = false

    @Synchronized
    fun request(now: Long) {
        requestedAt = now
    }

    /** At the start of a recording: true if a stop is already waiting for it (then don't open the mic at all). */
    @Synchronized
    fun begin(now: Long): Boolean {
        val pending = requestedAt?.let { now - it in 0..PRESTART_WINDOW_MS } == true
        requestedAt = null
        running = !pending
        return pending
    }

    /** Polled by the capture loop. */
    val stopRequested: Boolean get() = running && requestedAt != null

    /** At the end of a recording, however it ended. */
    @Synchronized
    fun end() {
        running = false
        requestedAt = null
    }

    companion object {
        const val PRESTART_WINDOW_MS = 2_000L
    }
}
