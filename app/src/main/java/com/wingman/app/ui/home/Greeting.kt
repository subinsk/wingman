package com.wingman.app.ui.home

/** Header greeting for a local hour of day (0–23). */
fun greetingFor(hour: Int): String = when (hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Up late?"
}
