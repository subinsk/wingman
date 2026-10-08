package com.wingman.app.ui.lock

/**
 * The app lock's gate, as plain rules (unit tested): while locked nothing of the app is composed, and nothing from
 * outside (a reminder tap, the widget, a shared text, a deep link) is delivered; it waits until the unlock.
 */
object LockGate {
    /** Whether the app's screens may be composed at all. */
    fun showApp(locked: Boolean): Boolean = !locked

    /** The launch request the app may act on now: none while locked (it stays pending). */
    fun <T : Any> deliverable(locked: Boolean, pending: T?): T? = if (locked) null else pending
}
