package com.wingman.app.security

// Plain Kotlin: unit tested.

/** Back after more than this in the background: locked again. */
const val RELOCK_AFTER_MS = 60_000L

/**
 * Whether coming back to the foreground re-locks the app: the lock is on and the app went to the background
 * ([backgroundedAt], `elapsedRealtime`) more than [after] ago. Null means it never left (a cold start locks on
 * its own).
 */
fun shouldRelock(enabled: Boolean, backgroundedAt: Long?, now: Long, after: Long = RELOCK_AFTER_MS): Boolean =
    enabled && backgroundedAt != null && now - backgroundedAt > after
