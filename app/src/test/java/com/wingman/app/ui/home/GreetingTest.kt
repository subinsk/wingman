package com.wingman.app.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class GreetingTest {

    @Test
    fun `hours map to the right part of the day`() {
        assertEquals("Good morning", greetingFor(5))
        assertEquals("Good morning", greetingFor(11))
        assertEquals("Good afternoon", greetingFor(12))
        assertEquals("Good afternoon", greetingFor(16))
        assertEquals("Good evening", greetingFor(17))
        assertEquals("Good evening", greetingFor(21))
    }

    @Test
    fun `late night gets the cheeky greeting`() {
        assertEquals("Up late?", greetingFor(22))
        assertEquals("Up late?", greetingFor(0))
        assertEquals("Up late?", greetingFor(4))
    }
}
