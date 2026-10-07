package com.wingman.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleMatchTest {

    private val titles = listOf("Pay rent", "Electricity bill", "Water bill", "LIC premium", "Curd expires", "Maid salary")

    private fun clear(message: String, title: String) =
        TitleMatch.clearlyMatches(message, title, titles - title)

    @Test
    fun `a distinctive word names the task`() {
        assertTrue(clear("paid the rent", "Pay rent"))
        assertTrue(clear("LIC premium ho gaya", "LIC premium"))
        assertTrue(clear("electricity bill paid", "Electricity bill"))
        assertTrue(clear("maid salary done", "Maid salary"))
    }

    @Test
    fun `generic words never match`() {
        assertEquals(listOf("electricity"), TitleMatch.distinctiveWords("Electricity bill"))
        assertEquals(emptyList<String>(), TitleMatch.distinctiveWords("Pay bill"))
        assertFalse(clear("bill paid", "Electricity bill"))
        assertFalse(clear("bill paid", "Water bill"))
        assertFalse(clear("paid the bill", "Pay bill"))
    }

    @Test
    fun `two tasks named means it isn't clear`() {
        assertFalse(clear("paid electricity and water", "Electricity bill"))
        assertFalse(clear("paid electricity and water", "Water bill"))
    }

    @Test
    fun `typos and synonyms aren't guessed here, so the card asks instead`() {
        assertFalse(clear("pyed the rnt", "Pay rent"))
        assertFalse(clear("bijli bill bhar diya", "Electricity bill"))
    }

    @Test
    fun `plural and verb endings count, short words must match exactly`() {
        assertTrue(TitleMatch.mentions("renewed the passports", "Passport renewal"))
        assertTrue(TitleMatch.mentions("curds gone", "Curd expires"))
        assertFalse(TitleMatch.mentions("the LIC office called", "Maid salary"))
        assertFalse(TitleMatch.mentions("cur", "Curd expires")) // under 4 letters: no prefix match
    }
}
